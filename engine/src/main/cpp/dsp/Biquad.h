#pragma once

#include <cmath>
#include "Math.h"

namespace av {

/** Transposed direct form II biquad with RBJ cookbook designs. */
class Biquad {
public:
    inline float process(float x) noexcept {
        const float y = b0_ * x + z1_;
        z1_ = b1_ * x - a1_ * y + z2_;
        z2_ = b2_ * x - a2_ * y;
        return y;
    }

    void reset() { z1_ = z2_ = 0.0f; }

    void identity() { set(1.0, 0.0, 0.0, 0.0, 0.0); }

    void highPass(float sr, float freq, float q) {
        const double w0 = 2.0 * M_PI * freq / sr;
        const double c = std::cos(w0), alpha = std::sin(w0) / (2.0 * q);
        const double a0 = 1.0 + alpha;
        set((1.0 + c) / 2.0 / a0, -(1.0 + c) / a0, (1.0 + c) / 2.0 / a0, -2.0 * c / a0,
            (1.0 - alpha) / a0);
    }

    void lowPass(float sr, float freq, float q) {
        const double w0 = 2.0 * M_PI * freq / sr;
        const double c = std::cos(w0), alpha = std::sin(w0) / (2.0 * q);
        const double a0 = 1.0 + alpha;
        set((1.0 - c) / 2.0 / a0, (1.0 - c) / a0, (1.0 - c) / 2.0 / a0, -2.0 * c / a0,
            (1.0 - alpha) / a0);
    }

    /** Peaking EQ; with negative gain this is the variable-depth notch used by the suppressor. */
    void peaking(float sr, float freq, float q, float gainDb) {
        const double A = std::pow(10.0, gainDb / 40.0);
        const double w0 = 2.0 * M_PI * freq / sr;
        const double c = std::cos(w0), alpha = std::sin(w0) / (2.0 * q);
        const double a0 = 1.0 + alpha / A;
        set((1.0 + alpha * A) / a0, -2.0 * c / a0, (1.0 - alpha * A) / a0, -2.0 * c / a0,
            (1.0 - alpha / A) / a0);
    }

    void lowShelf(float sr, float freq, float gainDb) {
        const double A = std::pow(10.0, gainDb / 40.0);
        const double w0 = 2.0 * M_PI * freq / sr;
        const double c = std::cos(w0);
        const double alpha = std::sin(w0) * 0.5 * M_SQRT2;  // slope S = 1
        const double sa = 2.0 * std::sqrt(A) * alpha;
        const double a0 = (A + 1.0) + (A - 1.0) * c + sa;
        set(A * ((A + 1.0) - (A - 1.0) * c + sa) / a0, 2.0 * A * ((A - 1.0) - (A + 1.0) * c) / a0,
            A * ((A + 1.0) - (A - 1.0) * c - sa) / a0, -2.0 * ((A - 1.0) + (A + 1.0) * c) / a0,
            ((A + 1.0) + (A - 1.0) * c - sa) / a0);
    }

    void highShelf(float sr, float freq, float gainDb) {
        const double A = std::pow(10.0, gainDb / 40.0);
        const double w0 = 2.0 * M_PI * freq / sr;
        const double c = std::cos(w0);
        const double alpha = std::sin(w0) * 0.5 * M_SQRT2;
        const double sa = 2.0 * std::sqrt(A) * alpha;
        const double a0 = (A + 1.0) - (A - 1.0) * c + sa;
        set(A * ((A + 1.0) + (A - 1.0) * c + sa) / a0, -2.0 * A * ((A - 1.0) + (A + 1.0) * c) / a0,
            A * ((A + 1.0) + (A - 1.0) * c - sa) / a0, 2.0 * ((A - 1.0) - (A + 1.0) * c) / a0,
            ((A + 1.0) - (A - 1.0) * c - sa) / a0);
    }

    /** Magnitude response in dB at `freq`; used by tests and diagnostics only. */
    double magnitudeDb(float sr, float freq) const {
        const double w = 2.0 * M_PI * freq / sr;
        const double cr = std::cos(w), ci = -std::sin(w);     // z^-1
        const double c2r = std::cos(2 * w), c2i = -std::sin(2 * w);  // z^-2
        const double nr = b0_ + b1_ * cr + b2_ * c2r, ni = b1_ * ci + b2_ * c2i;
        const double dr = 1.0 + a1_ * cr + a2_ * c2r, di = a1_ * ci + a2_ * c2i;
        const double mag = std::sqrt((nr * nr + ni * ni) / (dr * dr + di * di));
        return 20.0 * std::log10(mag + 1e-30);
    }

private:
    void set(double b0, double b1, double b2, double a1, double a2) {
        b0_ = (float) b0; b1_ = (float) b1; b2_ = (float) b2;
        a1_ = (float) a1; a2_ = (float) a2;
    }

    float b0_ = 1.0f, b1_ = 0.0f, b2_ = 0.0f, a1_ = 0.0f, a2_ = 0.0f;
    float z1_ = 0.0f, z2_ = 0.0f;
};

}  // namespace av
