#pragma once

#include <atomic>
#include <cstring>  // must precede Oboe: FullDuplexStream.h uses memset
#include <memory>
#include <mutex>
#include <vector>
#include <oboe/Oboe.h>

#include "../core/CaptureSync.h"
#include "LiveProcessor.h"

namespace av {

/**
 * Oboe host for LiveProcessor: phone mic in, stereo out to the current media route
 * (usually a Bluetooth A2DP speaker).
 *
 * The output stream owns the callback; each callback drains the input stream without
 * blocking, matches it to the output clock (CaptureSync) and runs the processor. A route
 * change disconnects the streams and the engine reopens them on a worker thread.
 */
class LiveEngine : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
public:
    LiveEngine();
    ~LiveEngine() override;

    /** inputDeviceId pins the microphone (0 = platform default). */
    bool start(int inputDeviceId = 0);
    void stop();
    /** Closes and reopens the streams, e.g. after the output device changed. */
    bool restart();
    bool isRunning() const { return running_.load(std::memory_order_acquire); }

    LiveProcessor &processor() { return processor_; }
    /** True once the processor (and the music ring) has been allocated. */
    bool isPrepared() const { return preparedFlag_.load(std::memory_order_acquire); }

    int sampleRate() const { return sampleRate_; }
    float inputLatencyMs() const { return inLatencyMs_.load(std::memory_order_relaxed); }
    float outputLatencyMs() const { return outLatencyMs_.load(std::memory_order_relaxed); }
    /** Stream latencies + cushion + processing frame. */
    float estimatedLatencyMs() const { return totalLatencyMs_.load(std::memory_order_relaxed); }
    int xrunCount() const { return xruns_.load(std::memory_order_relaxed); }
    int restartCount() const { return restarts_.load(std::memory_order_relaxed); }
    int outputDeviceId() const { return outputDeviceId_.load(std::memory_order_relaxed); }
    int inputDeviceId() const { return inputDeviceId_.load(std::memory_order_relaxed); }
    bool exclusiveOutput() const { return exclusiveOutput_.load(std::memory_order_relaxed); }
    bool lowLatencyInput() const { return lowLatencyInput_.load(std::memory_order_relaxed); }

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream *stream, void *audioData,
                                          int32_t numFrames) override;
    void onErrorAfterClose(oboe::AudioStream *stream, oboe::Result error) override;

private:
    static constexpr int kMaxBlockFrames = 4096;
    static constexpr float kDirectCushionMs = 5.0f;   // phone, wired and USB outputs
    static constexpr float kSharedCushionMs = 12.0f;  // mixed outputs such as Bluetooth

    bool startLocked();
    void stopLocked();
    bool openOutput();
    bool openInput();
    bool openInputOn(int deviceId);
    void closeStreams();
    void updateLatency();
    void adaptBufferSize();
    /** Exclusive output: straight to the hardware. Bluetooth always goes through the mixer. */
    bool directOutput() const { return exclusiveOutput_.load(std::memory_order_relaxed); }

    std::mutex lifecycle_;
    std::shared_ptr<oboe::AudioStream> input_, output_;
    LiveProcessor processor_;
    bool prepared_ = false;
    int preparedRate_ = 0;

    CaptureSync capture_;
    std::vector<float> micBuf_, drainBuf_;

    int sampleRate_ = 48000;
    int framesPerBurst_ = 192;
    int pollFrames_ = 0, latencyFrames_ = 0;
    int lastXRun_ = 0;
    int requestedInputId_ = 0;

    std::atomic<bool> running_{false};
    std::atomic<bool> preparedFlag_{false};
    std::atomic<bool> primed_{false};
    std::atomic<bool> restarting_{false};
    std::atomic<bool> denormalsSet_{false};
    std::atomic<float> inLatencyMs_{0.0f}, outLatencyMs_{0.0f}, totalLatencyMs_{0.0f};
    std::atomic<int> xruns_{0}, restarts_{0}, outputDeviceId_{0}, inputDeviceId_{0};
    std::atomic<bool> exclusiveOutput_{false}, lowLatencyInput_{false};
};

}  // namespace av
