#pragma once

#include <algorithm>
#include <vector>
#include "Math.h"

namespace av {

/**
 * Light Freeverb-style room (4 damped combs + 2 allpasses per side).
 * Mono in, wet stereo added to l/r. Buffers are sized in prepare().
 */
class Reverb {
public:
    void prepare(float sampleRate) {
        static const int kComb[kCombs] = {1116, 1277, 1422, 1557};
        static const int kAllpass[kAllpasses] = {556, 341};
        const float scale = sampleRate / 44100.0f;
        for (int i = 0; i < kCombs; ++i) {
            left_.combs[i].resize((int) ((float) kComb[i] * scale));
            right_.combs[i].resize((int) ((float) kComb[i] * scale) + 23);
        }
        for (int i = 0; i < kAllpasses; ++i) {
            left_.allpasses[i].resize((int) ((float) kAllpass[i] * scale));
            right_.allpasses[i].resize((int) ((float) kAllpass[i] * scale) + 11);
        }
        mix_.prepare(0.0f, 40.0f, sampleRate);
    }

    void setMix(float m) { mix_.set(clampf(m, 0.0f, 1.0f)); }

    inline void process(float x, float &l, float &r) noexcept {
        const float mix = mix_.next();
        const float in = x * 0.03f;
        l += left_.process(in) * mix;
        r += right_.process(in) * mix;
    }

    void reset() {
        left_.reset();
        right_.reset();
    }

private:
    static constexpr int kCombs = 4;
    static constexpr int kAllpasses = 2;

    struct Comb {
        std::vector<float> buf;
        int idx = 0;
        float store = 0.0f;
        void resize(int n) { buf.assign((size_t) std::max(n, 1), 0.0f); idx = 0; store = 0.0f; }
        inline float process(float x) noexcept {
            const float out = buf[(size_t) idx];
            store = out * 0.75f + store * 0.25f;  // damping
            buf[(size_t) idx] = x + store * 0.78f;  // short, light room
            if (++idx >= (int) buf.size()) idx = 0;
            return out;
        }
        void reset() { std::fill(buf.begin(), buf.end(), 0.0f); idx = 0; store = 0.0f; }
    };

    struct Allpass {
        std::vector<float> buf;
        int idx = 0;
        void resize(int n) { buf.assign((size_t) std::max(n, 1), 0.0f); idx = 0; }
        inline float process(float x) noexcept {
            const float b = buf[(size_t) idx];
            buf[(size_t) idx] = x + b * 0.5f;
            if (++idx >= (int) buf.size()) idx = 0;
            return b - x;
        }
        void reset() { std::fill(buf.begin(), buf.end(), 0.0f); idx = 0; }
    };

    struct Side {
        Comb combs[kCombs];
        Allpass allpasses[kAllpasses];
        inline float process(float in) noexcept {
            float wet = 0.0f;
            for (auto &c : combs) wet += c.process(in);
            for (auto &a : allpasses) wet = a.process(wet);
            return wet;
        }
        void reset() {
            for (auto &c : combs) c.reset();
            for (auto &a : allpasses) a.reset();
        }
    };

    Side left_, right_;
    Smoothed mix_;
};

}  // namespace av
