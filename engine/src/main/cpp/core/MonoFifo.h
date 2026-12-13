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

/**
 * Capture cushion policy (from the Auravox engine): a block is either fully
 * continuous audio or refused; the cushion grows by one burst whenever it proved
 * too small, capped so a broken device cannot add latency forever.
 */
struct FifoPolicy {
    int burst = 1;
    int cushion = 1;
    int maxCushion = 4;
    bool primed = false;

    void configure(int burstFrames, int maxBursts = 4) {
        burst = std::max(burstFrames, 1);
        cushion = burst;
        maxCushion = burst * maxBursts;
        primed = false;
    }

    void reset() { primed = false; }

    void trim(MonoFifo &fifo, int frames) noexcept {
        const int maxFill = frames + cushion * 3;
        if (fifo.available() > maxFill) fifo.skip(fifo.available() - maxFill);
    }

    bool serve(MonoFifo &fifo, float *dst, int frames) noexcept {
        if (!primed) {
            if (fifo.available() < frames + cushion) {
                std::fill(dst, dst + frames, 0.0f);
                return false;
            }
            primed = true;
        }
        if (fifo.read(dst, frames)) return true;
        std::fill(dst, dst + frames, 0.0f);
        primed = false;
        if (cushion + burst <= maxCushion) cushion += burst;
        return false;
    }
};

}  // namespace av
