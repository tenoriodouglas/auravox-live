#include "LiveProcessor.h"

#include <algorithm>
#include <cmath>

namespace av {

bool LiveProcessor::prepare(int sampleRate, int maxBlock, std::unique_ptr<EchoCanceller> aec) {
    sampleRate_ = sampleRate;
    maxBlock_ = maxBlock;
    frame_ = sampleRate / 100;
    const float sr = (float) sampleRate;

    aec_ = std::move(aec);
    if (aec_ && !aec_->prepare(sampleRate)) aec_ = std::make_unique<PassthroughEchoCanceller>();

    adapter_.prepare(frame_, maxBlock, 2);
    music_.prepare(sampleRate, frame_);
    delayEstimator_.prepare(sr, kMaxEchoDelayMs);
    renderAlign_.prepare((int) (kMaxEchoDelayMs * 0.001f * sr));

    gate_.prepare(sr);
    feedback_.prepare(sr);
    eq_.prepare(sr);
    comp_.prepare(sr);
    vad_.prepare(sr);
    ducker_.prepare(sr);
    reverb_.prepare(sr);
    limiter_.prepare(sr);

    voiceGain_.prepare(1.0f, 20.0f, sr);
    musicGain_.prepare(dbToLin(defaultParam(kMusicGainDb)), 20.0f, sr);
    masterGain_.prepare(1.0f, 20.0f, sr);
    micMute_.prepare(1.0f, 10.0f, sr);

    micRaw_.assign((size_t) frame_, 0.0f);
    voice_.assign((size_t) frame_, 0.0f);
    musicBuf_.assign((size_t) frame_ * 2, 0.0f);
    renderRef_.assign((size_t) frame_, 0.0f);
    lastOutMono_.assign((size_t) frame_, 0.0f);
    peakDecay_ = std::exp(-(float) frame_ / (0.3f * sr));  // 300 ms peak-hold fall

    params_.touchAll();
    reset();
    return true;
}

void LiveProcessor::reset() {
    adapter_.reset();
    delayEstimator_.reset();
    renderAlign_.reset();
    renderAlign_.setDelay(0);
    gate_.reset();
    feedback_.reset();
    eq_.reset();
    comp_.reset();
    vad_.reset();
    ducker_.reset();
    reverb_.reset();
    limiter_.reset();
    std::fill(lastOutMono_.begin(), lastOutMono_.end(), 0.0f);
    micPeakHold_ = outPeakHold_ = 0.0f;
    meters_.echoDelayMs.store(-1.0f, std::memory_order_relaxed);
}

void LiveProcessor::applyParams() noexcept {
    float v;
    if (params_.consume(kVoiceGainDb, v)) voiceGain_.set(dbToLin(v));
    if (params_.consume(kMusicGainDb, v)) musicGain_.set(v <= -60.0f ? 0.0f : dbToLin(v));
    if (params_.consume(kMasterGainDb, v)) masterGain_.set(dbToLin(v));
    if (params_.consume(kMicMuted, v)) micMute_.set(v > 0.5f ? 0.0f : 1.0f);
    if (params_.consume(kDuckDepthDb, v)) ducker_.setDepthDb(v);
    if (params_.consume(kDuckAttackMs, v)) ducker_.setAttackMs(v);
    if (params_.consume(kDuckReleaseMs, v)) ducker_.setReleaseMs(v);
    if (params_.consume(kAntiFeedback, v)) feedback_.setEnabled(v > 0.5f);
    if (params_.consume(kFeedbackSensitivity, v)) feedback_.setSensitivity(v);
    if (params_.consume(kEqLowDb, v)) eq_.setLowDb(v);
    if (params_.consume(kEqMidDb, v)) eq_.setMidDb(v);
    if (params_.consume(kEqHighDb, v)) eq_.setHighDb(v);
    if (params_.consume(kReverbMix, v)) reverb_.mix = clampf(v, 0.0f, 1.0f);
    if (params_.consume(kGateThresholdDb, v)) gate_.setThresholdDb(v);
    if (params_.consume(kLimiterCeilingDb, v)) limiter_.setCeilingDb(std::min(v, 0.0f));
    if (params_.consume(kEchoCancel, v)) echoEnabled_ = v > 0.5f;

    bool compChanged = false;
    if (params_.consume(kCompThresholdDb, v)) { comp_.thresholdDb = v; compChanged = true; }
    if (params_.consume(kCompRatio, v)) { comp_.ratio = std::max(1.0f, v); compChanged = true; }
    if (compChanged) {
        // Auto makeup: restore half of the reduction a -6 dBFS peak would get.
        comp_.makeupDb = -0.5f * comp_.staticGainDb(-6.0f);
    }
}

void LiveProcessor::process(const float *mic, float *outStereo, int frames) noexcept {
    while (frames > 0) {
        const int n = std::min(frames, maxBlock_);
        adapter_.process(mic, outStereo, n, [this](const float *in, float *out) { processFrame(in, out); });
        mic += n;
        outStereo += n * 2;
        frames -= n;
    }
}

void LiveProcessor::processFrame(const float *mic, float *out) noexcept {
    applyParams();
    const int n = frame_;

    // Input meter on the raw microphone.
    float peak = 0.0f;
    double energy = 0.0;
    for (int i = 0; i < n; ++i) {
        micRaw_[(size_t) i] = mic[i];
        peak = std::max(peak, std::fabs(mic[i]));
        energy += (double) mic[i] * mic[i];
    }
    micPeakHold_ = std::max(peak, micPeakHold_ * peakDecay_);
    meters_.micPeakDb.store(linToDb(micPeakHold_), std::memory_order_relaxed);
    meters_.micRmsDb.store(powToDb((float) (energy / n)), std::memory_order_relaxed);

    // Echo path delay is measured on the raw signals, independent of the canceller.
    delayEstimator_.process(lastOutMono_.data(), micRaw_.data(), n);
    updateAlignment();

    std::copy(micRaw_.begin(), micRaw_.end(), voice_.begin());
    if (echoEnabled_ && aec_) {
        aec_->processCapture(voice_.data());
        meters_.echoErleDb.store(aec_->erleDb(), std::memory_order_relaxed);
    }

    for (int i = 0; i < n; ++i) voice_[(size_t) i] = gate_.process(voice_[(size_t) i]);
    feedback_.process(voice_.data(), n);
    for (int i = 0; i < n; ++i) {
        float x = eq_.process(voice_[(size_t) i]);
        x = comp_.process(x);
        voice_[(size_t) i] = x * voiceGain_.next() * micMute_.next();
    }

    music_.render(musicBuf_.data(), n);

    float outPeak = 0.0f;
    for (int i = 0; i < n; ++i) {
        const float v = voice_[(size_t) i];
        const float duck = ducker_.process(vad_.process(v));
        const float mg = musicGain_.next() * duck;
        float l = v + musicBuf_[(size_t) i * 2] * mg;
        float r = v + musicBuf_[(size_t) i * 2 + 1] * mg;
        reverb_.process(v, l, r);
        const float master = masterGain_.next();
        l *= master;
        r *= master;
        limiter_.process(l, r);
        out[i * 2] = l;
        out[i * 2 + 1] = r;
        lastOutMono_[(size_t) i] = 0.5f * (l + r);
        outPeak = std::max(outPeak, std::max(std::fabs(l), std::fabs(r)));
    }

    // Reference for the canceller: exactly what the speaker will play, pre-aligned.
    std::copy(lastOutMono_.begin(), lastOutMono_.end(), renderRef_.begin());
    renderAlign_.process(renderRef_.data(), n);
    if (echoEnabled_ && aec_) aec_->analyzeRender(renderRef_.data());

    outPeakHold_ = std::max(outPeak, outPeakHold_ * peakDecay_);
    meters_.outputPeakDb.store(linToDb(outPeakHold_), std::memory_order_relaxed);
    meters_.duckGainDb.store(linToDb(ducker_.gain()), std::memory_order_relaxed);
    meters_.voiceActive.store(vad_.active(), std::memory_order_relaxed);
    meters_.gateOpen.store(gate_.isOpen(), std::memory_order_relaxed);
    meters_.compGainReductionDb.store(comp_.gainReductionDb(), std::memory_order_relaxed);
    meters_.limiterGainDb.store(linToDb(limiter_.gain()), std::memory_order_relaxed);
}

/**
 * Bluetooth A2DP adds 150-300 ms that also drifts with the codec and link quality.
 * The reference is delayed so the remaining offset sits well inside AEC3's own delay
 * search; AEC3 then tracks the residual and its variations.
 */
void LiveProcessor::updateAlignment() noexcept {
    const float measured = delayEstimator_.delayMs();
    meters_.echoDelayMs.store(measured, std::memory_order_relaxed);
    if (measured < 0.0f) return;

    const float wantedMs = std::max(0.0f, measured - kAecHeadroomMs);
    const float currentMs = 1000.0f * (float) renderAlign_.delay() / (float) sampleRate_;
    if (std::fabs(wantedMs - currentMs) >= kRealignThresholdMs) {
        renderAlign_.setDelay((int) (wantedMs * 0.001f * (float) sampleRate_));
    }
    if (aec_) {
        const float aligned = 1000.0f * (float) renderAlign_.delay() / (float) sampleRate_;
        aec_->setStreamDelayMs((int) std::lround(std::max(0.0f, measured - aligned)));
    }
}

}  // namespace av
