#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>
#include "Math.h"

namespace av {

/**
 * Time-domain PSOLA pitch shifter with independent formant control.
 *
 * The method rests on two separate clocks:
 *   - analysis marks advance by one pitch period through the input
 *   - synthesis marks advance by period/pitchRatio through the output
 *
 * Each synthesis mark copies the grain sitting at the most recent analysis
 * mark and overlap-adds it at the synthesis position. That time displacement
 * is what changes the pitch. Grains are never resampled, so the spectral
 * envelope survives intact and the voice keeps its character.
 *
 * formantRatio resamples the grain interior only, sliding the envelope without
 * touching perceived pitch. 1.0 natural, >1 brighter, <1 darker.
 *
 * Every clock here is fractional, window included. A detected pitch almost
 * never lands on a whole number of samples, and snapping either the period or
 * the grain position to an integer leaves the original fundamental partly
 * uncancelled: at an octave up it comes back only 5 to 10 dB under the shifted
 * note, as a ghost an octave below. Buffers are integer indexed, so a grain
 * still writes to whole slots, but both the window phase and the source
 * position are evaluated at the true fractional offset of each slot.
 *
 * Latency is maxPeriod + 2 samples, about 12 ms at an 80 Hz floor. The two
 * extra samples cover a grain that starts just before the placement point.
 */
class PsolaShifter {
public:
    void prepare(int sampleRate, float minHz = 80.0f) {
        maxPeriod_ = (int) (sampleRate / minHz) + 2;

        int size = 1;
        while (size < maxPeriod_ * 8) size <<= 1;
        mask_ = size - 1;

        input_.assign((size_t) size, 0.0f);
        accum_.assign((size_t) size, 0.0f);

        // Rising half of a Hann window, addressed 0 (edge) to 1 (centre)
        hann_.resize(kWindowTable + 1);
        for (int i = 0; i <= kWindowTable; ++i) {
            hann_[i] = 0.5f - 0.5f * std::cos(kPi * i / kWindowTable);
        }
        unvoicedSpacing_ = std::floor(0.004 * sampleRate);
        reset();
    }

    float pitchRatio = 1.0f;
    float formantRatio = 1.0f;

    /** Detected period in samples, fractional. Zero means unvoiced. */
    void setPeriod(float p) {
        if (p < 0.0f) p = 0.0f;
        if (p > (float) maxPeriod_) p = (float) maxPeriod_;
        period_ = p;
    }

    int latencySamples() const { return maxPeriod_ + 2; }

    inline float process(float x) noexcept {
        input_[(int) (t_ & mask_)] = x;

        const bool voiced = period_ > 1.0f;
        if (voiced) {
            // Analysis clock: steps one pitch period at a time through the input
            if ((double) t_ >= nextMark_) {
                markPos_ = nextMark_;
                nextMark_ += (double) period_;
            }
            // Resync after an unvoiced gap or a large period jump
            if ((double) t_ - markPos_ > (double) period_ * 2.0) {
                markPos_ = (double) t_;
                nextMark_ = (double) t_ + (double) period_;
            }
        }

        // Synthesis clock. Unvoiced audio also travels in grains (copied in place, so they
        // rebuild the input exactly): switching between the two is then an ordinary grain
        // overlap instead of a splice, which clicked on every consonant.
        if ((double) t_ >= nextSynth_) {
            double spacing = unvoicedSpacing_, source;
            if (voiced) {
                spacing = clampSpacing((double) period_ / (double) pitchRatio);
                // The grain reads `spacing` past its centre; step back whole periods until
                // all of it has already been recorded.
                source = markPos_;
                const double newest = (double) t_ - spacing * (double) std::fmax(formantRatio, 1.0f) - 1.0;
                if (source > newest) source -= std::ceil((source - newest) / period_) * (double) period_;
            } else {
                source = nextSynth_ - spacing - 1.0;
            }
            emitGrain(source, nextSynth_, prevSpacing_, spacing);
            prevSpacing_ = spacing;
            nextSynth_ += spacing;
        }

        // Output trails the placement point by one worst-case period, so every
        // grain is fully written before its slots are read
        const int outIdx = (int) ((t_ - maxPeriod_ - 2) & mask_);
        const float out = accum_[outIdx];
        accum_[outIdx] = 0.0f;

        ++t_;
        return out;
    }

    void reset() {
        std::fill(input_.begin(), input_.end(), 0.0f);
        std::fill(accum_.begin(), accum_.end(), 0.0f);
        t_ = (int64_t) maxPeriod_ * 4;  // start clear of the wrap-around
        nextMark_ = (double) t_;
        nextSynth_ = (double) t_;
        markPos_ = (double) t_;
        period_ = 0.0f;
        prevSpacing_ = unvoicedSpacing_;
    }

private:
    static constexpr int kWindowTable = 1024;

    double clampSpacing(double s) const { return std::fmin(std::fmax(s, 2.0), (double) maxPeriod_); }

    /**
     * Overlap-adds one grain centred on the synthesis position. Its rising half spans the
     * distance to the previous grain and its falling half the distance to the next one, so
     * neighbouring windows always sum to exactly 1, even while the period changes.
     */
    inline void emitGrain(double source, double centre, double left, double right) noexcept {
        const int64_t last = (int64_t) std::floor(centre + right);
        for (int64_t dst = (int64_t) std::ceil(centre - left); dst <= last; ++dst) {
            const double d = (double) dst - centre;
            const double edge = d < 0.0 ? 1.0 + d / left : 1.0 - d / right;
            const float w = hann_[(size_t) (std::fmax(edge, 0.0) * kWindowTable)];

            // Scaling the offset by formantRatio resamples the grain interior, which moves
            // formants, not pitch.
            const double src = source + d * (double) formantRatio;
            const int64_t i0 = (int64_t) std::floor(src);
            const float frac = (float) (src - (double) i0);
            const float a = input_[(int) (i0 & mask_)];
            const float b = input_[(int) ((i0 + 1) & mask_)];
            accum_[(int) (dst & mask_)] += (a + (b - a) * frac) * w;
        }
    }

    std::vector<float> input_, accum_, hann_;
    int mask_ = 0, maxPeriod_ = 0;
    float period_ = 0.0f;
    int64_t t_ = 0;
    double nextMark_ = 0.0, markPos_ = 0.0, nextSynth_ = 0.0;
    double unvoicedSpacing_ = 192.0, prevSpacing_ = 192.0;
};

}  // namespace av
