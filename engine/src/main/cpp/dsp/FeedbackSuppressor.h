#pragma once

#include <atomic>
#include "FeedbackDetector.h"
#include "NotchBank.h"

namespace av {

/**
 * Adaptive feedback suppressor: notch bank in the signal path, detector watching its
 * output. A howl that survives its notch is detected again and the notch deepens.
 */
class FeedbackSuppressor {
public:
    void prepare(float sampleRate) {
        detector_.prepare(sampleRate);
        notches_.prepare(sampleRate);
    }

    void reset() {
        detector_.reset();
        notches_.reset();
        active_.store(0, std::memory_order_relaxed);
        pinned_.store(0, std::memory_order_relaxed);
    }

    /** Restart at the same rate: forget live howls, keep the room calibration. */
    void softReset() {
        detector_.reset();
        notches_.clearUnpinned();
        active_.store(notches_.activeCount(), std::memory_order_relaxed);
    }

    void setEnabled(bool on) {
        if (enabled_ && !on) reset();
        enabled_ = on;
    }

    bool enabled() const { return enabled_; }
    void setSensitivity(float s) { detector_.setSensitivity(s); }

    /** While on (room calibration), new notches are pinned for the session. */
    void setPinning(bool on) { pinning_ = on; }

    /** Releases the calibration notches. */
    void unpinAll() noexcept { notches_.unpinAll(); }

    /** In-place on a mono block. */
    void process(float *x, int frames) noexcept {
        if (!enabled_) return;
        notches_.update(frames);
        for (int i = 0; i < frames; ++i) x[i] = notches_.process(x[i]);

        const int found = detector_.push(x, frames);
        for (int d = 0; d < found; ++d) {
            const auto &det = detector_.detections()[d];
            notches_.engage(det.freqHz, pinning_);
            lastFreqHz_.store(det.freqHz, std::memory_order_relaxed);
            events_.fetch_add(1, std::memory_order_relaxed);
        }
        active_.store(notches_.activeCount(), std::memory_order_relaxed);
        pinned_.store(notches_.pinnedCount(), std::memory_order_relaxed);
    }

    /** Safe from any thread. */
    int activeNotches() const { return active_.load(std::memory_order_relaxed); }
    int pinnedNotches() const { return pinned_.load(std::memory_order_relaxed); }
    float lastFrequencyHz() const { return lastFreqHz_.load(std::memory_order_relaxed); }
    /** Monotonic trigger counter; the UI flashes an alert when it changes. */
    int eventCount() const { return events_.load(std::memory_order_relaxed); }

    const NotchBank &notches() const { return notches_; }
    NotchBank &notches() { return notches_; }
    FeedbackDetector &detector() { return detector_; }

private:
    FeedbackDetector detector_;
    NotchBank notches_;
    bool enabled_ = true;
    bool pinning_ = false;
    std::atomic<float> lastFreqHz_{0.0f};
    std::atomic<int> events_{0};
    std::atomic<int> active_{0};
    std::atomic<int> pinned_{0};
};

}  // namespace av
