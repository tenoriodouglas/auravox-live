#pragma once

#include <atomic>
#include "SpscRing.h"

namespace av {

/**
 * Taps the final stereo mix for recording. The audio thread pushes while enabled; a
 * reader thread pops and encodes. A full ring drops frames (counted) instead of blocking.
 */
class RecordTap {
public:
    static constexpr int kRingFrames = 1 << 17;  // ~2.7 s at 48 kHz

    /** Non-realtime; allocated once so a re-prepare never races the reader. */
    void prepare() {
        if (ring_.capacity() < kRingFrames) ring_.prepare(kRingFrames);
    }

    /** Reader side, before reading starts. */
    void start() {
        ring_.drain();
        overruns_.store(0, std::memory_order_relaxed);
        enabled_.store(true, std::memory_order_release);
    }

    void stop() { enabled_.store(false, std::memory_order_release); }

    bool enabled() const { return enabled_.load(std::memory_order_acquire); }

    /** Audio thread. */
    inline void write(const float *stereo, int frames) noexcept {
        if (!enabled_.load(std::memory_order_relaxed)) return;
        const int pushed = ring_.push(stereo, frames);
        if (pushed < frames) overruns_.fetch_add(frames - pushed, std::memory_order_relaxed);
    }

    /** Reader thread. */
    int read(float *stereo, int maxFrames) noexcept { return ring_.pop(stereo, maxFrames); }

    int overruns() const { return overruns_.load(std::memory_order_relaxed); }

private:
    SpscRing ring_;
    std::atomic<bool> enabled_{false};
    std::atomic<int> overruns_{0};
};

}  // namespace av
