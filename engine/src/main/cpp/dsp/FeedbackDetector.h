#pragma once

#include <algorithm>
#include <cmath>
#include <vector>
#include "Fft.h"
#include "Math.h"

namespace av {

/**
 * Howl detector: STFT peak analysis with persistence and growth tracking.
 *
 * A spectral peak becomes a candidate when it is tonal: high above the band average
 * (PAPR), isolated from its neighbours (PNPR) and without the harmonic/sub-harmonic
 * partners that sung notes carry (PHPR). A candidate is confirmed as feedback when it
 * persists at the same frequency for `persistHops` frames and either grows by
 * `growthDb` or stays stationary for twice as long. All buffers are sized in prepare().
 */
class FeedbackDetector {
public:
    static constexpr int kMaxCandidates = 16;
    static constexpr int kMaxDetections = 4;

    struct Detection {
        float freqHz;
        float levelDb;
    };

    void prepare(float sampleRate) {
        sr_ = sampleRate;
        n_ = sampleRate >= 32000.0f ? 4096 : 2048;
        hop_ = n_ / 4;
        fft_.prepare(n_);
        ring_.assign((size_t) n_, 0.0f);
        re_.assign((size_t) n_, 0.0f);
        im_.assign((size_t) n_, 0.0f);
        magDb_.assign((size_t) n_ / 2 + 1, -140.0f);
        window_.resize((size_t) n_);
        for (int i = 0; i < n_; ++i)
            window_[(size_t) i] = (float) (0.5 - 0.5 * std::cos(2.0 * M_PI * i / (n_ - 1)));
        minBin_ = std::max(2, (int) (kMinHz * n_ / sr_));
        maxBin_ = std::min(n_ / 2 - 9, (int) (kMaxHz * n_ / sr_));
        setSensitivity(0.5f);
        reset();
    }

    /** 0 = conservative, 1 = aggressive. Maps to persistence and tonality thresholds. */
    void setSensitivity(float s) {
        s = clampf(s, 0.0f, 1.0f);
        paprDb_ = 30.0f - 10.0f * s;
        pnprDb_ = 24.0f - 8.0f * s;
        phprDb_ = 22.0f - 8.0f * s;
        growthDb_ = 4.0f - 2.0f * s;
        persistHops_ = (int) std::lround(8.0f - 4.0f * s);
    }

    void reset() {
        std::fill(ring_.begin(), ring_.end(), 0.0f);
        write_ = 0;
        sinceHop_ = 0;
        candidateCount_ = 0;
        detectionCount_ = 0;
    }

    int hopSize() const { return hop_; }
    int fftSize() const { return n_; }
    float hopSeconds() const { return (float) hop_ / sr_; }

    /**
     * Feeds samples; runs one analysis every hop. Returns the number of detections
     * written to detections() during this call (capped at kMaxDetections).
     */
    int push(const float *x, int frames) noexcept {
        detectionCount_ = 0;
        for (int i = 0; i < frames; ++i) {
            ring_[(size_t) write_] = x[i];
            write_ = (write_ + 1) & (n_ - 1);
            if (++sinceHop_ >= hop_) {
                sinceHop_ = 0;
                analyze();
            }
        }
        return detectionCount_;
    }

    const Detection *detections() const { return detections_; }

private:
    static constexpr float kMinHz = 150.0f;
    static constexpr float kMaxHz = 12000.0f;
    static constexpr float kFloorDb = -75.0f;       // ignore peaks below this power
    static constexpr float kSaturationDb = -12.0f;  // above this a howl may be clipping
    static constexpr float kLoudPhprDb = 14.0f;

    struct Candidate {
        float bin;
        float firstDb;
        float lastDb;
        int hits;
        int misses;
        bool reported;
    };

    float mag(int k) const { return magDb_[(size_t) std::clamp(k, 0, n_ / 2)]; }

    /** Strongest bin within ±1 of k, so harmonic checks tolerate rounding. */
    float magNear(float bin) const {
        const int k = (int) std::lround(bin);
        return std::max(mag(k - 1), std::max(mag(k), mag(k + 1)));
    }

    void analyze() noexcept {
        for (int i = 0; i < n_; ++i) {
            re_[(size_t) i] = ring_[(size_t) ((write_ + i) & (n_ - 1))] * window_[(size_t) i];
            im_[(size_t) i] = 0.0f;
        }
        fft_.transform(re_.data(), im_.data());

        const float norm = 4.0f / ((float) n_ * (float) n_);  // Hann coherent gain 0.5, two-sided
        double bandPower = 0.0;
        for (int k = 0; k <= n_ / 2; ++k) {
            const float p = (re_[(size_t) k] * re_[(size_t) k] + im_[(size_t) k] * im_[(size_t) k]) * norm;
            magDb_[(size_t) k] = powToDb(p);
            if (k >= minBin_ && k <= maxBin_) bandPower += p;
        }
        const float meanDb = powToDb((float) (bandPower / (maxBin_ - minBin_ + 1)));

        for (int c = 0; c < candidateCount_; ++c) candidates_[c].misses++;

        for (int k = minBin_; k <= maxBin_; ++k) {
            const float m = magDb_[(size_t) k];
            if (m < kFloorDb) continue;
            if (!(m > magDb_[(size_t) k - 1] && m >= magDb_[(size_t) k + 1])) continue;
            if (m < magDb_[(size_t) k - 2] || m < magDb_[(size_t) k + 2]) continue;
            if (m - meanDb < paprDb_) continue;

            float neighbours = -140.0f;
            for (int d = 4; d <= 8; ++d) neighbours = std::max(neighbours, std::max(mag(k - d), mag(k + d)));
            if (m - neighbours < pnprDb_) continue;

            // Parabolic interpolation on the log spectrum gives sub-bin frequency.
            const float a = magDb_[(size_t) k - 1], b = m, g = magDb_[(size_t) k + 1];
            const float denom = a - 2.0f * b + g;
            const float bin = (float) k + (std::fabs(denom) > 1e-9f ? 0.5f * (a - g) / denom : 0.0f);

            // Sung notes bring partners an octave up or below; howls do not. A loud howl
            // clips the speaker and grows a third harmonic, but hardly a second one, so
            // only that partner counts there: strong notes must not be mistaken for howls.
            float partner = magNear(bin * 2.0f);
            if (bin >= 4.0f) partner = std::max(partner, magNear(bin * 0.5f));
            if (bin >= 6.0f) partner = std::max(partner, magNear(bin / 3.0f));
            const bool loud = m >= kSaturationDb;
            if (!loud) partner = std::max(partner, magNear(bin * 3.0f));
            if (m - partner < (loud ? kLoudPhprDb : phprDb_)) continue;

            track(bin, m);
        }

        // Compact: drop candidates that vanished.
        int kept = 0;
        for (int c = 0; c < candidateCount_; ++c) {
            if (candidates_[c].misses <= 1) candidates_[kept++] = candidates_[c];
        }
        candidateCount_ = kept;
    }

    void track(float bin, float levelDb) noexcept {
        for (int c = 0; c < candidateCount_; ++c) {
            Candidate &cand = candidates_[c];
            if (std::fabs(cand.bin - bin) > 1.5f) continue;
            if (cand.misses == 0) return;  // already matched this hop
            cand.bin = bin;
            cand.misses = 0;
            cand.hits++;
            cand.lastDb = levelDb;
            evaluate(cand);
            return;
        }
        if (candidateCount_ < kMaxCandidates) {
            candidates_[candidateCount_++] = {bin, levelDb, levelDb, 1, 0, false};
        }
    }

    void evaluate(Candidate &cand) noexcept {
        if (cand.hits < persistHops_) return;
        const bool growing = cand.lastDb - cand.firstDb >= growthDb_;
        const bool stationary = cand.hits >= persistHops_ * 2;
        if (!growing && !stationary) return;

        if (detectionCount_ < kMaxDetections) {
            detections_[detectionCount_++] = {cand.bin * sr_ / (float) n_, cand.lastDb};
        }
        // Re-arm with a shorter window so a howl that survives the notch deepens it quickly.
        cand.hits = persistHops_ / 2;
        cand.firstDb = cand.lastDb;
        cand.reported = true;
    }

    float sr_ = 48000.0f;
    int n_ = 4096, hop_ = 1024;
    Fft fft_;
    std::vector<float> ring_, re_, im_, magDb_, window_;
    int write_ = 0, sinceHop_ = 0, minBin_ = 2, maxBin_ = 100;

    float paprDb_ = 25.0f, pnprDb_ = 20.0f, phprDb_ = 18.0f, growthDb_ = 3.0f;
    int persistHops_ = 6;

    Candidate candidates_[kMaxCandidates]{};
    int candidateCount_ = 0;
    Detection detections_[kMaxDetections]{};
    int detectionCount_ = 0;
};

}  // namespace av
