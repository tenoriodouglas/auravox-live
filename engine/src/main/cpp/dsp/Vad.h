#pragma once

#include <cmath>
#include "Biquad.h"

namespace av {

/**
 * Energy VAD for the processed voice.
 * Speech-band envelope compared against an adaptive noise floor, with hangover so
 * short gaps between words do not toggle the ducker.
 */
class VoiceActivityDetector {
public:
    void prepare(float sampleRate) {
        sr_ = sampleRate;
        hp_.highPass(sr_, 120.0f, 0.707f);
        lp_.lowPass(sr_, 4000.0f, 0.707f);
        envCoef_ = timeCoef(10.0f, sr_);
        floorRisePerSample_ = kFloorRiseDbPerSecond / sr_;
        floorDown_ = timeCoef(50.0f, sr_);
        hangoverSamples_ = (int) (0.25f * sr_);
        reset();
    }

    /** Envelope must exceed the noise floor by this much to count as voice. */
    float snrDb = 10.0f;
    /** Absolute floor below which nothing is voice, whatever the SNR. */
    float minLevelDb = -50.0f;

    inline bool process(float x) noexcept {
        const float band = lp_.process(hp_.process(x));
        const float p = band * band;
        env_ += (p - env_) * envCoef_;
        const float envDb = powToDb(env_);
        // Minimum-tracking floor: falls fast, rises slowly in dB and is capped, so a
        // long sung phrase is never mistaken for background noise.
        if (envDb < floorDb_) floorDb_ += (envDb - floorDb_) * floorDown_;
        else floorDb_ = std::fmin(floorDb_ + floorRisePerSample_, kMaxFloorDb);

        const bool loud = envDb > minLevelDb && envDb > floorDb_ + snrDb;
        if (loud) {
            hang_ = hangoverSamples_;
        } else if (hang_ > 0) {
            --hang_;
        }
        active_ = loud || hang_ > 0;
        return active_;
    }

    bool active() const { return active_; }
    float levelDb() const { return powToDb(env_); }

    void reset() {
        hp_.reset();
        lp_.reset();
        env_ = 0.0f;
        floorDb_ = -80.0f;
        hang_ = 0;
        active_ = false;
    }

private:
    float sr_ = 48000.0f;
    Biquad hp_, lp_;
    static constexpr float kFloorRiseDbPerSecond = 3.0f;
    static constexpr float kMaxFloorDb = -45.0f;

    float env_ = 0.0f, floorDb_ = -80.0f;
    float envCoef_ = 1.0f, floorRisePerSample_ = 0.0f, floorDown_ = 1.0f;
    int hangoverSamples_ = 0, hang_ = 0;
    bool active_ = false;
};

/** Music gain driven by voice activity, with configurable depth, attack and release. */
class Ducker {
public:
    void prepare(float sampleRate) {
        sr_ = sampleRate;
        setAttackMs(60.0f);
        setReleaseMs(500.0f);
        reset();
    }

    void setAttackMs(float ms) { attack_ = timeCoef(ms, sr_); }
    void setReleaseMs(float ms) { release_ = timeCoef(ms, sr_); }
    void setDepthDb(float db) { duckGain_ = dbToLin(-std::fabs(db)); }

    inline float process(bool voice) noexcept {
        const float target = voice ? duckGain_ : 1.0f;
        gain_ += (target - gain_) * (target < gain_ ? attack_ : release_);
        return gain_;
    }

    float gain() const { return gain_; }
    void reset() { gain_ = 1.0f; }

private:
    float sr_ = 48000.0f;
    float gain_ = 1.0f, duckGain_ = 1.0f, attack_ = 1.0f, release_ = 1.0f;
};

}  // namespace av
