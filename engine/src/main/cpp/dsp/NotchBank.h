#pragma once

#include <cmath>
#include "Biquad.h"

namespace av {

/**
 * Bank of up to kSlots dynamic notches.
 *
 * engage() places a notch at a howling frequency or deepens an existing one within
 * kMatchCents. Depth ramps toward its target (no clicks), is held while the howl keeps
 * returning and is released slowly afterwards, freeing the slot. Pinned notches (found
 * by the room calibration) never release and are recycled last.
 */
class NotchBank {
public:
    static constexpr int kSlots = 8;
    static constexpr float kMatchCents = 60.0f;
    static constexpr float kInitialDepthDb = 9.0f;
    static constexpr float kStepDepthDb = 6.0f;
    static constexpr float kMaxDepthDb = 30.0f;
    static constexpr float kBandwidthOct = 1.0f / 12.0f;  // one semitone
    static constexpr int kMaxPinned = 5;                  // leaves slots for live howls

    void prepare(float sampleRate) {
        sr_ = sampleRate;
        // Q for a given bandwidth in octaves (RBJ).
        const double bw = kBandwidthOct * std::log(2.0) / 2.0;
        q_ = (float) (1.0 / (2.0 * std::sinh(bw)));
        reset();
    }

    void reset() {
        for (auto &s : slots_) s = Slot{};
        clock_ = 0.0;
    }

    /** Time a notch is held at depth after its last trigger. */
    float holdSeconds = 10.0f;
    /** Release speed once the hold expires. */
    float releaseDbPerSecond = 1.5f;
    /** Attack speed of depth changes. */
    float attackDbPerSecond = 400.0f;

    /** Places or deepens a notch; `pin` keeps it for the session. Returns the slot used. */
    int engage(float freqHz, bool pin = false) noexcept {
        if (freqHz <= 20.0f || freqHz >= sr_ * 0.49f) return -1;
        pin = pin && pinnedCount() < kMaxPinned;
        for (int i = 0; i < kSlots; ++i) {
            Slot &s = slots_[i];
            if (s.active && std::fabs(1200.0f * std::log2(freqHz / s.freqHz)) < kMatchCents) {
                s.targetDb = std::fmin(std::fmax(s.targetDb, s.depthDb) + kStepDepthDb, kMaxDepthDb);
                s.freqHz = 0.5f * (s.freqHz + freqHz);
                s.lastTrigger = clock_;
                s.pinned = s.pinned || pin;
                s.dirty = true;
                return i;
            }
        }
        int pick = -1;
        for (int i = 0; i < kSlots && pick < 0; ++i) if (!slots_[i].active) pick = i;
        if (pick < 0) {
            // All busy: recycle the unpinned one that has gone longest without howling.
            for (int i = 0; i < kSlots; ++i) {
                if (slots_[i].pinned) continue;
                if (pick < 0 || slots_[i].lastTrigger < slots_[pick].lastTrigger) pick = i;
            }
            if (pick < 0) pick = 0;
        }
        Slot &s = slots_[pick];
        s = Slot{};
        s.active = true;
        s.pinned = pin;
        s.freqHz = freqHz;
        s.targetDb = kInitialDepthDb;
        s.lastTrigger = clock_;
        s.dirty = true;
        return pick;
    }

    /** Drops live notches but keeps the calibration ones (stream restart, same room). */
    void clearUnpinned() noexcept {
        for (auto &s : slots_) {
            if (!s.pinned) s = Slot{};
            else s.filter.reset();
        }
    }

    /** Lets pinned notches release like any other. */
    void unpinAll() noexcept {
        for (auto &s : slots_) {
            if (s.pinned) {
                s.pinned = false;
                s.lastTrigger = clock_;
            }
        }
    }

    int pinnedCount() const {
        int n = 0;
        for (const auto &s : slots_) n += s.active && s.pinned ? 1 : 0;
        return n;
    }

    /** Advances depth ramps and releases; call once per block before process(). */
    void update(int frames) noexcept {
        const float dt = (float) frames / sr_;
        clock_ += dt;
        for (auto &s : slots_) {
            if (!s.active) continue;
            if (!s.pinned && clock_ - s.lastTrigger > holdSeconds) {
                s.targetDb = std::fmax(0.0f, s.targetDb - releaseDbPerSecond * dt);
            }
            const float diff = s.targetDb - s.depthDb;
            if (std::fabs(diff) > 1e-3f) {
                const float step = (diff > 0.0f ? attackDbPerSecond : releaseDbPerSecond * 4.0f) * dt;
                s.depthDb += std::fabs(diff) <= step ? diff : (diff > 0.0f ? step : -step);
                s.dirty = true;
            }
            if (s.targetDb <= 0.0f && s.depthDb <= 0.05f) {
                s = Slot{};
                continue;
            }
            if (s.dirty) {
                s.filter.peaking(sr_, s.freqHz, q_, -s.depthDb);
                s.dirty = false;
            }
        }
    }

    inline float process(float x) noexcept {
        for (auto &s : slots_) if (s.active) x = s.filter.process(x);
        return x;
    }

    int activeCount() const {
        int n = 0;
        for (const auto &s : slots_) n += s.active ? 1 : 0;
        return n;
    }

    bool active(int i) const { return slots_[i].active; }
    bool pinned(int i) const { return slots_[i].pinned; }
    float frequency(int i) const { return slots_[i].freqHz; }
    float depthDb(int i) const { return slots_[i].depthDb; }
    float q() const { return q_; }
    const Biquad &filter(int i) const { return slots_[i].filter; }

private:
    struct Slot {
        bool active = false;
        bool pinned = false;
        bool dirty = false;
        float freqHz = 1000.0f;
        float depthDb = 0.0f;
        float targetDb = 0.0f;
        double lastTrigger = 0.0;
        Biquad filter;
    };

    float sr_ = 48000.0f;
    float q_ = 14.0f;
    double clock_ = 0.0;
    Slot slots_[kSlots];
};

}  // namespace av
