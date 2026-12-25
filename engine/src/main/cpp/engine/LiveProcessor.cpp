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

    noise_ = createNoiseReducer();
    if (noise_ && !noise_->prepare(sampleRate)) noise_.reset();
    // 4th-order Butterworth: handling noise, wind and plosives never reach the gate or the detector.
    rumble_[0].highPass(sr, kRumbleHz, 0.541f);
    rumble_[1].highPass(sr, kRumbleHz, 1.307f);

    adapter_.prepare(frame_, maxBlock, 2);
    music_.prepare(sampleRate, frame_);
    delayEstimator_.prepare(sr, kMaxEchoDelayMs);
    renderAlign_.prepare((int) (kMaxEchoDelayMs * 0.001f * sr));

    gate_.prepare(sr);
    feedback_.prepare(sr);
    autotune_.prepare(sr);
    enhancer_.prepare(sr);
    doubler_.prepare(sr);
    eq_.prepare(sr);
    comp_.prepare(sr);
    vad_.prepare(sr);
    ducker_.prepare(sr);
    reverb_.prepare(sr);
    limiter_.prepare(sr);
    recorder_.prepare();

    voiceGain_.prepare(1.0f, 20.0f, sr);
    musicGain_.prepare(dbToLin(defaultParam(kMusicGainDb)), 20.0f, sr);
    masterGain_.prepare(1.0f, 20.0f, sr);
    micMute_.prepare(1.0f, 10.0f, sr);
    calMusicGain_.prepare(1.0f, 200.0f, sr);

    micRaw_.assign((size_t) frame_, 0.0f);
    voice_.assign((size_t) frame_, 0.0f);
    denoised_.assign((size_t) frame_, 0.0f);
    musicBuf_.assign((size_t) frame_ * 2, 0.0f);
    renderRef_.assign((size_t) frame_, 0.0f);
    lastOutMono_.assign((size_t) frame_, 0.0f);
    peakDecay_ = std::exp(-(float) frame_ / (0.3f * sr));  // 300 ms peak-hold fall

    params_.touchAll();
    feedback_.reset();
    reset();
    return true;
}

void LiveProcessor::reset() {
    adapter_.reset();
    delayEstimator_.reset();
    renderAlign_.reset();
    renderAlign_.setDelay(0);
    for (auto &f : rumble_) f.reset();
    noiseMix_ = 0.0f;
    gate_.reset();
    feedback_.softReset();  // keeps the room calibration across stream restarts
    autotune_.reset();
    enhancer_.reset();
    doubler_.reset();
    eq_.reset();
    comp_.reset();
    vad_.reset();
    ducker_.reset();
    reverb_.reset();
    limiter_.reset();
    std::fill(lastOutMono_.begin(), lastOutMono_.end(), 0.0f);
    micPeakHold_ = outPeakHold_ = 0.0f;
    meters_.echoDelayMs.store(-1.0f, std::memory_order_relaxed);
    if (calibrating_) finishCalibration();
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
    if (params_.consume(kFeedbackSensitivity, v)) {
        userSensitivity_ = v;
        if (!calibrating_) feedback_.setSensitivity(v);
    }
    if (params_.consume(kTuneAmount, v)) autotune_.setAmount(v);
    if (params_.consume(kTuneKey, v)) autotune_.setKey((int) std::lround(v));
    if (params_.consume(kTuneScale, v)) autotune_.setScale((int) std::lround(v));
    if (params_.consume(kTuneSpeedMs, v)) autotune_.setSpeedMs(v);
    if (params_.consume(kVoiceBody, v)) enhancer_.setAmount(v);
    if (params_.consume(kDoubler, v)) doubler_.setAmount(v);
    if (params_.consume(kEqLowDb, v)) eq_.setLowDb(v);
    if (params_.consume(kEqMidDb, v)) eq_.setMidDb(v);
    if (params_.consume(kEqHighDb, v)) eq_.setHighDb(v);
    if (params_.consume(kReverbMix, v)) reverb_.mix = clampf(v, 0.0f, 1.0f);
    if (params_.consume(kGateThresholdDb, v)) gate_.setThresholdDb(v);
    if (params_.consume(kLimiterCeilingDb, v)) limiter_.setCeilingDb(std::min(v, 0.0f));
    if (params_.consume(kEchoCancel, v)) echoEnabled_ = v > 0.5f;
    if (params_.consume(kNoiseReduction, v)) noiseEnabled_ = v > 0.5f;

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
    handleRequests();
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

    for (int i = 0; i < n; ++i) voice_[(size_t) i] = rumble_[1].process(rumble_[0].process(micRaw_[(size_t) i]));
    if (echoEnabled_ && aec_) {
        aec_->processCapture(voice_.data());
        meters_.echoErleDb.store(aec_->erleDb(), std::memory_order_relaxed);
    }

    reduceNoise();
    for (int i = 0; i < n; ++i) voice_[(size_t) i] = gate_.process(voice_[(size_t) i]);
    feedback_.process(voice_.data(), n);
    const float cal = calibrationGain(n);
    for (int i = 0; i < n; ++i) {
        float x = autotune_.process(voice_[(size_t) i]);
        x = enhancer_.process(x);
        x = eq_.process(x);
        x = comp_.process(x);
        voice_[(size_t) i] = x * voiceGain_.next() * micMute_.next() * cal;
    }

    music_.render(musicBuf_.data(), n);

    float outPeak = 0.0f;
    for (int i = 0; i < n; ++i) {
        const float v = voice_[(size_t) i];
        const float duck = ducker_.process(vad_.process(v));
        const float mg = musicGain_.next() * duck * calMusicGain_.next();
        float l = v + musicBuf_[(size_t) i * 2] * mg;
        float r = v + musicBuf_[(size_t) i * 2 + 1] * mg;
        doubler_.process(v, l, r);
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

    recorder_.write(out, n);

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
    meters_.pitchHz.store(autotune_.pitchHz(), std::memory_order_relaxed);
    meters_.pitchNote.store(autotune_.note(), std::memory_order_relaxed);
    meters_.pitchCents.store(autotune_.cents(), std::memory_order_relaxed);
    meters_.tuneCorrection.store(autotune_.correctionSemis(), std::memory_order_relaxed);
    meters_.deEssDb.store(enhancer_.deEssDb(), std::memory_order_relaxed);
}

/** Runs only while needed; switching crossfades over one frame. */
void LiveProcessor::reduceNoise() noexcept {
    const float target = noiseEnabled_ && noise_ ? 1.0f : 0.0f;
    if (target == 0.0f && noiseMix_ == 0.0f) return;
    std::copy(voice_.begin(), voice_.end(), denoised_.begin());
    noise_->process(denoised_.data());
    const float step = (target - noiseMix_) / (float) frame_;
    for (int i = 0; i < frame_; ++i) {
        noiseMix_ += step;
        voice_[(size_t) i] += (denoised_[(size_t) i] - voice_[(size_t) i]) * noiseMix_;
    }
    noiseMix_ = target;
}

void LiveProcessor::handleRequests() noexcept {
    if (clearCalibration_.exchange(false, std::memory_order_acq_rel)) feedback_.unpinAll();

    const int req = calibrationRequest_.exchange(kCalNone, std::memory_order_acq_rel);
    if (req == kCalStart && !calibrating_ && feedback_.enabled()) {
        calibrating_ = true;
        calElapsed_ = 0.0f;
        calBackoffDb_ = 0.0f;
        calLastEvents_ = feedback_.eventCount();
        feedback_.unpinAll();  // a new calibration replaces the previous one
        feedback_.setPinning(true);
        feedback_.setSensitivity(std::max(userSensitivity_, 0.8f));
        calMusicGain_.set(0.0f);  // music would mask the room and feed the detector
    } else if (req == kCalCancel && calibrating_) {
        finishCalibration();
    }
}

float LiveProcessor::calibrationGain(int frames) noexcept {
    if (!calibrating_) return 1.0f;
    if (!feedback_.enabled()) {
        finishCalibration();
        return 1.0f;
    }
    calElapsed_ += (float) frames / (float) sampleRate_;

    // Every howl found backs the boost off, so the room never rings while its notch engages.
    const int events = feedback_.eventCount();
    if (events != calLastEvents_) {
        calBackoffDb_ += kCalibrationBackoffDb * (float) (events - calLastEvents_);
        calLastEvents_ = events;
    }
    if (calElapsed_ >= kCalibrationSeconds) {
        finishCalibration();
        return 1.0f;
    }
    meters_.calibration.store(calElapsed_ / kCalibrationSeconds, std::memory_order_relaxed);
    const float ramp = std::min(calElapsed_ / kCalibrationRampSeconds, 1.0f);
    return dbToLin(std::max(0.0f, ramp * kCalibrationBoostDb - calBackoffDb_));
}

void LiveProcessor::finishCalibration() noexcept {
    calibrating_ = false;
    feedback_.setPinning(false);
    feedback_.setSensitivity(userSensitivity_);
    calMusicGain_.set(1.0f);
    meters_.calibration.store(-1.0f, std::memory_order_relaxed);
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
