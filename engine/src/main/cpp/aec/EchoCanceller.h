#pragma once

#include <memory>

namespace av {

/**
 * Acoustic echo canceller working on 10 ms mono frames.
 * analyzeRender() receives what was sent to the speaker; processCapture() removes its
 * echo from the microphone frame in place. Both are called from the audio thread only.
 */
class EchoCanceller {
public:
    virtual ~EchoCanceller() = default;

    /** Non-realtime. Returns false when the backend cannot run at this rate. */
    virtual bool prepare(int sampleRate) = 0;
    virtual void analyzeRender(const float *frame) noexcept = 0;
    virtual void processCapture(float *frame) noexcept = 0;
    /** Residual delay (ms) between analyzeRender and the echo in processCapture. */
    virtual void setStreamDelayMs(int ms) noexcept = 0;
    /** Echo return loss enhancement in dB, or a negative value when unknown. */
    virtual float erleDb() noexcept { return -1.0f; }
    /** 0 = none, 1 = WebRTC AEC3. */
    virtual int backend() const = 0;
};

/** Backend used when WebRTC APM is not compiled in: leaves the signal untouched. */
class PassthroughEchoCanceller final : public EchoCanceller {
public:
    bool prepare(int) override { return true; }
    void analyzeRender(const float *) noexcept override {}
    void processCapture(float *) noexcept override {}
    void setStreamDelayMs(int) noexcept override {}
    int backend() const override { return 0; }
};

/** Best backend available in this build. */
std::unique_ptr<EchoCanceller> createEchoCanceller();

/** Backend id createEchoCanceller() returns, without instantiating it. */
int compiledEchoBackend();

}  // namespace av
