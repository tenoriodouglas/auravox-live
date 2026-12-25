#pragma once

#include <atomic>

namespace av {

/**
 * Parameter ids shared with LiveParam.kt (checked by NativeContractTest).
 * Ids are append-only: never renumber.
 */
enum LiveParamId {
    kVoiceGainDb = 0,
    kMusicGainDb = 1,
    kDuckDepthDb = 2,
    kDuckAttackMs = 3,
    kDuckReleaseMs = 4,
    kAntiFeedback = 5,
    kFeedbackSensitivity = 6,
    kEqLowDb = 7,
    kEqMidDb = 8,
    kEqHighDb = 9,
    kReverbMix = 10,
    kGateThresholdDb = 11,
    kCompThresholdDb = 12,
    kCompRatio = 13,
    kEchoCancel = 14,
    kMicMuted = 15,
    kMasterGainDb = 16,
    kLimiterCeilingDb = 17,
    // 18-21 and 23 belonged to removed effects.
    kVoiceBody = 22,
    kNoiseReduction = 24,
    kEchoMix = 25,
    kEchoTimeMs = 26,
    kEchoRepeats = 27,
    kParamCount = 32
};

/** Default value of each parameter, applied before the UI publishes its own. */
inline float defaultParam(int id) {
    switch (id) {
        case kVoiceGainDb: return 0.0f;
        case kMusicGainDb: return -6.0f;
        case kDuckDepthDb: return 9.0f;
        case kDuckAttackMs: return 60.0f;
        case kDuckReleaseMs: return 600.0f;
        case kAntiFeedback: return 1.0f;
        case kFeedbackSensitivity: return 0.5f;
        case kGateThresholdDb: return -50.0f;
        case kCompThresholdDb: return -20.0f;
        case kCompRatio: return 3.0f;
        case kLimiterCeilingDb: return -1.0f;
        case kEchoTimeMs: return 320.0f;
        case kEchoRepeats: return 0.35f;
        default: return 0.0f;
    }
}

/**
 * Lock-free parameter store. The UI thread publishes values and raises a dirty flag;
 * the audio thread consumes each change once per block.
 */
class ParamStore {
public:
    ParamStore() {
        for (int i = 0; i < kParamCount; ++i) {
            values_[i].store(defaultParam(i), std::memory_order_relaxed);
            dirty_[i].store(true, std::memory_order_relaxed);
        }
    }

    void set(int id, float v) {
        if (id < 0 || id >= kParamCount) return;
        values_[id].store(v, std::memory_order_relaxed);
        dirty_[id].store(true, std::memory_order_release);
    }

    float get(int id) const {
        if (id < 0 || id >= kParamCount) return 0.0f;
        return values_[id].load(std::memory_order_relaxed);
    }

    /** Audio thread: true once per change, clearing the flag. */
    inline bool consume(int id, float &out) noexcept {
        if (!dirty_[id].exchange(false, std::memory_order_acquire)) return false;
        out = values_[id].load(std::memory_order_relaxed);
        return true;
    }

    void touchAll() {
        for (int i = 0; i < kParamCount; ++i) dirty_[i].store(true, std::memory_order_release);
    }

private:
    std::atomic<float> values_[kParamCount];
    std::atomic<bool> dirty_[kParamCount];
};

}  // namespace av
