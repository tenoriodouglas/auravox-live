#pragma once

#include <cmath>

namespace av {

/**
 * Streaming stereo resampler, 4-point cubic Hermite interpolation.
 * `pull(dst, frames, source)` asks `source(float* stereo, int frames) -> int` for input
 * as needed; missing input is treated as silence. Allocation-free.
 */
class StereoResampler {
public:
    void setRatio(double sourceRate, double targetRate) {
        step_ = targetRate > 0.0 ? sourceRate / targetRate : 1.0;
    }

    double step() const { return step_; }

    void reset() {
        for (auto &h : hist_) h[0] = h[1] = 0.0f;
        frac_ = 0.0;
    }

    /** Returns how many input frames were actually available (for underrun accounting). */
    template <typename Source>
    int pull(float *dst, int frames, Source &&source) noexcept {
        int consumed = 0;
        for (int i = 0; i < frames; ++i) {
            while (frac_ >= 1.0) {
                float in[2] = {0.0f, 0.0f};
                consumed += source(in, 1);
                hist_[0][0] = hist_[1][0]; hist_[0][1] = hist_[1][1];
                hist_[1][0] = hist_[2][0]; hist_[1][1] = hist_[2][1];
                hist_[2][0] = hist_[3][0]; hist_[2][1] = hist_[3][1];
                hist_[3][0] = in[0];       hist_[3][1] = in[1];
                frac_ -= 1.0;
            }
            const float t = (float) frac_;
            for (int c = 0; c < 2; ++c) {
                const float y0 = hist_[0][c], y1 = hist_[1][c], y2 = hist_[2][c], y3 = hist_[3][c];
                const float c1 = 0.5f * (y2 - y0);
                const float c2 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3;
                const float c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2);
                dst[i * 2 + c] = ((c3 * t + c2) * t + c1) * t + y1;
            }
            frac_ += step_;
        }
        return consumed;
    }

private:
    float hist_[4][2]{};
    double frac_ = 0.0;
    double step_ = 1.0;
};

}  // namespace av
