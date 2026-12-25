#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>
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
        release_ = timeCoef(180.0f, sr_);
        holdSamples_ = (int) (0.2f * sr_);  // long enough to keep word endings and breaths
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
 * Stereo-linked brickwall limiter with 1.5 ms of look-ahead.
 *
 * The gain each sample needs is held (sliding minimum) and averaged over the look-ahead, so
 * the reduction is already in place, as a smooth ramp, when the peak comes out. Dropping
 * the gain on the peak itself bends the waveform and is heard as crackle on loud notes.
 */
class Limiter {
public:
    void prepare(float sampleRate) {
        size_ = std::max((int) std::lround(0.0015f * sampleRate), 2);
        release_ = timeCoef(80.0f, sampleRate);
        left_.assign((size_t) size_, 0.0f);
        right_.assign((size_t) size_, 0.0f);
        average_.assign((size_t) size_, 1.0f);
        minValue_.assign((size_t) size_, 1.0f);
        minTime_.assign((size_t) size_, 0);
        reset();
    }

    void setCeilingDb(float db) { ceiling_ = dbToLin(db); }
    float ceiling() const { return ceiling_; }
    int latencySamples() const { return size_ - 1; }

    inline void process(float &l, float &r) noexcept {
        const float peak = std::fmax(std::fabs(l), std::fabs(r));
        const float needed = peak > ceiling_ ? ceiling_ / peak : 1.0f;

        // Monotonic queue: its front is the lowest gain needed within the look-ahead.
        while (count_ > 0 && minValue_[(size_t) slot(count_ - 1)] >= needed) --count_;
        if (count_ > 0 && minTime_[(size_t) head_] <= time_ - size_) {
            head_ = head_ + 1 == size_ ? 0 : head_ + 1;
            --count_;
        }
        minValue_[(size_t) slot(count_)] = needed;
        minTime_[(size_t) slot(count_)] = time_;
        ++count_;
        ++time_;

        held_ = std::fmin(minValue_[(size_t) head_], held_ + (1.0f - held_) * release_);
        sum_ += (double) held_ - (double) average_[(size_t) pos_];
        average_[(size_t) pos_] = held_;
        gain_ = (float) (sum_ / size_);

        left_[(size_t) pos_] = l;
        right_[(size_t) pos_] = r;
        pos_ = pos_ + 1 == size_ ? 0 : pos_ + 1;
        l = clampf(left_[(size_t) pos_] * gain_, -ceiling_, ceiling_);
        r = clampf(right_[(size_t) pos_] * gain_, -ceiling_, ceiling_);
    }

    float gain() const { return gain_; }

    void reset() {
        std::fill(left_.begin(), left_.end(), 0.0f);
        std::fill(right_.begin(), right_.end(), 0.0f);
        std::fill(average_.begin(), average_.end(), 1.0f);
        sum_ = (double) size_;
        held_ = gain_ = 1.0f;
        pos_ = head_ = count_ = 0;
        time_ = 0;
    }

private:
    int slot(int i) const { return (head_ + i) % size_; }

    float ceiling_ = 0.89f, gain_ = 1.0f, held_ = 1.0f, release_ = 1.0f;
    double sum_ = 0.0;
    int size_ = 2, pos_ = 0, head_ = 0, count_ = 0;
    int64_t time_ = 0;
    std::vector<float> left_, right_, average_, minValue_;
    std::vector<int64_t> minTime_;
};

}  // namespace av
