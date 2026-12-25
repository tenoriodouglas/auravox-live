#pragma once

#include <memory>

namespace av {

/**
 * Steady background noise reduction on 10 ms mono frames, for speech. It also treats long
 * held notes as noise (about -13 dB after a few seconds), so it must stay off for singing.
 */
class NoiseReducer {
public:
    virtual ~NoiseReducer() = default;
    /** Non-realtime. Returns false when the backend cannot run at this rate. */
    virtual bool prepare(int sampleRate) = 0;
    /** Realtime, in place. */
    virtual void process(float *frame) noexcept = 0;
};

/** WebRTC noise suppressor, or null when WebRTC APM is not compiled in. */
std::unique_ptr<NoiseReducer> createNoiseReducer();

}  // namespace av
