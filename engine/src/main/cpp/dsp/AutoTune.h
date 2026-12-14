#pragma once

#include <cmath>
#include "Math.h"
#include "PitchDetector.h"
#include "PsolaShifter.h"
#include "Scale.h"

namespace av {

/**
 * Scale-snapped pitch correction for the live voice (YIN + PSOLA, ported from Auravox).
 *
 * - A committed note with hysteresis, so a voice between two notes does not warble.
 * - A fast onset window that fixes the approach to each note.
 * - Correction aims at the running average of the sung pitch, so the singer's vibrato
 *   survives on top of the corrected note.
 *
 * The shifter always runs (it is a plain delay when the ratio is 1) so enabling the
 * effect never jumps the signal in time; dry and wet are crossfaded on top of that.
 * All memory is allocated in prepare().
 */
class AutoTune {
public:
    void prepare(float sampleRate) {
        sr_ = sampleRate;
        detector_.prepare((int) sampleRate);
        shifter_.prepare((int) sampleRate);
        dryDelay_.assign((size_t) shifter_.latencySamples() + 1, 0.0f);
        const float frameRate = sampleRate / (float) detector_.hopSamples();
        avgCoef_ = 1.0f - std::exp(-2.0f * kPi * 1.2f / frameRate);    // passes 4-7 Hz vibrato
        wobbleCoef_ = 1.0f - std::exp(-2.0f * kPi * 8.0f / frameRate);  // removes detector scatter
        onsetCoef_ = timeCoef(8.0f, sampleRate);
        onsetLen_ = (int) (0.024f * sampleRate);
        mix_.prepare(0.0f, 30.0f, sampleRate);
        setSpeedMs(40.0f);
        reset();
    }

    void reset() {
        detector_.reset();
        shifter_.reset();
        std::fill(dryDelay_.begin(), dryDelay_.end(), 0.0f);
        dryPos_ = 0;
        committed_ = -1.0f;
        avgMidi_ = -1.0f;
        wobbleSmooth_ = 0.0f;
        onsetLeft_ = 0;
        ratio_ = target_ = 1.0f;
        note_ = -1;
        cents_ = 0.0f;
    }

    /** 0 = off, 1 = hard snap. */
    void setAmount(float a) {
        amount_ = clampf(a, 0.0f, 1.0f);
        mix_.set(amount_ > 0.001f ? 1.0f : 0.0f);
    }

    void setKey(int root) { key_ = ((root % 12) + 12) % 12; }

    void setScale(int s) { scale_ = (ScaleType) (s >= 0 && s < (int) ScaleType::Count ? s : 0); }

    /** Retune time: 5 ms is the robotic effect, 80+ ms is transparent correction. */
    void setSpeedMs(float ms) { smoothCoef_ = timeCoef(ms < 1.0f ? 1.0f : ms, sr_); }

    /** Added latency in samples (the PSOLA look-behind). */
    int latencySamples() const { return shifter_.latencySamples(); }

    inline float process(float x) noexcept {
        if (detector_.push(x)) updateTarget();

        float coef = smoothCoef_;
        if (onsetLeft_ > 0) {
            --onsetLeft_;
            if (onsetCoef_ > coef) coef = onsetCoef_;
        }
        ratio_ += (target_ - ratio_) * coef;
        shifter_.pitchRatio = ratio_;
        const float wet = shifter_.process(x);

        // Dry path delayed by the same amount so the crossfade never combs.
        const int len = (int) dryDelay_.size();
        const float dry = dryDelay_[(size_t) ((dryPos_ + 1) % len)];
        dryDelay_[(size_t) dryPos_] = x;
        dryPos_ = (dryPos_ + 1) % len;

        const float m = mix_.next();
        return dry + (wet - dry) * m;
    }

    /** Detected pitch in Hz, 0 when unvoiced. */
    float pitchHz() const { return detector_.voiced() ? detector_.frequency() : 0.0f; }
    /** Pitch class (0 = C) of the nearest note, -1 when unvoiced. */
    int note() const { return note_; }
    /** Cents between the sung pitch and its nearest chromatic note. */
    float cents() const { return cents_; }
    /** Semitones the voice is currently moved by. */
    float correctionSemis() const { return 12.0f * std::log2(ratio_); }

private:
    bool commit(float midi) {
        const float cand = snapToScale(midi, key_, scale_);
        if (committed_ < 0.0f) {
            committed_ = cand;
            return true;
        }
        if (std::fabs(cand - committed_) < 0.01f) return false;
        if (std::fabs(midi - committed_) - std::fabs(midi - cand) < kHysteresis) return false;
        committed_ = cand;
        return true;
    }

    void updateTarget() {
        if (!detector_.voiced()) {
            shifter_.setPeriod(0.0f);
            committed_ = -1.0f;
            avgMidi_ = -1.0f;
            wobbleSmooth_ = 0.0f;
            target_ = 1.0f;
            note_ = -1;
            return;
        }
        const float f0 = detector_.frequency();
        shifter_.setPeriod(sr_ / f0);

        const float midi = hzToMidi(f0);
        note_ = (((int) std::lround(midi)) % 12 + 12) % 12;
        cents_ = (midi - std::round(midi)) * 100.0f;

        if (commit(midi)) {
            onsetLeft_ = onsetLen_;
            avgMidi_ = midi;
            wobbleSmooth_ = 0.0f;
        }
        if (avgMidi_ < 0.0f) avgMidi_ = midi;
        avgMidi_ += (midi - avgMidi_) * avgCoef_;

        float wobble = clampf(midi - avgMidi_, -kMaxWobble, kMaxWobble);
        wobbleSmooth_ += (wobble - wobbleSmooth_) * wobbleCoef_;
        wobble = std::fabs(wobbleSmooth_) > kWobbleFloor ? wobbleSmooth_ : 0.0f;

        const float centre = avgMidi_ + (committed_ - avgMidi_) * amount_;
        target_ = std::exp2((centre + wobble - midi) / 12.0f);
    }

    static constexpr float kHysteresis = 0.30f;   // semitones of advantage to switch note
    static constexpr float kMaxWobble = 1.0f;     // vibrato range kept on top of the note
    static constexpr float kWobbleFloor = 0.04f;  // below this it is measurement noise

    float sr_ = 48000.0f;
    PitchDetector detector_;
    PsolaShifter shifter_;
    std::vector<float> dryDelay_;
    int dryPos_ = 0;
    Smoothed mix_;

    float amount_ = 0.0f;
    int key_ = 0;
    ScaleType scale_ = ScaleType::Chromatic;
    float smoothCoef_ = 0.01f, onsetCoef_ = 0.2f;
    int onsetLen_ = 0, onsetLeft_ = 0;
    float ratio_ = 1.0f, target_ = 1.0f;
    float committed_ = -1.0f, avgMidi_ = -1.0f, avgCoef_ = 0.15f;
    float wobbleSmooth_ = 0.0f, wobbleCoef_ = 0.65f;
    int note_ = -1;
    float cents_ = 0.0f;
};

}  // namespace av
