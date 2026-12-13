#pragma once

#include <algorithm>
#include <vector>

namespace av {

/** Mono delay line with a runtime delay up to the capacity set in prepare(). */
class DelayLine {
public:
    void prepare(int maxDelay) {
        buf_.assign((size_t) maxDelay + 1, 0.0f);
        write_ = 0;
        delay_ = 0;
    }

    void setDelay(int samples) { delay_ = std::clamp(samples, 0, (int) buf_.size() - 1); }
    int delay() const { return delay_; }

    void reset() {
        std::fill(buf_.begin(), buf_.end(), 0.0f);
        write_ = 0;
    }

    /** In-place on a block. */
    void process(float *x, int frames) noexcept {
        const int size = (int) buf_.size();
        for (int i = 0; i < frames; ++i) {
            buf_[(size_t) write_] = x[i];
            int r = write_ - delay_;
            if (r < 0) r += size;
            x[i] = buf_[(size_t) r];
            if (++write_ >= size) write_ = 0;
        }
    }

private:
    std::vector<float> buf_;
    int write_ = 0, delay_ = 0;
};

}  // namespace av
