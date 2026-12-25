#pragma once

#include <algorithm>
#include <cmath>
#include <vector>
#include "Biquad.h"
#include "Math.h"

namespace av {

/**
 * Vocal reverb: a feedback delay network of eight lines.
 *
 *   voice -> band limit -> pre-delay -> four diffusers -> eight mixed delay lines -> stereo
 *
 * The pre-delay keeps the words in front of the room, the diffusers turn consonants into a
 * smooth wash instead of a rattle, and slow modulation of the lines removes the metallic
 * ring of a static network. Treble dies faster than the mids, as in a real hall. The wet
 * level does not depend on the decay time. Mono in, stereo wet added to l/r.
 */
class Reverb {
public:
    static constexpr float kMinDecay = 0.4f, kMaxDecay = 5.0f;

    void prepare(float sampleRate) {
        // Unrelated lengths, so the echoes of different lines never pile up.
        static const float kLineMs[kLines] = {29.3f, 34.7f, 39.1f, 45.7f, 52.9f, 59.3f, 67.1f, 76.3f};
        static const float kDiffuserMs[kDiffusers] = {4.77f, 3.59f, 12.73f, 9.31f};
        sr_ = sampleRate;
        for (int i = 0; i < kLines; ++i) {
            length_[i] = kLineMs[i] * 0.001f * sampleRate;
            lines_[i].prepare((int) length_[i] + (int) kModDepth + 4);
            const double w = 2.0 * M_PI * (0.31 + 0.13 * i) / sampleRate;
            lfoCos_[i] = (float) std::cos(w);
            lfoSin_[i] = (float) std::sin(w);
        }
        for (int i = 0; i < kDiffusers; ++i) {
            diffuserLength_[i] = (int) (kDiffuserMs[i] * 0.001f * sampleRate);
            diffusers_[i].prepare(diffuserLength_[i] + 1);
        }
        preDelay_.prepare((int) (0.06f * sampleRate) + 2);
        lowCut_.highPass(sampleRate, 180.0f, 0.707f);
        highCut_.lowPass(sampleRate, 7500.0f, 0.707f);
        glide_ = timeCoef(60.0f, sampleRate);
        mix_.prepare(0.0f, 40.0f, sampleRate);
        setDecay(1.6f);
        reset();
    }

    void reset() {
        for (auto &l : lines_) l.clear();
        for (auto &d : diffusers_) d.clear();
        preDelay_.clear();
        lowCut_.reset();
        highCut_.reset();
        for (int i = 0; i < kLines; ++i) {
            damp_[i] = 0.0f;
            gain_[i] = targetGain_[i];
            lfoX_[i] = std::cos((float) i);
            lfoY_[i] = std::sin((float) i);
        }
        inGain_ = targetInGain_;
        dampCoef_ = targetDamp_;
        preFade_ = 1.0f;
        preLength_ = nextPre_ = wantedPre_;
    }

    /** 0 = off, 1 = the room as loud as the voice. */
    void setMix(float m) { mix_.set(clampf(m, 0.0f, 1.0f)); }

    /** Seconds for the tail to fall 60 dB. Larger rooms also get a longer pre-delay. */
    void setDecay(float seconds) {
        const float t = clampf(seconds, kMinDecay, kMaxDecay);
        for (int i = 0; i < kLines; ++i) targetGain_[i] = std::pow(10.0f, -3.0f * length_[i] / (t * sr_));
        // A longer tail stacks more energy; feed it less so the wet level stays put.
        targetInGain_ = 0.27f / std::sqrt(t);
        // Highs decay in roughly half the time.
        targetDamp_ = clampf(0.30f + 0.12f * t, 0.30f, 0.72f);
        wantedPre_ = (int) ((0.010f + 0.030f * (t - kMinDecay) / (kMaxDecay - kMinDecay)) * sr_);
    }

    inline void process(float voice, float &l, float &r) noexcept {
        inGain_ += (targetInGain_ - inGain_) * glide_;
        dampCoef_ += (targetDamp_ - dampCoef_) * glide_;

        preDelay_.push(highCut_.process(lowCut_.process(voice)));
        float x = preDelayed() * inGain_;
        for (int i = 0; i < kDiffusers; ++i) {
            const float g = i < 2 ? 0.75f : 0.625f;
            const float delayed = diffusers_[i].at(diffuserLength_[i] - 1);
            const float in = x - g * delayed;
            diffusers_[i].push(in);
            x = delayed + g * in;
        }

        float out[kLines], sum = 0.0f;
        for (int i = 0; i < kLines; ++i) {
            const float c = lfoX_[i] * lfoCos_[i] - lfoY_[i] * lfoSin_[i];
            lfoY_[i] = lfoX_[i] * lfoSin_[i] + lfoY_[i] * lfoCos_[i];
            lfoX_[i] = c;
            gain_[i] += (targetGain_[i] - gain_[i]) * glide_;
            const float tap = lines_[i].read(length_[i] - 1.0f + kModDepth * c);
            damp_[i] += (tap - damp_[i]) * dampCoef_;
            out[i] = damp_[i] * gain_[i];
            sum += out[i];
        }
        // Householder mixing: every line feeds all the others without adding energy.
        sum *= 2.0f / (float) kLines;
        for (int i = 0; i < kLines; ++i) lines_[i].push(x + out[i] - sum);

        const float mix = mix_.next();
        l += (out[0] - out[2] + out[4] - out[6]) * mix * kOutput;
        r += (out[1] - out[3] + out[5] - out[7]) * mix * kOutput;
    }

private:
    static constexpr int kLines = 8, kDiffusers = 4;
    static constexpr float kModDepth = 7.0f;  // samples
    static constexpr float kOutput = 2.4f;  // full mix lands a few dB under the voice

    /** Power-of-two ring; at(0) is the newest sample. */
    struct Line {
        std::vector<float> buf;
        int mask = 0, write = 0;
        void prepare(int n) {
            int size = 1;
            while (size < n + 2) size <<= 1;
            buf.assign((size_t) size, 0.0f);
            mask = size - 1;
        }
        void clear() { std::fill(buf.begin(), buf.end(), 0.0f); write = 0; }
        inline void push(float x) noexcept {
            write = (write + 1) & mask;
            buf[(size_t) write] = x;
        }
        inline float at(int delay) const noexcept { return buf[(size_t) ((write - delay) & mask)]; }
        inline float read(float delay) const noexcept {
            const int i = (int) delay;
            const float a = at(i);
            return a + (at(i + 1) - a) * (delay - (float) i);
        }
    };

    /** Pre-delay changes crossfade, so moving the slider never clicks. */
    inline float preDelayed() noexcept {
        if (preFade_ >= 1.0f && wantedPre_ != preLength_) {
            nextPre_ = wantedPre_;
            preFade_ = 0.0f;
        }
        const float a = preDelay_.at(preLength_);
        if (preFade_ >= 1.0f) return a;
        const float b = preDelay_.at(nextPre_);
        preFade_ = std::fmin(preFade_ + 1.0f / (0.04f * sr_), 1.0f);
        if (preFade_ >= 1.0f) preLength_ = nextPre_;
        return a + (b - a) * preFade_;
    }

    float sr_ = 48000.0f;
    Line lines_[kLines], diffusers_[kDiffusers], preDelay_;
    float length_[kLines] = {}, gain_[kLines] = {}, targetGain_[kLines] = {}, damp_[kLines] = {};
    float lfoX_[kLines] = {}, lfoY_[kLines] = {}, lfoCos_[kLines] = {}, lfoSin_[kLines] = {};
    int diffuserLength_[kDiffusers] = {};
    int preLength_ = 0, nextPre_ = 0, wantedPre_ = 0;
    float preFade_ = 1.0f, glide_ = 0.01f;
    float inGain_ = 0.2f, targetInGain_ = 0.2f, dampCoef_ = 0.5f, targetDamp_ = 0.5f;
    Biquad lowCut_, highCut_;
    Smoothed mix_;
};

}  // namespace av
