#pragma once

#include <algorithm>
#include <cmath>
#include <vector>
#include "../dsp/Biquad.h"

namespace av {

/**
 * Coarse echo-path delay estimator (render -> capture), robust to the large and
 * drifting latency of Bluetooth A2DP.
 *
 * Both signals are band-limited, decimated to kRate and pre-whitened by a first
 * difference, then cross-correlated over [0, maxDelayMs]. One estimation round
 * snapshots the history and spreads the correlation over several frames so no single
 * callback pays for it. An estimate is published only when it is confident and
 * confirmed by the previous round.
 */
class DelayEstimator {
public:
    static constexpr int kRate = 2000;

    void prepare(float sampleRate, float maxDelayMs = 600.0f, float windowMs = 1000.0f) {
        decim_ = std::max(1, (int) std::lround(sampleRate / kRate));
        maxLag_ = (int) (maxDelayMs * 0.001f * kRate);
        window_ = (int) (windowMs * 0.001f * kRate);
        renderHist_.assign((size_t) (window_ + maxLag_), 0.0f);
        captureHist_.assign((size_t) window_, 0.0f);
        renderSnap_.assign(renderHist_.size(), 0.0f);
        captureSnap_.assign(captureHist_.size(), 0.0f);
        corr_.assign((size_t) maxLag_ + 1, 0.0f);
        energy_.assign((size_t) maxLag_ + 1, 0.0f);
        renderBand_.prepare(sampleRate);
        captureBand_.prepare(sampleRate);
        reset();
    }

    void reset() {
        std::fill(renderHist_.begin(), renderHist_.end(), 0.0f);
        std::fill(captureHist_.begin(), captureHist_.end(), 0.0f);
        renderBand_.reset();
        captureBand_.reset();
        filled_ = 0;
        renderPos_ = capturePos_ = 0;
        nextLag_ = -1;
        candidateMs_ = -1.0f;
        delayMs_ = -1.0f;
        confidence_ = 0.0f;
    }

    /** Lags computed per call to process(); bounds the per-frame cost. */
    int lagsPerFrame = 60;

    /** Feeds one frame of render and capture (same length). */
    void process(const float *render, const float *capture, int frames) noexcept {
        for (int i = 0; i < frames; ++i) {
            float r, c;
            if (renderBand_.push(render[i], decim_, r)) {
                renderHist_[(size_t) renderPos_] = r;
                if (++renderPos_ == (int) renderHist_.size()) renderPos_ = 0;
            }
            if (captureBand_.push(capture[i], decim_, c)) {
                captureHist_[(size_t) capturePos_] = c;
                if (++capturePos_ == (int) captureHist_.size()) capturePos_ = 0;
                ++filled_;
            }
        }
        step();
    }

    /** Latest confirmed delay in ms, or < 0 when unknown. */
    float delayMs() const { return delayMs_; }
    float confidence() const { return confidence_; }

private:
    /** Band-pass + boxcar decimator + first difference. */
    struct Band {
        Biquad hp, lp;
        float acc = 0.0f, prev = 0.0f;
        int count = 0;
        void prepare(float sr) {
            hp.highPass(sr, 200.0f, 0.707f);
            lp.lowPass(sr, 900.0f, 0.707f);
        }
        void reset() { hp.reset(); lp.reset(); acc = prev = 0.0f; count = 0; }
        bool push(float x, int decim, float &out) noexcept {
            acc += lp.process(hp.process(x));
            if (++count < decim) return false;
            const float v = acc / (float) decim;
            out = v - prev;
            prev = v;
            acc = 0.0f;
            count = 0;
            return true;
        }
    };

    /** Copies a ring into `dst` oldest-first. */
    static void linearize(const std::vector<float> &ring, int pos, std::vector<float> &dst) noexcept {
        const size_t n = ring.size();
        for (size_t i = 0; i < n; ++i) dst[i] = ring[(pos + i) % n];
    }

    void step() noexcept {
        if (nextLag_ < 0) {
            if (filled_ < window_ + maxLag_) return;
            filled_ = window_ + maxLag_ - window_ / 2;  // next round after half a window
            linearize(renderHist_, renderPos_, renderSnap_);
            linearize(captureHist_, capturePos_, captureSnap_);
            captureEnergy_ = 0.0;
            for (float v : captureSnap_) captureEnergy_ += (double) v * v;
            nextLag_ = 0;
        }
        const int end = std::min(maxLag_ + 1, nextLag_ + lagsPerFrame);
        const int base = maxLag_;  // capture[t] aligns with renderSnap_[base + t]
        for (int lag = nextLag_; lag < end; ++lag) {
            double acc = 0.0, en = 0.0;
            const float *ren = renderSnap_.data() + base - lag;
            for (int t = 0; t < window_; ++t) {
                acc += (double) captureSnap_[(size_t) t] * ren[t];
                en += (double) ren[t] * ren[t];
            }
            corr_[(size_t) lag] = (float) acc;
            energy_[(size_t) lag] = (float) en;
        }
        nextLag_ = end;
        if (nextLag_ > maxLag_) {
            nextLag_ = -1;
            conclude();
        }
    }

    void conclude() noexcept {
        int best = -1;
        float bestScore = 0.0f;
        for (int lag = 0; lag <= maxLag_; ++lag) {
            const double denom = std::sqrt((double) energy_[(size_t) lag] * captureEnergy_);
            const float score = denom > 1e-12 ? (float) (corr_[(size_t) lag] / denom) : 0.0f;
            corr_[(size_t) lag] = score;
            if (score > bestScore) {
                bestScore = score;
                best = lag;
            }
        }
        if (best < 0) return;

        float second = 0.0f;
        const int guard = kRate / 100;  // ±10 ms around the main peak
        for (int lag = 0; lag <= maxLag_; ++lag) {
            if (std::abs(lag - best) > guard) second = std::max(second, corr_[(size_t) lag]);
        }
        confidence_ = bestScore;
        if (bestScore < kMinScore || bestScore < second * kMinPeakRatio) {
            candidateMs_ = -1.0f;
            return;
        }
        const float ms = (float) best * 1000.0f / (float) kRate;
        if (candidateMs_ >= 0.0f && std::fabs(ms - candidateMs_) <= kAgreeMs) delayMs_ = ms;
        candidateMs_ = ms;
    }

    static constexpr float kMinScore = 0.2f;
    static constexpr float kMinPeakRatio = 1.25f;
    static constexpr float kAgreeMs = 8.0f;

    int decim_ = 24, maxLag_ = 1200, window_ = 2000;
    std::vector<float> renderHist_, captureHist_, renderSnap_, captureSnap_, corr_, energy_;
    Band renderBand_, captureBand_;
    double captureEnergy_ = 0.0;
    int filled_ = 0, nextLag_ = -1, renderPos_ = 0, capturePos_ = 0;
    float candidateMs_ = -1.0f, delayMs_ = -1.0f, confidence_ = 0.0f;
};

}  // namespace av
