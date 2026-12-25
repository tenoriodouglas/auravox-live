#pragma once

#include <algorithm>
#include <cmath>
#include <vector>
#include "Biquad.h"
#include "Math.h"

namespace av {

/**
 * Vocal echo: repeats that alternate between left and right and lose bass and treble on
 * each pass, so they sit behind the voice instead of fighting it.
 *
 * While the singer is singing the repeats step back a little and bloom in the pauses,
 * which keeps the words clear with a strong echo. Every control is click-free: time
 * changes crossfade between two delays rather than bending the pitch.
 */
class VocalEcho {
public:
    static constexpr float kMinTimeMs = 80.0f, kMaxTimeMs = 800.0f;
    static constexpr float kMaxRepeats = 0.75f;  // always decays, whatever the UI sends

    void prepare(float sampleRate) {
        sr_ = sampleRate;
        int size = 1;
        while (size < (int) (kMaxTimeMs * 0.001f * sampleRate) + 4) size <<= 1;
        mask_ = size - 1;
        for (auto &s : sides_) {
            s.line.assign((size_t) size, 0.0f);
            s.lowCut.highPass(sampleRate, 200.0f, 0.707f);
            s.highCut.lowPass(sampleRate, 4500.0f, 0.707f);
        }
        mix_.prepare(0.0f, 40.0f, sampleRate);
        repeats_.prepare(0.35f, 40.0f, sampleRate);
        fadeStep_ = 1.0f / (0.04f * sampleRate);
        envAttack_ = timeCoef(15.0f, sampleRate);
        envRelease_ = timeCoef(90.0f, sampleRate);
        delay_ = nextDelay_ = wantedDelay_ = toSamples(320.0f);
        reset();
    }

    void reset() {
        for (auto &s : sides_) {
            std::fill(s.line.begin(), s.line.end(), 0.0f);
            s.lowCut.reset();
            s.highCut.reset();
        }
        write_ = 0;
        env_ = 0.0f;
        fade_ = 1.0f;
        delay_ = nextDelay_ = wantedDelay_;
    }

    /** 0 = off, 1 = first repeat almost as loud as the voice. */
    void setMix(float m) { mix_.set(0.9f * clampf(m, 0.0f, 1.0f)); }
    void setTimeMs(float ms) { wantedDelay_ = toSamples(clampf(ms, kMinTimeMs, kMaxTimeMs)); }
    /** How much of each repeat feeds the next one. */
    void setRepeats(float r) { repeats_.set(clampf(r, 0.0f, kMaxRepeats)); }

    /** Adds the repeats of `voice` to the stereo bus. */
    inline void process(float voice, float &l, float &r) noexcept {
        if (fade_ >= 1.0f && wantedDelay_ != delay_) {
            nextDelay_ = wantedDelay_;
            fade_ = 0.0f;
        }
        float a = tap(0, delay_), b = tap(1, delay_);
        if (fade_ < 1.0f) {
            fade_ = std::fmin(fade_ + fadeStep_, 1.0f);
            a += (tap(0, nextDelay_) - a) * fade_;
            b += (tap(1, nextDelay_) - b) * fade_;
            if (fade_ >= 1.0f) delay_ = nextDelay_;
        }

        // First repeat left, second right, and so on.
        a = sides_[0].filter(a);
        b = sides_[1].filter(b);
        const float feed = repeats_.next();
        sides_[0].line[(size_t) write_] = voice + b * feed;
        sides_[1].line[(size_t) write_] = a * feed;
        write_ = (write_ + 1) & mask_;

        const float rect = std::fabs(voice);
        env_ += (rect - env_) * (rect > env_ ? envAttack_ : envRelease_);
        const float wet = mix_.next() * (1.0f - kDuckDepth * std::fmin(env_ * kDuckSlope, 1.0f));

        // Each side leaks into the other so a single off-centre speaker still plays every repeat.
        l += (a + kSpread * b) * wet;
        r += (b + kSpread * a) * wet;
    }

private:
    static constexpr float kDuckDepth = 0.4f;  // -4.4 dB under a full voice
    static constexpr float kDuckSlope = 14.0f;
    static constexpr float kSpread = 0.6f;

    struct Side {
        std::vector<float> line;
        Biquad lowCut, highCut;
        inline float filter(float x) noexcept { return highCut.process(lowCut.process(x)); }
    };

    int toSamples(float ms) const { return (int) std::lround(ms * 0.001f * sr_); }
    inline float tap(int side, int delay) const noexcept {
        return sides_[side].line[(size_t) ((write_ - delay) & mask_)];
    }

    float sr_ = 48000.0f;
    Side sides_[2];
    Smoothed mix_, repeats_;
    int mask_ = 0, write_ = 0;
    int delay_ = 0, nextDelay_ = 0, wantedDelay_ = 0;
    float fade_ = 1.0f, fadeStep_ = 0.001f;
    float env_ = 0.0f, envAttack_ = 0.1f, envRelease_ = 0.001f;
};

}  // namespace av
