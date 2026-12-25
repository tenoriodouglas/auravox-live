#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>
#include "../dsp/Math.h"

namespace av {

/**
 * Bridges the microphone clock to the speaker clock.
 *
 * The two devices never run at exactly the same rate and Bluetooth callbacks are uneven, so
 * a plain FIFO slowly over- or underflows and every correction is an audible click. Here:
 *   - a windowed-sinc resampler nudges the read speed (at most 0.1%, inaudible) to hold the cushion
 *   - the cushion grows by what was missing whenever it proved too small
 *   - a real shortage fades out and back in, and a large backlog is skipped with a crossfade
 *
 * Single-threaded (audio callback). All memory is allocated in prepare().
 */
class CaptureSync {
public:
    void prepare(float sampleRate, int inputBurst, int capacityFrames, float minCushionMs = 4.0f) {
        sr_ = sampleRate;
        burst_ = std::max(inputBurst, 1);
        fadeLen_ = std::max((int) (0.005f * sr_), 8);
        maxCushion_ = std::max((int) (0.060f * sr_), burst_ * 2);
        jumpThreshold_ = (int) (0.030f * sr_);
        windowFrames_ = (int) (0.5f * sr_);
        deadband_ = (int) (0.001f * sr_);
        int size = 1;
        while (size < capacityFrames + maxCushion_ + fadeLen_ * 2) size <<= 1;
        buf_.assign((size_t) size, 0.0f);
        mask_ = size - 1;
        buildKernel();
        cushion_ = std::max(burst_ * 2, (int) (minCushionMs * 0.001f * sr_));
        reset();
    }

    /** Drops buffered audio; the learned cushion stays. */
    void reset() {
        std::fill(buf_.begin(), buf_.end(), 0.0f);
        write_ = read_ = kHalf;
        frac_ = 0.0;
        step_ = 1.0;
        drift_ = 0.0;
        primed_ = false;
        fadeIn_ = concealLeft_ = jumpLeft_ = jump_ = 0;
        startWindow();
    }

    /** Frames that can still be written without touching audio in use. */
    int space() const { return mask_ + 1 - available() - jump_ - fadeLen_ - kHalf * 2; }
    int available() const { return (int) (write_ - read_); }

    void write(const float *src, int n) noexcept {
        for (int i = 0; i < n; ++i) buf_[(size_t) ((write_ + i) & mask_)] = src[i];
        write_ += n;
    }

    /** Fills `frames` samples. Returns false when the microphone fell short in this block. */
    bool read(float *dst, int frames) noexcept {
        if (!primed_ && available() >= frames + cushion_ + kHalf + 2) {
            // Start on the freshest audio that still leaves the cushion.
            read_ = write_ - (frames + cushion_ + kHalf + 2);
            frac_ = 0.0;
            primed_ = true;
            fadeIn_ = 0;
            startWindow();
        }
        if (primed_) steer(frames);

        bool ok = true;
        for (int i = 0; i < frames; ++i) {
            float y = 0.0f;
            if (primed_ && available() <= kHalf + 1) {
                beginConcealment(frames - i);
                ok = false;
            }
            if (primed_) {
                y = interpolate(read_, frac_);
                if (jumpLeft_ > 0) {
                    const float t = smooth((float) jumpLeft_ / (float) fadeLen_);
                    y += (interpolate(read_ - jump_, frac_) - y) * t;
                    if (--jumpLeft_ == 0) jump_ = 0;
                }
                if (fadeIn_ < fadeLen_) y *= smooth((float) ++fadeIn_ / (float) fadeLen_);
                last_ = y;
                frac_ += step_;
                const int adv = (int) frac_;
                read_ += adv;
                frac_ -= adv;
            }
            if (concealLeft_ > 0) {
                // Mirror of the last audio: continues level and slope while fading out.
                const int k = fadeLen_ - concealLeft_ + 2;
                y += (2.0f * concealLast_ - interpolate(concealPos_ - k, concealFrac_) * concealGain_) *
                     smooth((float) concealLeft_ / (float) fadeLen_);
                --concealLeft_;
            }
            dst[i] = y;
        }
        return ok;
    }

    bool primed() const { return primed_; }
    int cushionFrames() const { return cushion_; }
    /** Total delay this stage adds, in frames. */
    int latencyFrames() const { return cushion_ + kHalf; }
    /** Current speed correction in parts per million. */
    float correctionPpm() const { return (float) ((step_ - 1.0) * 1e6); }

private:
    static constexpr int kTaps = 16, kHalf = kTaps / 2, kPhases = 256;
    static constexpr double kMaxCorrection = 0.001;
    static constexpr double kSteerSeconds = 6.0;  // time constant for removing an excess

    static inline float smooth(float t) noexcept { return t * t * (3.0f - 2.0f * t); }

    void buildKernel() {
        kernel_.assign((size_t) (kPhases + 1) * kTaps, 0.0f);
        for (int p = 0; p <= kPhases; ++p) {
            double row[kTaps], sum = 0.0;
            for (int k = 0; k < kTaps; ++k) {
                const double d = (double) (k - (kHalf - 1)) - (double) p / kPhases;
                const double w = std::fabs(d) >= kHalf ? 0.0
                        : 0.42 + 0.5 * std::cos(M_PI * d / kHalf) + 0.08 * std::cos(2.0 * M_PI * d / kHalf);
                row[k] = (std::fabs(d) < 1e-9 ? 1.0 : std::sin(M_PI * d) / (M_PI * d)) * w;
                sum += row[k];
            }
            for (int k = 0; k < kTaps; ++k) kernel_[(size_t) (p * kTaps + k)] = (float) (row[k] / sum);
        }
    }

    inline float interpolate(int64_t pos, double frac) const noexcept {
        const double ph = frac * kPhases;
        const int p = std::min((int) ph, kPhases - 1);
        const float mix = (float) (ph - p);
        const float *a = &kernel_[(size_t) (p * kTaps)], *b = a + kTaps;
        float acc = 0.0f;
        for (int k = 0; k < kTaps; ++k) {
            acc += buf_[(size_t) ((pos + k - (kHalf - 1)) & mask_)] * (a[k] + (b[k] - a[k]) * mix);
        }
        return acc;
    }

    void startWindow() {
        windowMin_ = 1 << 30;
        windowLeft_ = windowFrames_;
    }

    /** Holds the lowest fill of each window at the cushion by changing the read speed. */
    void steer(int frames) noexcept {
        windowMin_ = std::min(windowMin_, available() - frames - kHalf - 2);
        windowLeft_ -= frames;
        if (windowLeft_ > 0) return;
        const int excess = windowMin_ - cushion_;
        if (excess > jumpThreshold_ && jumpLeft_ == 0) {
            read_ += excess;
            jump_ = excess;
            jumpLeft_ = fadeLen_;
        } else {
            // Slow and averaged: following every uneven callback would make the pitch waver.
            const int e = std::abs(excess) <= deadband_ ? 0 : excess;
            const double wanted = std::clamp(e / (sr_ * kSteerSeconds) + drift_, -kMaxCorrection, kMaxCorrection);
            drift_ = std::clamp(drift_ + 0.02 * e / (sr_ * kSteerSeconds), -kMaxCorrection, kMaxCorrection);
            step_ += (1.0 + wanted - step_) * 0.3;
        }
        startWindow();
    }

    void beginConcealment(int missing) noexcept {
        primed_ = false;
        concealLast_ = last_;
        concealPos_ = read_;
        concealFrac_ = frac_;
        concealGain_ = smooth(std::min(1.0f, (float) fadeIn_ / (float) fadeLen_));
        concealLeft_ = fadeLen_;
        jumpLeft_ = jump_ = 0;
        cushion_ = std::min(cushion_ + std::max(burst_, missing), maxCushion_);
    }

    float sr_ = 48000.0f;
    int burst_ = 96, cushion_ = 192, maxCushion_ = 2880, jumpThreshold_ = 1440;
    int fadeLen_ = 240, deadband_ = 48, windowFrames_ = 24000, windowLeft_ = 0, windowMin_ = 0;
    std::vector<float> buf_, kernel_;
    int mask_ = 0;
    int64_t write_ = 0, read_ = 0, concealPos_ = 0;
    double frac_ = 0.0, concealFrac_ = 0.0, step_ = 1.0;
    double drift_ = 0.0;  // learned clock difference
    bool primed_ = false;
    int fadeIn_ = 0, concealLeft_ = 0, jumpLeft_ = 0, jump_ = 0;
    float last_ = 0.0f, concealLast_ = 0.0f, concealGain_ = 1.0f;
};

}  // namespace av
