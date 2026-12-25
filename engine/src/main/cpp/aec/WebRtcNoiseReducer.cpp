#include "NoiseReducer.h"

#if defined(AV_HAVE_WEBRTC_APM)

#include <modules/audio_processing/include/audio_processing.h>

namespace av {
namespace {

/** Separate APM instance, so toggling it never reconfigures (and reallocates) the canceller. */
class WebRtcNoiseReducer final : public NoiseReducer {
public:
    bool prepare(int sampleRate) override {
        if (sampleRate / 100 > kMaxFrame) return false;
        apm_ = webrtc::AudioProcessingBuilder().Create();
        if (!apm_) return false;
        webrtc::AudioProcessing::Config config;
        config.echo_canceller.enabled = false;
        config.high_pass_filter.enabled = false;
        config.gain_controller1.enabled = false;
        config.gain_controller2.enabled = false;
        config.noise_suppression.enabled = true;
        config.noise_suppression.level = webrtc::AudioProcessing::Config::NoiseSuppression::kModerate;
        apm_->ApplyConfig(config);
        stream_ = webrtc::StreamConfig(sampleRate, 1);
        if (apm_->Initialize() != webrtc::AudioProcessing::kNoError) return false;
        float silence[kMaxFrame] = {};
        process(silence);  // lazy allocations happen here, not on the audio thread
        return apm_->Initialize() == webrtc::AudioProcessing::kNoError;
    }

    void process(float *frame) noexcept override {
        float *ch[1] = {frame};
        apm_->ProcessStream(ch, stream_, stream_, ch);
    }

private:
    static constexpr int kMaxFrame = 960;  // 10 ms at 96 kHz
    rtc::scoped_refptr<webrtc::AudioProcessing> apm_;
    webrtc::StreamConfig stream_;
};

}  // namespace

std::unique_ptr<NoiseReducer> createNoiseReducer() { return std::make_unique<WebRtcNoiseReducer>(); }

}  // namespace av

#else

namespace av {
std::unique_ptr<NoiseReducer> createNoiseReducer() { return nullptr; }
}  // namespace av

#endif
