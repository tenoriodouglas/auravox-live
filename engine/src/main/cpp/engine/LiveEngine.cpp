#include "LiveEngine.h"

#include <android/log.h>
#include <algorithm>
#include <thread>

#define LOG_TAG "AuravoxLive"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace av {

LiveEngine::LiveEngine() = default;

LiveEngine::~LiveEngine() { stop(); }

bool LiveEngine::start(int inputDeviceId) {
    std::lock_guard<std::mutex> lock(lifecycle_);
    requestedInputId_ = inputDeviceId > 0 ? inputDeviceId : 0;
    return startLocked();
}

void LiveEngine::stop() {
    std::lock_guard<std::mutex> lock(lifecycle_);
    stopLocked();
}

bool LiveEngine::restart() {
    std::lock_guard<std::mutex> lock(lifecycle_);
    const bool wasRunning = running_.load(std::memory_order_acquire);
    stopLocked();
    if (!wasRunning) return false;
    restarts_.fetch_add(1, std::memory_order_relaxed);
    return startLocked();
}

bool LiveEngine::startLocked() {
    if (running_.load(std::memory_order_acquire)) return true;

    // Output first: the speaker route dictates the rate and the mic follows it.
    if (!openOutput() || !openInput()) {
        closeStreams();
        return false;
    }

    // DSP state survives restarts at the same rate (music buffer included) so a
    // Bluetooth reconnect does not lose the song.
    if (!prepared_ || preparedRate_ != sampleRate_) {
        processor_.prepare(sampleRate_, kMaxBlockFrames, createEchoCanceller());
        prepared_ = true;
        preparedRate_ = sampleRate_;
        preparedFlag_.store(true, std::memory_order_release);
    } else {
        processor_.reset();
        processor_.params().touchAll();
    }

    micBuf_.assign(kMaxBlockFrames, 0.0f);
    drainBuf_.assign((size_t) std::max(framesPerBurst_ * 8, 2048), 0.0f);
    capture_.prepare((float) sampleRate_, framesPerBurst_, std::max(framesPerBurst_ * 16, kMaxBlockFrames * 2),
                     directOutput() ? kDirectCushionMs : kSharedCushionMs);
    lastXRun_ = 0;
    pollFrames_ = latencyFrames_ = 0;
    primed_.store(false, std::memory_order_release);
    denormalsSet_.store(false, std::memory_order_relaxed);

    if (input_->requestStart() != oboe::Result::OK || output_->requestStart() != oboe::Result::OK) {
        LOGW("stream start failed");
        closeStreams();
        return false;
    }
    running_.store(true, std::memory_order_release);
    updateLatency();
    return true;
}

void LiveEngine::stopLocked() {
    running_.store(false, std::memory_order_release);
    closeStreams();
}

bool LiveEngine::openOutput() {
    const oboe::SharingMode modes[2] = {oboe::SharingMode::Exclusive, oboe::SharingMode::Shared};
    for (int attempt = 0; attempt < 2; ++attempt) {
        oboe::AudioStreamBuilder b;
        b.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(modes[attempt])
            ->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(oboe::ChannelCount::Stereo)
            ->setUsage(oboe::Usage::Media)
            ->setContentType(oboe::ContentType::Music)
            ->setDataCallback(this)
            ->setErrorCallback(this);
        const oboe::Result r = b.openStream(output_);
        if (r == oboe::Result::OK) {
            sampleRate_ = output_->getSampleRate();
            exclusiveOutput_.store(output_->getSharingMode() == oboe::SharingMode::Exclusive,
                                   std::memory_order_relaxed);
            outputDeviceId_.store(output_->getDeviceId(), std::memory_order_relaxed);
            // The DSP runs in 10 ms frames, so one callback may carry a whole frame of work: keep
            // at least that much queued. adaptBufferSize grows it on underruns.
            const int32_t burst = output_->getFramesPerBurst();
            // Bluetooth already lags 150 ms or more, so there a safer cushion costs nothing audible.
            const int32_t bursts = directOutput() ? 2 : 3;
            output_->setBufferSizeInFrames(std::max(burst * bursts, sampleRate_ / 100 + burst));
            // Asks the CPU governor to keep up with the callback deadline (Android 12+).
            output_->setPerformanceHintEnabled(true);
            LOGI("output: device %d, %d Hz, burst %d, %s", output_->getDeviceId(), sampleRate_,
                 output_->getFramesPerBurst(), attempt == 0 ? "exclusive" : "shared");
            return true;
        }
        LOGW("output attempt %d failed: %s", attempt, oboe::convertToText(r));
    }
    return false;
}

/**
 * Pinning the phone (or USB/wired) mic keeps Android from routing capture to a Bluetooth
 * headset mic, which would switch the link to the HFP call profile (8-16 kHz, music lost).
 * A pinned device that will not open falls back to the default route.
 */
bool LiveEngine::openInput() {
    if (requestedInputId_ > 0 && openInputOn(requestedInputId_)) return true;
    return openInputOn(0);
}

bool LiveEngine::openInputOn(int deviceId) {
    struct Attempt {
        oboe::PerformanceMode performance;
        oboe::SharingMode sharing;
    };
    const bool wantDirect = directOutput();
    static const Attempt kLadder[] = {
        {oboe::PerformanceMode::LowLatency, oboe::SharingMode::Exclusive},
        {oboe::PerformanceMode::LowLatency, oboe::SharingMode::Shared},
        {oboe::PerformanceMode::None, oboe::SharingMode::Shared},
    };
    // Bluetooth callbacks arrive in large steps; the capture buffer must hold more than one.
    const int32_t outputBurst = output_->getFramesPerBurst();
    // The exclusive path has the smallest capture buffer; it only pays off with a direct output.
    for (int i = wantDirect ? 0 : 1; i < 3; ++i) {
        oboe::AudioStreamBuilder b;
        b.setDirection(oboe::Direction::Input)
            ->setPerformanceMode(kLadder[i].performance)
            ->setSharingMode(kLadder[i].sharing)
            ->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(oboe::ChannelCount::Mono)
            ->setSampleRate(sampleRate_)
            ->setBufferCapacityInFrames(std::max(outputBurst * 4, sampleRate_ / 20))
            ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
            // VoicePerformance skips the platform AEC/NS/AGC; the engine does its own.
            ->setInputPreset(oboe::InputPreset::VoicePerformance);
        if (deviceId > 0) b.setDeviceId(deviceId);
        const oboe::Result r = b.openStream(input_);
        if (r == oboe::Result::OK && i < 2 && input_->getBufferCapacityInFrames() < outputBurst * 2) {
            LOGW("input attempt %d: capacity %d too small for output burst %d", i,
                 input_->getBufferCapacityInFrames(), outputBurst);
            input_->close();
            input_.reset();
            continue;
        }
        if (r == oboe::Result::OK) {
            framesPerBurst_ = std::max(input_->getFramesPerBurst(), 1);
            lowLatencyInput_.store(input_->getPerformanceMode() == oboe::PerformanceMode::LowLatency,
                                   std::memory_order_relaxed);
            inputDeviceId_.store(input_->getDeviceId(), std::memory_order_relaxed);
            LOGI("input: device %d (asked %d), burst %d, ladder %d", input_->getDeviceId(), deviceId,
                 framesPerBurst_, i);
            return true;
        }
        LOGW("input attempt %d failed: %s", i, oboe::convertToText(r));
    }
    return false;
}

void LiveEngine::closeStreams() {
    if (output_) {
        output_->stop();
        output_->close();
        output_.reset();
    }
    if (input_) {
        input_->stop();
        input_->close();
        input_.reset();
    }
}

oboe::DataCallbackResult LiveEngine::onAudioReady(oboe::AudioStream *, void *audioData,
                                                  int32_t numFrames) {
    auto *out = static_cast<float *>(audioData);
    if (!denormalsSet_.exchange(true, std::memory_order_relaxed)) enableFlushDenormals();

    if (!input_ || !running_.load(std::memory_order_relaxed)) {
        std::fill(out, out + numFrames * 2, 0.0f);
        return oboe::DataCallbackResult::Continue;
    }

    // First callback: drop the capture backlog accumulated between the two starts.
    if (!primed_.exchange(true, std::memory_order_relaxed)) {
        int32_t drained;
        do {
            auto res = input_->read(drainBuf_.data(), (int32_t) drainBuf_.size(), 0);
            drained = res ? res.value() : 0;
        } while (drained > 0);
        capture_.reset();
        std::fill(out, out + numFrames * 2, 0.0f);
        return oboe::DataCallbackResult::Continue;
    }

    int done = 0;
    while (done < numFrames) {
        const int frames = std::min<int>(numFrames - done, kMaxBlockFrames);

        while (capture_.space() > framesPerBurst_) {
            const int want = std::min((int) drainBuf_.size(), capture_.space());
            auto res = input_->read(drainBuf_.data(), want, 0);
            const int32_t got = res ? res.value() : 0;
            if (got <= 0) break;
            capture_.write(drainBuf_.data(), got);
        }
        if (!capture_.read(micBuf_.data(), frames)) xruns_.fetch_add(1, std::memory_order_relaxed);

        processor_.process(micBuf_.data(), out + (size_t) done * 2, frames);
        done += frames;
    }

    // React to underruns within 100 ms; latency only needs refreshing twice a second.
    pollFrames_ += numFrames;
    if (pollFrames_ > sampleRate_ / 10) {
        latencyFrames_ += pollFrames_;
        pollFrames_ = 0;
        adaptBufferSize();
        if (latencyFrames_ > sampleRate_ / 2) {
            latencyFrames_ = 0;
            updateLatency();
        }
    }
    return oboe::DataCallbackResult::Continue;
}

void LiveEngine::adaptBufferSize() {
    auto xr = output_->getXRunCount();
    if (!xr || xr.value() <= lastXRun_) return;
    xruns_.fetch_add(xr.value() - lastXRun_, std::memory_order_relaxed);
    lastXRun_ = xr.value();
    const int32_t burst = output_->getFramesPerBurst();
    const int32_t size = output_->getBufferSizeInFrames();
    if (size + burst <= output_->getBufferCapacityInFrames()) output_->setBufferSizeInFrames(size + burst);
}

void LiveEngine::updateLatency() {
    float in = 0.0f, outMs = 0.0f;
    if (input_) {
        auto l = input_->calculateLatencyMillis();
        if (l) in = (float) l.value();
    }
    if (output_) {
        auto l = output_->calculateLatencyMillis();
        if (l) outMs = (float) l.value();
    }
    inLatencyMs_.store(in, std::memory_order_relaxed);
    outLatencyMs_.store(outMs, std::memory_order_relaxed);
    const float cushion = 1000.0f * (float) capture_.latencyFrames() / (float) sampleRate_;
    totalLatencyMs_.store(in + outMs + cushion + processor_.processingLatencyMs(), std::memory_order_relaxed);
}

void LiveEngine::onErrorAfterClose(oboe::AudioStream *, oboe::Result error) {
    LOGW("stream error: %s", oboe::convertToText(error));
    if (error != oboe::Result::ErrorDisconnected) return;
    // Route changed (Bluetooth connected/disconnected). Reopen off the callback thread;
    // restarting from inside it would deadlock.
    if (restarting_.exchange(true)) return;
    std::thread([this] {
        {
            std::lock_guard<std::mutex> lock(lifecycle_);
            if (running_.load(std::memory_order_acquire)) {
                stopLocked();
                restarts_.fetch_add(1, std::memory_order_relaxed);
                if (!startLocked()) LOGW("restart after disconnect failed");
            }
        }
        restarting_.store(false);
    }).detach();
}

}  // namespace av
