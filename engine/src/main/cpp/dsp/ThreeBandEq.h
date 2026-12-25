#pragma once

#include "Biquad.h"

namespace av {

/** Voice EQ: bass shelf, mid peak and treble shelf. Rumble is already gone at the input. */
class ThreeBandEq {
public:
    static constexpr float kLowHz = 250.0f;
    static constexpr float kMidHz = 1500.0f;
    static constexpr float kHighHz = 6000.0f;

    void prepare(float sampleRate) {
        sr_ = sampleRate;
        setLowDb(0.0f);
        setMidDb(0.0f);
        setHighDb(0.0f);
        reset();
    }

    void setLowDb(float db) { low_.lowShelf(sr_, kLowHz, db); }
    void setMidDb(float db) { mid_.peaking(sr_, kMidHz, 0.8f, db); }
    void setHighDb(float db) { high_.highShelf(sr_, kHighHz, db); }

    inline float process(float x) noexcept {
        return high_.process(mid_.process(low_.process(x)));
    }

    void reset() {
        low_.reset();
        mid_.reset();
        high_.reset();
    }

private:
    float sr_ = 48000.0f;
    Biquad low_, mid_, high_;
};

}  // namespace av
