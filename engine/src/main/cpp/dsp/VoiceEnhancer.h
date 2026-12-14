#pragma once

#include <algorithm>
#include <cmath>
#include <vector>
#include "Biquad.h"
#include "Math.h"

namespace av {

/**
 * "Full voice" enhancer driven by one amount (0..1):
 *   - warmth: low shelf at 180 Hz, chest resonance without boom
 *   - mud cut: gentle dip at 400 Hz so the warmth stays clear
 *   - presence: peak at 3.2 kHz for intelligibility over the music
 *   - exciter: saturated copy of the 2.5 kHz+ band adds upper harmonics (air)
 *   - thickness: saturated copy of the 120-600 Hz band adds low harmonics
 *   - de-esser: tames 5-10 kHz sibilance that presence and exciter would emphasise
 * Mono, allocation-free.
 */
class VoiceEnhancer {
public:
    void prepare(float sampleRate) {
        sr_ = sampleRate;
        exciterHp_.highPass(sampleRate, 2500.0f, 0.707f);
        thickHp_.highPass(sampleRate, 120.0f, 0.707f);
        thickLp_.lowPass(sampleRate, 600.0f, 0.707f);
        sibilanceHp_.highPass(sampleRate, 5000.0f, 0.707f);
        sibilanceHp2_.highPass(sampleRate, 5000.0f, 0.707f);
        envAttack_ = timeCoef(1.0f, sampleRate);
        envRelease_ = timeCoef(60.0f, sampleRate);
        setAmount(0.0f);
        reset();
    }

    void reset() {
        warmth_.reset();
        mud_.reset();
        presence_.reset();
        exciterHp_.reset();
        thickHp_.reset();
        thickLp_.reset();
        sibilanceHp_.reset();
        sibilanceHp2_.reset();
        sibEnv_ = 0.0f;
        deEssGain_ = 1.0f;
    }

    void setAmount(float a) {
        amount_ = clampf(a, 0.0f, 1.0f);
        warmth_.lowShelf(sr_, 180.0f, 5.0f * amount_);
        mud_.peaking(sr_, 400.0f, 1.2f, -2.5f * amount_);
        presence_.peaking(sr_, 3200.0f, 1.0f, 3.5f * amount_);
        exciterMix_ = 0.25f * amount_;
        thickMix_ = 0.18f * amount_;
        // Threshold drops as the treble boost grows.
        deEssThreshold_ = dbToLin(-24.0f - 6.0f * amount_);
    }

    float amount() const { return amount_; }

    inline float process(float x) noexcept {
        if (amount_ <= 0.001f) return x;

        float y = presence_.process(mud_.process(warmth_.process(x)));

        // Harmonic generators: band-limit, drive, mix back.
        const float hi = exciterHp_.process(x);
        y += exciterMix_ * saturate(hi * 4.0f) * 0.5f;
        const float lo = thickLp_.process(thickHp_.process(x));
        y += thickMix_ * saturate(lo * 3.0f) * 0.6f;

        // Split-band de-esser: only the sibilance band is attenuated.
        const float sib = sibilanceHp_.process(y);
        const float level = std::fabs(sibilanceHp2_.process(x));
        sibEnv_ += (level - sibEnv_) * (level > sibEnv_ ? envAttack_ : envRelease_);
        float target = 1.0f;
        if (sibEnv_ > deEssThreshold_) target = std::fmax(kMinDeEssGain, deEssThreshold_ / sibEnv_);
        deEssGain_ += (target - deEssGain_) * envAttack_;
        y -= sib * (1.0f - deEssGain_);

        return y;
    }

    /** Current sibilance attenuation in dB (<= 0). */
    float deEssDb() const { return linToDb(deEssGain_); }

private:
    static constexpr float kMinDeEssGain = 0.25f;  // at most -12 dB on sibilants

    /** Smooth odd-order saturation (fast tanh approximation, bounded to +-1). */
    static inline float saturate(float v) noexcept {
        v = clampf(v, -3.0f, 3.0f);
        return v * (27.0f + v * v) / (27.0f + 9.0f * v * v);
    }

    float sr_ = 48000.0f;
    float amount_ = 0.0f;
    Biquad warmth_, mud_, presence_;
    Biquad exciterHp_, thickHp_, thickLp_;
    Biquad sibilanceHp_, sibilanceHp2_;
    float exciterMix_ = 0.0f, thickMix_ = 0.0f;
    float deEssThreshold_ = 0.06f;
    float sibEnv_ = 0.0f, deEssGain_ = 1.0f;
    float envAttack_ = 0.5f, envRelease_ = 0.01f;
};

/**
 * Voice doubler: two short, slowly modulated delays panned left/right. The modulation
 * detunes them by a few cents, which reads as a second take and widens the voice.
 */
class Doubler {
public:
    void prepare(float sampleRate) {
        sr_ = sampleRate;
        size_ = 1;
        while (size_ < (int) (0.05f * sampleRate)) size_ <<= 1;
        buf_.assign((size_t) size_, 0.0f);
        lfoInc_[0] = 2.0f * kPi * 0.31f / sampleRate;
        lfoInc_[1] = 2.0f * kPi * 0.43f / sampleRate;
        baseDelay_[0] = 0.013f * sampleRate;
        baseDelay_[1] = 0.021f * sampleRate;
        depth_ = 0.0012f * sampleRate;
        hp_.highPass(sampleRate, 150.0f, 0.707f);
        mix_.prepare(0.0f, 30.0f, sampleRate);
        reset();
    }

    void reset() {
        std::fill(buf_.begin(), buf_.end(), 0.0f);
        write_ = 0;
        phase_[0] = 0.0f;
        phase_[1] = 1.7f;
        hp_.reset();
    }

    void setAmount(float a) { mix_.set(0.5f * clampf(a, 0.0f, 1.0f)); }

    /** Adds the doubled pair to the stereo bus. */
    inline void process(float voice, float &l, float &r) noexcept {
        buf_[(size_t) write_] = hp_.process(voice);
        const float m = mix_.next();
        if (m > 1e-4f) {
            l += read(0) * m;
            r += read(1) * m;
        }
        for (int v = 0; v < 2; ++v) {
            phase_[v] += lfoInc_[v];
            if (phase_[v] > 2.0f * kPi) phase_[v] -= 2.0f * kPi;
        }
        write_ = (write_ + 1) & (size_ - 1);
    }

private:
    inline float read(int v) const noexcept {
        const float d = baseDelay_[v] + depth_ * std::sin(phase_[v]);
        float pos = (float) write_ - d;
        if (pos < 0.0f) pos += (float) size_;
        const int i0 = (int) pos;
        const float frac = pos - (float) i0;
        const float a = buf_[(size_t) (i0 & (size_ - 1))];
        const float b = buf_[(size_t) ((i0 + 1) & (size_ - 1))];
        return a + (b - a) * frac;
    }

    float sr_ = 48000.0f;
    std::vector<float> buf_;
    int size_ = 1, write_ = 0;
    float phase_[2] = {0.0f, 0.0f}, lfoInc_[2] = {0.0f, 0.0f};
    float baseDelay_[2] = {0.0f, 0.0f}, depth_ = 0.0f;
    Biquad hp_;
    Smoothed mix_;
};

}  // namespace av
