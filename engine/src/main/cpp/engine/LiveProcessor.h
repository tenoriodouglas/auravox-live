#pragma once

#include <atomic>
#include <memory>
#include <vector>
#include "../aec/DelayEstimator.h"
#include "../aec/DelayLine.h"
#include "../aec/EchoCanceller.h"
#include "../aec/NoiseReducer.h"
#include "../core/FrameAdapter.h"
#include "../core/LiveParams.h"
#include "../core/RecordTap.h"
#include "../dsp/AutoTune.h"
#include "../dsp/Dynamics.h"
#include "../dsp/FeedbackSuppressor.h"
#include "../dsp/Reverb.h"
#include "../dsp/ThreeBandEq.h"
#include "../dsp/Vad.h"
#include "../dsp/VoiceEnhancer.h"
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
    std::atomic<float> pitchHz{0.0f};
    std::atomic<int> pitchNote{-1};
    std::atomic<float> pitchCents{0.0f};
    std::atomic<float> tuneCorrection{0.0f};
    std::atomic<float> calibration{-1.0f};
    std::atomic<float> deEssDb{0.0f};
    std::atomic<bool> voiceActive{false};
    std::atomic<bool> gateOpen{false};
};

/**
 * The Auravox Live DSP graph, independent of Oboe so it runs in host tests.
 *
 * Per 10 ms frame:
 *   mic -> rumble filter -> AEC3 -> noise reduction -> gate -> anti-feedback -> autotune -> enhancer -> EQ -> compressor -> voice gain
 *   music (resampled) x ducking (VAD on voice)
 *   voice + doubler + reverb + music -> master -> limiter -> out (-> recorder)
 *   out (mono) -> pre-alignment delay -> AEC3 render reference
 *
 * The AEC runs first because it models a linear echo path; a gate in front of it
 * would make that path time-varying and stall convergence. It is off by default: with music
 * playing outside the engine its only reference is the singer's own voice, which it then
 * mistakes for echo and removes.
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
    RecordTap &recorder() { return recorder_; }
    const LiveMeters &meters() const { return meters_; }
    const FeedbackSuppressor &feedback() const { return feedback_; }
    int sampleRate() const { return sampleRate_; }
    int frameSize() const { return frame_; }
    int echoBackend() const { return aec_ ? aec_->backend() : 0; }
    /** Frame adapter plus the autotune look-behind and the limiter look-ahead. */
    float processingLatencyMs() const {
        return 1000.0f * (float) (frame_ + autotune_.latencySamples() + limiter_.latencySamples()) / (float) sampleRate_;
    }

    /**
     * Room calibration ("ring-out"): with the room quiet, the voice gain is raised step by
     * step so the frequencies that would howl are found and pinned as notches before the
     * show. Thread-safe requests; the audio thread runs it.
     */
    void requestCalibration(bool start) {
        calibrationRequest_.store(start ? kCalStart : kCalCancel, std::memory_order_release);
    }

    /** Releases the pinned calibration notches. */
    void requestClearCalibration() { clearCalibration_.store(true, std::memory_order_release); }

    static constexpr float kCalibrationSeconds = 10.0f;
    static constexpr float kCalibrationRampSeconds = 8.0f;
    static constexpr float kCalibrationBoostDb = 9.0f;
    static constexpr float kCalibrationBackoffDb = 3.0f;

    /** Headroom left for AEC3's own delay estimator after pre-alignment. */
    static constexpr float kAecHeadroomMs = 40.0f;
    /** Pre-alignment is only moved for changes larger than this. */
    static constexpr float kRealignThresholdMs = 20.0f;
    static constexpr float kMaxEchoDelayMs = 600.0f;
    static constexpr float kRumbleHz = 75.0f;

private:
    void applyParams() noexcept;
    void processFrame(const float *mic, float *out) noexcept;
    void updateAlignment() noexcept;
    void reduceNoise() noexcept;
    void handleRequests() noexcept;
    /** Extra voice gain while calibrating (linear), and advances its clock. */
    float calibrationGain(int frames) noexcept;
    void finishCalibration() noexcept;

    static constexpr int kCalNone = 0, kCalStart = 1, kCalCancel = 2;

    int sampleRate_ = 48000, frame_ = 480, maxBlock_ = 4096;
    ParamStore params_;
    LiveMeters meters_;
    MusicSource music_;
    FrameAdapter adapter_;

    std::unique_ptr<EchoCanceller> aec_;
    DelayEstimator delayEstimator_;
    DelayLine renderAlign_;
    bool echoEnabled_ = false;

    std::unique_ptr<NoiseReducer> noise_;
    bool noiseEnabled_ = false;
    float noiseMix_ = 0.0f;
    Biquad rumble_[2];

    NoiseGate gate_;
    FeedbackSuppressor feedback_;
    AutoTune autotune_;
    VoiceEnhancer enhancer_;
    Doubler doubler_;
    ThreeBandEq eq_;
    Compressor comp_;
    VoiceActivityDetector vad_;
    Ducker ducker_;
    Reverb reverb_;
    Limiter limiter_;
    RecordTap recorder_;

    Smoothed voiceGain_, musicGain_, masterGain_, micMute_, calMusicGain_;

    std::atomic<int> calibrationRequest_{kCalNone};
    std::atomic<bool> clearCalibration_{false};
    bool calibrating_ = false;
    float calElapsed_ = 0.0f, calBackoffDb_ = 0.0f, userSensitivity_ = 0.5f;
    int calLastEvents_ = 0;

    std::vector<float> micRaw_, voice_, denoised_, musicBuf_, renderRef_, lastOutMono_;
    float micPeakHold_ = 0.0f, outPeakHold_ = 0.0f;
    float peakDecay_ = 0.0f;
};

}  // namespace av
