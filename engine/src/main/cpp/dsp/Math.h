#pragma once

#include <cmath>
#include <cstdint>

namespace av {

constexpr float kPi = 3.14159265358979323846f;

/** Flushes denormals to zero on ARM; decaying tails otherwise cost ~100x CPU. */
inline void enableFlushDenormals() {
#if defined(__aarch64__)
    uint64_t fpcr;
    asm volatile("mrs %0, fpcr" : "=r"(fpcr));
    fpcr |= (1ULL << 24);
    asm volatile("msr fpcr, %0" : : "r"(fpcr));
#elif defined(__arm__)
    uint32_t fpscr;
    asm volatile("vmrs %0, fpscr" : "=r"(fpscr));
    fpscr |= (1u << 24);
    asm volatile("vmsr fpscr, %0" : : "r"(fpscr));
#endif
}

inline float dbToLin(float db) { return std::pow(10.0f, db * 0.05f); }

inline float linToDb(float lin) { return lin < 1e-7f ? -140.0f : 20.0f * std::log10(lin); }

inline float powToDb(float p) { return p < 1e-14f ? -140.0f : 10.0f * std::log10(p); }

inline float clampf(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }

/** One-pole smoothing coefficient for a time constant in ms. */
inline float timeCoef(float ms, float rate) {
    if (ms <= 0.0f || rate <= 0.0f) return 1.0f;
    return 1.0f - std::exp(-1.0f / (ms * 0.001f * rate));
}

/** One-pole parameter smoother; avoids zipper noise on gain changes. */
class Smoothed {
public:
    void prepare(float initial, float ms, float rate) {
        value_ = target_ = initial;
        coef_ = timeCoef(ms, rate);
    }

    void set(float target) { target_ = target; }
    void snap(float v) { value_ = target_ = v; }

    inline float next() noexcept {
        value_ += (target_ - value_) * coef_;
        return value_;
    }

    float current() const { return value_; }
    float target() const { return target_; }

private:
    float value_ = 0.0f, target_ = 0.0f, coef_ = 1.0f;
};

}  // namespace av
