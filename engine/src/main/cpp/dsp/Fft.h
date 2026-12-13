#pragma once

#include <cmath>
#include <vector>

namespace av {

/**
 * In-place iterative radix-2 complex FFT with precomputed twiddles and bit-reversal.
 * All memory is allocated in prepare(); transform() is allocation-free.
 */
class Fft {
public:
    void prepare(int size) {
        n_ = size;
        log2n_ = 0;
        while ((1 << log2n_) < n_) ++log2n_;
        cosT_.resize((size_t) n_ / 2);
        sinT_.resize((size_t) n_ / 2);
        for (int i = 0; i < n_ / 2; ++i) {
            cosT_[(size_t) i] = (float) std::cos(2.0 * M_PI * i / n_);
            sinT_[(size_t) i] = (float) -std::sin(2.0 * M_PI * i / n_);
        }
        rev_.resize((size_t) n_);
        for (int i = 0; i < n_; ++i) {
            int r = 0;
            for (int b = 0; b < log2n_; ++b) r |= ((i >> b) & 1) << (log2n_ - 1 - b);
            rev_[(size_t) i] = r;
        }
    }

    int size() const { return n_; }

    /** Forward transform of `re`/`im` (length size()). */
    void transform(float *re, float *im) const noexcept {
        for (int i = 0; i < n_; ++i) {
            const int j = rev_[(size_t) i];
            if (j > i) {
                std::swap(re[i], re[j]);
                std::swap(im[i], im[j]);
            }
        }
        for (int len = 2; len <= n_; len <<= 1) {
            const int half = len >> 1;
            const int step = n_ / len;
            for (int start = 0; start < n_; start += len) {
                for (int k = 0; k < half; ++k) {
                    const float wr = cosT_[(size_t) (k * step)];
                    const float wi = sinT_[(size_t) (k * step)];
                    const int a = start + k, b = a + half;
                    const float tr = re[b] * wr - im[b] * wi;
                    const float ti = re[b] * wi + im[b] * wr;
                    re[b] = re[a] - tr;
                    im[b] = im[a] - ti;
                    re[a] += tr;
                    im[a] += ti;
                }
            }
        }
    }

private:
    int n_ = 0, log2n_ = 0;
    std::vector<float> cosT_, sinT_;
    std::vector<int> rev_;
};

}  // namespace av
