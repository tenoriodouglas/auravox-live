#pragma once

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <vector>

namespace av {

/**
 * Lock-free single-producer/single-consumer ring of interleaved stereo frames.
 * The decoder thread pushes, the audio thread pops. Capacity is fixed in prepare().
 */
class SpscRing {
public:
    void prepare(int capacityFrames) {
        int size = 1;
        while (size < capacityFrames) size <<= 1;
        mask_ = size - 1;
        buf_.assign((size_t) size * 2, 0.0f);
        write_.store(0, std::memory_order_relaxed);
        read_.store(0, std::memory_order_relaxed);
    }

    int capacity() const { return mask_ + 1; }

    /** Producer. Returns frames accepted. */
    int push(const float *interleaved, int frames) noexcept {
        const int64_t w = write_.load(std::memory_order_relaxed);
        const int64_t r = read_.load(std::memory_order_acquire);
        const int n = std::min(frames, capacity() - (int) (w - r));
        for (int i = 0; i < n; ++i) {
            const size_t slot = (size_t) ((w + i) & mask_) * 2;
            buf_[slot] = interleaved[i * 2];
            buf_[slot + 1] = interleaved[i * 2 + 1];
        }
        write_.store(w + n, std::memory_order_release);
        return n;
    }

    /** Consumer. */
    int available() const {
        return (int) (write_.load(std::memory_order_acquire) - read_.load(std::memory_order_relaxed));
    }

    /** Producer. */
    int space() const {
        return capacity() - (int) (write_.load(std::memory_order_relaxed) -
                                   read_.load(std::memory_order_acquire));
    }

    /** Consumer. Copies out and consumes. */
    int pop(float *out, int frames) noexcept {
        const int64_t r = read_.load(std::memory_order_relaxed);
        const int n = std::min(frames, available());
        for (int i = 0; i < n; ++i) {
            const size_t slot = (size_t) ((r + i) & mask_) * 2;
            out[i * 2] = buf_[slot];
            out[i * 2 + 1] = buf_[slot + 1];
        }
        read_.store(r + n, std::memory_order_release);
        return n;
    }

    /** Consumer. Drops everything currently buffered (used on track change). */
    void drain() noexcept { read_.store(write_.load(std::memory_order_acquire), std::memory_order_release); }

private:
    std::vector<float> buf_;
    int mask_ = 0;
    std::atomic<int64_t> write_{0};
    std::atomic<int64_t> read_{0};
};

}  // namespace av
