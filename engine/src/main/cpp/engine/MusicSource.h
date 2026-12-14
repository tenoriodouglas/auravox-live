#pragma once

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <vector>
#include "../core/SpscRing.h"
#include "../dsp/Resampler.h"

namespace av {

/**
 * Internal music player buffer. A decoder thread pushes interleaved stereo PCM at the
 * file's rate; the audio thread resamples it to the engine rate. All control is through
 * atomics so neither side ever blocks the other.
 */
class MusicSource {
public:
    void prepare(int engineRate, int maxBlock) {
        engineRate_ = engineRate;
        // Allocated once and never resized: the decoder thread may be pushing while the
        // engine re-prepares after a route change.
        if (ring_.capacity() < kRingFrames) ring_.prepare(kRingFrames);
        // Up to 4x rate conversion per block plus interpolation history.
        staging_.assign((size_t) (maxBlock * 4 + 8) * 2, 0.0f);
        resampler_.reset();
        appliedRate_ = 0;
    }

    // ---- control thread ----

    /** Declares the format of the next track. Call after flush() completed. */
    void setSource(int sourceRate, int64_t totalFrames) {
        sourceRate_.store(sourceRate, std::memory_order_relaxed);
        totalFrames_.store(totalFrames, std::memory_order_relaxed);
        consumed_.store(0, std::memory_order_relaxed);
        endOfStream_.store(false, std::memory_order_relaxed);
    }

    /** Asks the audio thread to drop buffered audio; poll flushPending() for completion. */
    void requestFlush() { flush_.store(true, std::memory_order_release); }
    bool flushPending() const { return flush_.load(std::memory_order_acquire); }

    /** Drops buffered audio directly; only valid while the audio thread is not running. */
    void flushOffline() {
        ring_.drain();
        resampler_.reset();
        staged_ = stagedRead_ = 0;
        flush_.store(false, std::memory_order_release);
    }

    void setPlaying(bool on) { playing_.store(on, std::memory_order_relaxed); }
    bool playing() const { return playing_.load(std::memory_order_relaxed); }

    void setEndOfStream(bool eos) { endOfStream_.store(eos, std::memory_order_release); }

    /** Seek bookkeeping after the decoder repositioned (in source frames). */
    void setPositionFrames(int64_t frame) { consumed_.store(frame, std::memory_order_relaxed); }

    // ---- decoder thread ----

    int push(const float *stereo, int frames) noexcept { return ring_.push(stereo, frames); }
    int space() const { return ring_.space(); }
    /** Frames pushed but not yet played. */
    int buffered() const { return ring_.available(); }

    // ---- any thread ----

    double positionMs() const {
        const int rate = sourceRate_.load(std::memory_order_relaxed);
        return rate > 0 ? 1000.0 * (double) consumed_.load(std::memory_order_relaxed) / rate : 0.0;
    }

    /** Source frames played since the last setSource(). */
    int64_t consumedFrames() const { return consumed_.load(std::memory_order_relaxed); }

    double durationMs() const {
        const int rate = sourceRate_.load(std::memory_order_relaxed);
        return rate > 0 ? 1000.0 * (double) totalFrames_.load(std::memory_order_relaxed) / rate : 0.0;
    }

    /** Decoder finished and everything it produced has been played. */
    bool finished() const {
        return endOfStream_.load(std::memory_order_acquire) && ring_.available() == 0;
    }

    int underruns() const { return underruns_.load(std::memory_order_relaxed); }

    // ---- audio thread ----

    /** Renders `frames` stereo frames at the engine rate (silence when paused). */
    void render(float *stereo, int frames) noexcept {
        if (flush_.load(std::memory_order_acquire)) {
            ring_.drain();
            resampler_.reset();
            staged_ = stagedRead_ = 0;
            flush_.store(false, std::memory_order_release);
        }

        const int rate = sourceRate_.load(std::memory_order_relaxed);
        if (!playing_.load(std::memory_order_relaxed) || rate <= 0) {
            std::fill(stereo, stereo + frames * 2, 0.0f);
            return;
        }
        if (rate != appliedRate_) {
            resampler_.setRatio(rate, engineRate_);
            appliedRate_ = rate;
        }

        // Leftover frames from the previous block stay staged so none are ever dropped.
        const int maxStaged = (int) (staging_.size() / 2);
        if (stagedRead_ > 0) {
            const int left = staged_ - stagedRead_;
            std::copy(staging_.begin() + stagedRead_ * 2, staging_.begin() + staged_ * 2, staging_.begin());
            staged_ = left;
            stagedRead_ = 0;
        }
        const int need = std::min(maxStaged, (int) std::ceil(frames * resampler_.step()) + 2);
        if (staged_ < need) staged_ += ring_.pop(staging_.data() + staged_ * 2, need - staged_);

        bool starved = false;
        const int used = resampler_.pull(stereo, frames, [&](float *in, int) {
            if (stagedRead_ >= staged_) {
                starved = true;
                return 0;
            }
            in[0] = staging_[(size_t) stagedRead_ * 2];
            in[1] = staging_[(size_t) stagedRead_ * 2 + 1];
            ++stagedRead_;
            return 1;
        });
        consumed_.fetch_add(used, std::memory_order_relaxed);
        if (starved && !endOfStream_.load(std::memory_order_relaxed)) {
            underruns_.fetch_add(1, std::memory_order_relaxed);
        }
    }

    static constexpr int kRingFrames = 1 << 19;  // ~11 s at 48 kHz

private:
    int engineRate_ = 48000;
    int appliedRate_ = 0;
    SpscRing ring_;
    StereoResampler resampler_;
    std::vector<float> staging_;
    int staged_ = 0, stagedRead_ = 0;

    std::atomic<int> sourceRate_{0};
    std::atomic<int64_t> totalFrames_{0};
    std::atomic<int64_t> consumed_{0};
    std::atomic<bool> playing_{false};
    std::atomic<bool> endOfStream_{false};
    std::atomic<bool> flush_{false};
    std::atomic<int> underruns_{0};
};

}  // namespace av
