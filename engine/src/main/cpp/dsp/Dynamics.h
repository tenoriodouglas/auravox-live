#pragma once

#include <cmath>
#include "Math.h"

namespace av {

/**
 * Downward expander-style noise gate with hysteresis and hold.
 * Closing attenuates to `rangeDb` instead of hard muting, which sounds natural on a live mic.
 */
class NoiseGate {
public:
    void prepare(float sampleRate) {
        sr_ = sampleRate;
        envCoef_ = timeCoef(5.0f, sr_);
        attack_ = timeCoef(2.0f, sr_);
        release_ = timeCoef(120.0f, sr_);
        holdSamples_ = (int) (0.08f * sr_);
        setThresholdDb(-50.0f);
        setRangeDb(-40.0f);
        reset();
    }

    void setThresholdDb(float db) {
        openLevel_ = dbToLin(db);
        closeLevel_ = dbToLin(db - kHysteresisDb);
    }

    void setRangeDb(float db) { floorGain_ = dbToLin(db); }

    inline float process(float x) noexcept {
        const float rect = std::fabs(x);
        env_ += (rect - env_) * envCoef_;

        if (env_ > openLevel_) {
            open_ = true;
            hold_ = holdSamples_;
        } else if (open_ && env_ < closeLevel_) {
            if (hold_ > 0) --hold_;
            else open_ = false;
        }

        const float target = open_ ? 1.0f : floorGain_;
        gain_ += (target - gain_) * (target > gain_ ? attack_ : release_);
        return x * gain_;
    }

    bool isOpen() const { return open_; }
    float gain() const { return gain_; }

    void reset() {
        env_ = 0.0f;
        gain_ = floorGain_;
        hold_ = 0;
        open_ = false;
    }

    static constexpr float kHysteresisDb = 6.0f;

private:
    float sr_ = 48000.0f;
    float env_ = 0.0f, gain_ = 0.0f, floorGain_ = 0.01f;
    float envCoef_ = 1.0f, attack_ = 1.0f, release_ = 1.0f;
    float openLevel_ = 0.003f, closeLevel_ = 0.0015f;
    int holdSamples_ = 0, hold_ = 0;
    bool open_ = false;
};

/** Feed-forward peak compressor with soft knee and makeup gain. */
class Compressor {
public:
    void prepare(float sampleRate) {
        sr_ = sampleRate;
        setAttackMs(5.0f);
        setReleaseMs(120.0f);
        reset();
    }

    void setAttackMs(float ms) { attack_ = timeCoef(ms, sr_); }
    void setReleaseMs(float ms) { release_ = timeCoef(ms, sr_); }

    float thresholdDb = -20.0f;
    float ratio = 3.0f;
    float kneeDb = 6.0f;
    float makeupDb = 0.0f;

    /** Static curve: gain change in dB (<= 0) for an input level in dB. */
    float staticGainDb(float levelDb) const noexcept {
        const float slope = 1.0f - 1.0f / (ratio < 1.0f ? 1.0f : ratio);
        const float over = levelDb - thresholdDb;
        if (over <= -kneeDb * 0.5f) return 0.0f;
        if (over >= kneeDb * 0.5f || kneeDb <= 0.0f) return -over * slope;
        const float t = over + kneeDb * 0.5f;
        return -slope * t * t / (2.0f * kneeDb);
    }

    inline float process(float x) noexcept {
        const float rect = std::fabs(x);
        env_ += (rect - env_) * (rect > env_ ? attack_ : release_);
        grDb_ = staticGainDb(linToDb(env_));
        return x * dbToLin(grDb_ + makeupDb);
    }

    float gainReductionDb() const { return grDb_; }
    void reset() { env_ = 0.0f; grDb_ = 0.0f; }

private:
    float sr_ = 48000.0f;
    float env_ = 0.0f, attack_ = 1.0f, release_ = 1.0f, grDb_ = 0.0f;
};

/**
 * Stereo-linked brickwall limiter.
 * Gain drops instantly when a sample would cross the ceiling and recovers smoothly,
 * so the output can never exceed `ceiling`.
 */
class Limiter {
public:
    void prepare(float sampleRate) {
        release_ = timeCoef(80.0f, sampleRate);
        reset();
    }

    void setCeilingDb(float db) { ceiling_ = dbToLin(db); }
    float ceiling() const { return ceiling_; }

    inline void process(float &l, float &r) noexcept {
        const float peak = std::fmax(std::fabs(l), std::fabs(r));
        gain_ += (1.0f - gain_) * release_;
        if (peak * gain_ > ceiling_) gain_ = ceiling_ / peak;
        l = clampf(l * gain_, -ceiling_, ceiling_);
        r = clampf(r * gain_, -ceiling_, ceiling_);
    }

    float gain() const { return gain_; }
    void reset() { gain_ = 1.0f; }

private:
    float ceiling_ = 0.89f, gain_ = 1.0f, release_ = 1.0f;
};

}  // namespace av
