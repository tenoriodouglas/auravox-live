#pragma once

#include <algorithm>
#include <cstdint>
#include <vector>

namespace av {

/** Single-thread mono FIFO with fixed capacity (power of two). Overflow drops the oldest. */
class MonoFifo {
public:
    void prepare(int capacityFrames) {
        int size = 1;
        while (size < capacityFrames) size <<= 1;
        buf_.assign((size_t) size, 0.0f);
        mask_ = size - 1;
        clear();
    }

    void clear() { write_ = read_ = 0; }
    int capacity() const { return mask_ + 1; }
    int available() const { return (int) (write_ - read_); }
    int space() const { return capacity() - available(); }

    void write(const float *src, int n) noexcept {
        for (int i = 0; i < n; ++i) buf_[(size_t) ((write_ + i) & mask_)] = src[i];
        write_ += n;
        if (available() > capacity()) read_ = write_ - capacity();
    }

    void writeZeros(int n) noexcept {
        for (int i = 0; i < n; ++i) buf_[(size_t) ((write_ + i) & mask_)] = 0.0f;
        write_ += n;
        if (available() > capacity()) read_ = write_ - capacity();
    }

    /** Reads exactly n frames or nothing. */
    bool read(float *dst, int n) noexcept {
        if (available() < n) return false;
        for (int i = 0; i < n; ++i) dst[i] = buf_[(size_t) ((read_ + i) & mask_)];
        read_ += n;
        return true;
    }

    void skip(int n) noexcept { read_ += std::min(n, available()); }

private:
    std::vector<float> buf_;
    int mask_ = 0;
    int64_t write_ = 0, read_ = 0;
};

}  // namespace av
