#pragma once

#include <atomic>
#include <memory>
#include <vector>
#include "../aec/DelayEstimator.h"
#include "../aec/DelayLine.h"
#include "../aec/EchoCanceller.h"
#include "../core/FrameAdapter.h"
#include "../core/LiveParams.h"
#include "../dsp/Dynamics.h"
#include "../dsp/FeedbackSuppressor.h"
#include "../dsp/Reverb.h"
#include "../dsp/ThreeBandEq.h"
#include "../dsp/Vad.h"
#include "MusicSource.h"

namespace av {

/** Values published by the audio thread for the UI (all relaxed atomics). */
struct LiveMeters {
    std::atomic<float> micPeakDb{-140.0f};
    std::atomic<float> micRmsDb{-140.0f};
    std::atomic<float> outputPeakDb{-140.0f};
    std::atomic<float> duckGainDb{0.0f};
    std::atomic<float> compGainReductionDb{0.0f};
    std::atomic<float> echoDelayMs{-1.0f};
    std::atomic<float> echoErleDb{-1.0f};
    std::atomic<float> limiterGainDb{0.0f};
    std::atomic<bool> voiceActive{false};
    std::atomic<bool> gateOpen{false};
};

/**
 * The Auravox Live DSP graph, independent of Oboe so it runs in host tests.
 *
 * Per 10 ms frame:
 *   mic -> AEC3 -> gate -> anti-feedback -> EQ -> compressor -> voice gain
 *   music (resampled) x ducking (VAD on voice)
 *   voice + reverb + music -> master -> limiter -> out
 *   out (mono) -> pre-alignment delay -> AEC3 render reference
 *
 * The AEC runs first because it models a linear echo path; a gate in front of it
 * would make that path time-varying and stall convergence.
 */
class LiveProcessor {
public:
    /** Non-realtime: allocates everything the audio thread will ever touch. */
    bool prepare(int sampleRate, int maxBlock, std::unique_ptr<EchoCanceller> aec);

    /** Realtime: mono mic in, interleaved stereo out. No allocation, no locks. */
    void process(const float *mic, float *outStereo, int frames) noexcept;

    void reset();

    ParamStore &params() { return params_; }
    MusicSource &music() { return music_; }
    const LiveMeters &meters() const { return meters_; }
    const FeedbackSuppressor &feedback() const { return feedback_; }
    int sampleRate() const { return sampleRate_; }
    int frameSize() const { return frame_; }
    int echoBackend() const { return aec_ ? aec_->backend() : 0; }
    float processingLatencyMs() const { return 1000.0f * (float) frame_ / (float) sampleRate_; }

    /** Headroom left for AEC3's own delay estimator after pre-alignment. */
    static constexpr float kAecHeadroomMs = 40.0f;
    /** Pre-alignment is only moved for changes larger than this. */
    static constexpr float kRealignThresholdMs = 20.0f;
    static constexpr float kMaxEchoDelayMs = 600.0f;

private:
    void applyParams() noexcept;
    void processFrame(const float *mic, float *out) noexcept;
    void updateAlignment() noexcept;

    int sampleRate_ = 48000, frame_ = 480, maxBlock_ = 4096;
    ParamStore params_;
    LiveMeters meters_;
    MusicSource music_;
    FrameAdapter adapter_;

    std::unique_ptr<EchoCanceller> aec_;
    DelayEstimator delayEstimator_;
    DelayLine renderAlign_;
    bool echoEnabled_ = true;

    NoiseGate gate_;
    FeedbackSuppressor feedback_;
    ThreeBandEq eq_;
    Compressor comp_;
    VoiceActivityDetector vad_;
    Ducker ducker_;
    Reverb reverb_;
    Limiter limiter_;

    Smoothed voiceGain_, musicGain_, masterGain_, micMute_;

    std::vector<float> micRaw_, voice_, musicBuf_, renderRef_, lastOutMono_;
    float micPeakHold_ = 0.0f, outPeakHold_ = 0.0f;
    float peakDecay_ = 0.0f;
};

}  // namespace av
