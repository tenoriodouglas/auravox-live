#pragma once

#include <atomic>
#include <cmath>
#include <cstdio>
#include <functional>
#include <random>
#include <string>
#include <vector>

namespace test {

struct Case {
    const char *name;
    std::function<void()> fn;
};

inline std::vector<Case> &registry() {
    static std::vector<Case> cases;
    return cases;
}

struct Registrar {
    Registrar(const char *name, std::function<void()> fn) { registry().push_back({name, std::move(fn)}); }
};

inline int &failures() {
    static int f = 0;
    return f;
}

inline void expect(bool ok, const char *expr, const char *file, int line, const std::string &detail) {
    if (ok) return;
    ++failures();
    std::printf("    FAIL %s:%d  %s  %s\n", file, line, expr, detail.c_str());
}

inline std::string fmt(const char *pattern, double a, double b = 0.0) {
    char buf[200];
    std::snprintf(buf, sizeof(buf), pattern, a, b);
    return buf;
}

/** Counts heap allocations while armed; used to prove the audio path never allocates. */
extern std::atomic<bool> gCountAllocations;
extern std::atomic<long> gAllocations;

struct AllocationScope {
    AllocationScope() {
        gAllocations.store(0);
        gCountAllocations.store(true);
    }
    ~AllocationScope() { gCountAllocations.store(false); }
    long count() const { return gAllocations.load(); }
};

// ---- signal helpers ----

inline std::vector<float> sine(float freq, float sr, int frames, float amp = 0.5f, float phase = 0.0f) {
    std::vector<float> out((size_t) frames);
    for (int i = 0; i < frames; ++i) out[(size_t) i] = amp * std::sin(2.0f * (float) M_PI * freq * i / sr + phase);
    return out;
}

inline std::vector<float> noise(int frames, float amp, unsigned seed = 1) {
    std::mt19937 rng(seed);
    std::normal_distribution<float> dist(0.0f, amp);
    std::vector<float> out((size_t) frames);
    for (auto &v : out) v = dist(rng);
    return out;
}

inline float rms(const float *x, int n) {
    double s = 0.0;
    for (int i = 0; i < n; ++i) s += (double) x[i] * x[i];
    return (float) std::sqrt(s / std::max(n, 1));
}

inline float rmsDb(const float *x, int n) { return 20.0f * std::log10(rms(x, n) + 1e-12f); }

/** Amplitude of one frequency by direct correlation. */
inline float toneAmplitude(const float *x, int n, float freq, float sr) {
    double re = 0.0, im = 0.0;
    for (int i = 0; i < n; ++i) {
        const double w = 2.0 * M_PI * freq * i / sr;
        re += x[i] * std::cos(w);
        im += x[i] * std::sin(w);
    }
    return (float) (2.0 * std::sqrt(re * re + im * im) / n);
}

/** Voice-like source: harmonic series with vibrato and a syllable envelope. */
inline std::vector<float> sungVowel(float f0, float sr, int frames, float amp = 0.2f) {
    std::vector<float> out((size_t) frames);
    double phase = 0.0;
    for (int i = 0; i < frames; ++i) {
        const float t = (float) i / sr;
        const float vib = 1.0f + 0.012f * std::sin(2.0f * (float) M_PI * 5.5f * t);
        phase += 2.0 * M_PI * f0 * vib / sr;
        float v = 0.0f;
        for (int h = 1; h <= 10; ++h) v += std::sin((float) (phase * h)) / (float) h;
        const float syllable = 0.6f + 0.4f * std::sin(2.0f * (float) M_PI * 2.0f * t);
        out[(size_t) i] = v * amp * syllable;
    }
    return out;
}

}  // namespace test

#define TEST_CASE(name)                                               \
    static void name();                                               \
    static test::Registrar name##_registrar(#name, name);             \
    static void name()

#define EXPECT(cond, detail) test::expect((cond), #cond, __FILE__, __LINE__, (detail))
