#include "EchoCanceller.h"

#if defined(AV_HAVE_WEBRTC_APM)

#include <modules/audio_processing/include/audio_processing.h>

namespace av {
namespace {

/**
 * WebRTC AEC3 through the audio processing module. Only the echo canceller (plus its
 * mandatory high-pass) is enabled: noise suppression and AGC would damage singing.
 * APM's internal mutexes are uncontended because every call comes from the audio thread.
 */
class Aec3EchoCanceller final : public EchoCanceller {
public:
    bool prepare(int sampleRate) override {
        if (sampleRate / 100 > kMaxFrame) return false;
        apm_ = webrtc::AudioProcessingBuilder().Create();
        if (!apm_) return false;

        webrtc::AudioProcessing::Config config;
        config.echo_canceller.enabled = true;
        config.echo_canceller.mobile_mode = false;  // AEC3, not AECM
        config.high_pass_filter.enabled = true;
        config.noise_suppression.enabled = false;
        config.gain_controller1.enabled = false;
        config.gain_controller2.enabled = false;
        config.transient_suppression.enabled = false;
        apm_->ApplyConfig(config);

        stream_ = webrtc::StreamConfig(sampleRate, 1);
        if (apm_->Initialize() != webrtc::AudioProcessing::kNoError) return false;

        // APM allocates its submodules lazily on the first frame. Run that frame here so
        // the audio thread never pays for it, then reset to a clean state (the reset keeps
        // the allocations).
        float silence[kMaxFrame] = {};
        processCapture(silence);
        analyzeRender(silence);
        if (apm_->Initialize() != webrtc::AudioProcessing::kNoError) return false;
        statsCountdown_ = 0;
        return true;
    }

    void analyzeRender(const float *frame) noexcept override {
        const float *src[1] = {frame};
        float *dst[1] = {renderScratch_};
        apm_->ProcessReverseStream(src, stream_, stream_, dst);
    }

    void processCapture(float *frame) noexcept override {
        float *ch[1] = {frame};
        apm_->ProcessStream(ch, stream_, stream_, ch);
    }

    void setStreamDelayMs(int ms) noexcept override { apm_->set_stream_delay_ms(ms); }

    float erleDb() noexcept override {
        // Statistics are cheap but not free; refresh about twice a second.
        if (--statsCountdown_ <= 0) {
            statsCountdown_ = 50;
            const auto stats = apm_->GetStatistics();
            erle_ = stats.echo_return_loss_enhancement ? (float) *stats.echo_return_loss_enhancement : -1.0f;
        }
        return erle_;
    }

    int backend() const override { return 1; }

private:
    static constexpr int kMaxFrame = 960;  // 10 ms at 96 kHz
    rtc::scoped_refptr<webrtc::AudioProcessing> apm_;
    webrtc::StreamConfig stream_;
    float renderScratch_[kMaxFrame] = {};
    int statsCountdown_ = 0;
    float erle_ = -1.0f;
};

}  // namespace

std::unique_ptr<EchoCanceller> createEchoCanceller() { return std::make_unique<Aec3EchoCanceller>(); }
int compiledEchoBackend() { return 1; }

}  // namespace av

#else

namespace av {
std::unique_ptr<EchoCanceller> createEchoCanceller() { return std::make_unique<PassthroughEchoCanceller>(); }
int compiledEchoBackend() { return 0; }
}  // namespace av

#endif
