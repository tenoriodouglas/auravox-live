#pragma once

#include <vector>
#include "MonoFifo.h"

namespace av {

/**
 * Turns arbitrary callback sizes into fixed frames (10 ms for WebRTC APM).
 * Mono input is queued, every complete frame is handed to `fn(in, out)` which writes
 * `outChannels` interleaved channels, and output is served from a FIFO primed with
 * one frame of silence: a constant latency of exactly one frame.
 */
class FrameAdapter {
public:
    void prepare(int frameSize, int maxBlock, int outChannels) {
        frame_ = frameSize;
        channels_ = outChannels;
        in_.prepare(frameSize * 2 + maxBlock * 2);
        out_.prepare((frameSize * 3 + maxBlock * 2) * outChannels);
        inFrame_.assign((size_t) frameSize, 0.0f);
        outFrame_.assign((size_t) (frameSize * outChannels), 0.0f);
        reset();
    }

    void reset() {
        in_.clear();
        out_.clear();
        out_.writeZeros(frame_ * channels_);
    }

    int frameSize() const { return frame_; }
    int latencyFrames() const { return frame_; }

    template <typename Fn>
    void process(const float *input, float *output, int frames, Fn &&fn) noexcept {
        in_.write(input, frames);
        while (in_.available() >= frame_) {
            in_.read(inFrame_.data(), frame_);
            fn(inFrame_.data(), outFrame_.data());
            out_.write(outFrame_.data(), frame_ * channels_);
        }
        if (!out_.read(output, frames * channels_)) {
            for (int i = 0; i < frames * channels_; ++i) output[i] = 0.0f;
        }
    }

private:
    int frame_ = 480, channels_ = 2;
    MonoFifo in_, out_;
    std::vector<float> inFrame_, outFrame_;
};

}  // namespace av
