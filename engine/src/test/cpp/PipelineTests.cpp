#include "TestHarness.h"
#include "aec/DelayEstimator.h"
#include "aec/DelayLine.h"
#include "aec/EchoCanceller.h"
#include "core/FrameAdapter.h"
#include "dsp/Biquad.h"
#include "engine/LiveProcessor.h"
#include "engine/MusicSource.h"

using namespace av;
using test::fmt;

static constexpr float kSr = 48000.0f;
static constexpr int kFrame = 480;

/** Music-like reference: noise shaped by a slowly sweeping resonance plus a bass line. */
static std::vector<float> musicLike(int frames, unsigned seed) {
    auto x = test::noise(frames, 0.15f, seed);
    Biquad shape;
    for (int i = 0; i < frames; ++i) {
        if (i % 480 == 0) shape.peaking(kSr, 400.0f + 300.0f * std::sin(i / kSr), 2.0f, 12.0f);
        x[(size_t) i] = shape.process(x[(size_t) i]) * 0.3f +
                        0.1f * std::sin(2.0f * (float) M_PI * 55.0f * (1 + (i / 24000) % 3) * i / kSr);
    }
    return x;
}

/** Echo path: delay, room colouring, attenuation. */
struct EchoPath {
    std::vector<float> line;
    size_t pos = 0;
    Biquad room;
    float gain = 0.4f;
    void prepare(int delay) {
        line.assign((size_t) delay, 0.0f);
        room.lowPass(kSr, 5000.0f, 0.7f);
    }
    float process(float x) {
        const float out = line[pos];
        line[pos] = x;
        pos = (pos + 1) % line.size();
        return room.process(out) * gain;
    }
};

TEST_CASE(delay_estimator_finds_bluetooth_delay_and_tracks_changes) {
    DelayEstimator est;
    est.prepare(kSr, 600.0f);
    auto render = musicLike((int) kSr * 12, 21);
    auto voice = test::sungVowel(196.0f, kSr, (int) kSr * 12, 0.05f);
    EchoPath path;
    path.prepare((int) (0.230f * kSr));
    std::vector<float> capture((size_t) kFrame);

    float at6 = -1.0f;
    for (int f = 0; f < (int) kSr * 12 / kFrame; ++f) {
        if (f == 600) path.prepare((int) (0.170f * kSr));  // link renegotiated at 6 s
        for (int i = 0; i < kFrame; ++i) {
            const size_t n = (size_t) (f * kFrame + i);
            capture[(size_t) i] = path.process(render[n]) + voice[n];
        }
        est.process(render.data() + (size_t) f * kFrame, capture.data(), kFrame);
        if (f == 599) at6 = est.delayMs();
    }
    EXPECT(std::fabs(at6 - 230.0f) < 3.0f, fmt("first estimate %.1f ms", at6));
    EXPECT(std::fabs(est.delayMs() - 170.0f) < 3.0f, fmt("after change %.1f ms", est.delayMs()));
}

TEST_CASE(delay_estimator_stays_unknown_without_echo) {
    DelayEstimator est;
    est.prepare(kSr, 600.0f);
    auto render = musicLike((int) kSr * 6, 4);
    auto capture = test::noise((int) kSr * 6, 0.05f, 8);
    for (int f = 0; f < (int) kSr * 6 / kFrame; ++f)
        est.process(render.data() + (size_t) f * kFrame, capture.data() + (size_t) f * kFrame, kFrame);
    EXPECT(est.delayMs() < 0.0f, fmt("reported %.1f ms", est.delayMs()));
}

TEST_CASE(frame_adapter_has_constant_one_frame_latency) {
    FrameAdapter fa;
    fa.prepare(kFrame, 1024, 2);
    auto in = test::noise(20000, 0.3f, 2);
    std::vector<float> out(20000 * 2);
    const int sizes[] = {192, 960, 37, 480, 1024, 1};
    int pos = 0, k = 0;
    while (pos < 20000) {
        const int n = std::min(sizes[k++ % 6], 20000 - pos);
        fa.process(in.data() + pos, out.data() + pos * 2, n, [](const float *src, float *dst) {
            for (int i = 0; i < kFrame; ++i) dst[i * 2] = dst[i * 2 + 1] = src[i];
        });
        pos += n;
    }
    bool aligned = true;
    for (int i = kFrame; i < 20000; ++i) aligned &= out[(size_t) i * 2] == in[(size_t) (i - kFrame)];
    EXPECT(aligned, "output equals input delayed by one frame");
}

TEST_CASE(music_source_resamples_without_losing_frames) {
    MusicSource music;
    music.prepare(48000, kFrame);
    music.setSource(44100, 44100);
    auto tone = test::sine(500.0f, 44100.0f, 44100, 0.4f);
    std::vector<float> stereo(44100 * 2);
    for (int i = 0; i < 44100; ++i) stereo[(size_t) i * 2] = stereo[(size_t) i * 2 + 1] = tone[(size_t) i];
    EXPECT(music.push(stereo.data(), 44100) == 44100, "ring accepts a second of audio");
    music.setEndOfStream(true);
    music.setPlaying(true);

    std::vector<float> out((size_t) kFrame * 2);
    std::vector<float> left;
    for (int f = 0; f < 100; ++f) {
        music.render(out.data(), kFrame);
        for (int i = 0; i < kFrame; ++i) left.push_back(out[(size_t) i * 2]);
    }
    EXPECT(std::fabs(music.positionMs() - 1000.0) < 1.0, fmt("position %.2f ms", music.positionMs()));
    EXPECT(music.underruns() == 0, "no underruns");
    const float amp = test::toneAmplitude(left.data() + 4800, 38400, 500.0f, 48000.0f);
    EXPECT(std::fabs(amp - 0.4f) < 0.01f, fmt("tone amplitude %.4f", amp));

    for (int f = 0; f < 5; ++f) music.render(out.data(), kFrame);
    EXPECT(music.finished(), "finished after the last frame");

    music.push(stereo.data(), 1000);
    music.requestFlush();
    music.render(out.data(), kFrame);
    EXPECT(!music.flushPending(), "flush acknowledged by the audio thread");
}

static void feedMusic(LiveProcessor &p, int seconds) {
    auto m = musicLike((int) kSr * seconds, 17);
    std::vector<float> stereo(m.size() * 2);
    for (size_t i = 0; i < m.size(); ++i) stereo[i * 2] = stereo[i * 2 + 1] = m[i];
    p.music().setSource((int) kSr, (int64_t) m.size());
    p.music().push(stereo.data(), (int) m.size());
    p.music().setPlaying(true);
}

TEST_CASE(processor_audio_path_never_allocates) {
    LiveProcessor p;
    p.prepare((int) kSr, 1024, std::make_unique<PassthroughEchoCanceller>());
    feedMusic(p, 8);
    // Every optional stage on, so the whole chain is covered.
    p.params().set(kEchoMix, 0.4f);
    p.params().set(kNoiseReduction, 1.0f);
    p.params().set(kEchoCancel, 1.0f);
    p.params().set(kVoiceBody, 0.7f);
    p.params().set(kReverbMix, 0.3f);
    p.recorder().start();
    auto mic = test::sungVowel(220.0f, kSr, (int) kSr * 4, 0.2f);
    std::vector<float> out(1024 * 2);
    long allocations;
    {
        test::AllocationScope scope;
        int pos = 0;
        const int sizes[] = {192, 1024, 96, 480, 1000};
        for (int k = 0; pos + 1024 < (int) mic.size(); ++k) {
            const int n = sizes[k % 5];
            p.params().set(kVoiceGainDb, (float) (k % 7) - 3.0f);  // parameter churn
            p.params().set(kVoiceBody, (float) (k % 5) * 0.2f);
            p.params().set(kEchoTimeMs, 200.0f + (float) (k % 12) * 30.0f);
            if (k == 40) p.requestCalibration(true);
            p.process(mic.data() + pos, out.data(), n);
            pos += n;
        }
        allocations = scope.count();
    }
    EXPECT(allocations == 0, fmt("%.0f allocations", (double) allocations));
}

TEST_CASE(processor_ducks_music_under_voice_and_limits_output) {
    LiveProcessor p;
    p.prepare((int) kSr, 1024, std::make_unique<PassthroughEchoCanceller>());
    p.params().set(kDuckDepthDb, 12.0f);
    p.params().set(kMusicGainDb, 6.0f);
    p.params().set(kVoiceGainDb, 12.0f);
    feedMusic(p, 8);

    const int n = (int) kSr * 4;
    auto mic = test::noise(n, 0.0005f, 1);
    auto voice = test::sungVowel(220.0f, kSr, (int) kSr * 2, 0.4f);
    for (size_t i = 0; i < voice.size(); ++i) mic[(size_t) kSr * 2 + i] += voice[i];

    std::vector<float> out((size_t) n * 2);
    for (int pos = 0; pos < n; pos += kFrame) p.process(mic.data() + pos, out.data() + pos * 2, kFrame);
    float maxOut = 0.0f;
    for (float v : out) maxOut = std::max(maxOut, std::fabs(v));

    EXPECT(maxOut <= dbToLin(defaultParam(kLimiterCeilingDb)) + 1e-5f, fmt("peak %.4f", maxOut));
    EXPECT(p.meters().voiceActive.load(), "voice detected at the end");
    EXPECT(std::fabs(p.meters().duckGainDb.load() + 12.0f) < 1.0f, fmt("duck %.2f dB", p.meters().duckGainDb.load()));
}

#if defined(AV_HAVE_WEBRTC_APM)
/**
 * AEC3 with a Bluetooth-like 250 ms echo path, using the same pre-alignment the
 * processor applies. Measures echo return loss enhancement on the last seconds.
 */
TEST_CASE(aec3_cancels_echo_behind_bluetooth_delay) {
    auto aec = createEchoCanceller();
    EXPECT(aec->backend() == 1, "AEC3 backend");
    EXPECT(aec->prepare((int) kSr), "prepared");
    DelayEstimator est;
    est.prepare(kSr, LiveProcessor::kMaxEchoDelayMs);
    DelayLine align;
    align.prepare((int) (0.6f * kSr));

    const int seconds = 14;
    auto render = musicLike((int) kSr * seconds, 33);
    EchoPath path;
    path.prepare((int) (0.250f * kSr));
    path.gain = 0.25f;  // -12 dB speaker-to-mic coupling

    std::vector<float> mic((size_t) kFrame), ref((size_t) kFrame), out((size_t) kFrame);
    double echoE = 0.0, residualE = 0.0;
    long allocations = 0;
    for (int f = 0; f < (int) kSr * seconds / kFrame; ++f) {
        const float *r = render.data() + (size_t) f * kFrame;
        for (int i = 0; i < kFrame; ++i) mic[(size_t) i] = path.process(r[i]);
        est.process(r, mic.data(), kFrame);
        if (est.delayMs() >= 0.0f) {
            const int want = (int) (std::max(0.0f, est.delayMs() - LiveProcessor::kAecHeadroomMs) * 0.001f * kSr);
            if (std::abs(want - align.delay()) > (int) (0.02f * kSr)) align.setDelay(want);
        }
        std::copy(mic.begin(), mic.end(), out.begin());
        {
            test::AllocationScope scope;
            aec->processCapture(out.data());
            std::copy(r, r + kFrame, ref.begin());
            align.process(ref.data(), kFrame);
            aec->analyzeRender(ref.data());
            allocations += scope.count();
        }
        if (f >= (seconds - 4) * 100) {
            for (int i = 0; i < kFrame; ++i) {
                echoE += (double) mic[(size_t) i] * mic[(size_t) i];
                residualE += (double) out[(size_t) i] * out[(size_t) i];
            }
        }
    }
    const double erle = 10.0 * std::log10(echoE / (residualE + 1e-12));
    EXPECT(std::fabs(est.delayMs() - 250.0f) < 4.0f, fmt("estimated %.1f ms", est.delayMs()));
    EXPECT(erle > 20.0, fmt("ERLE %.1f dB", erle));
    EXPECT(allocations == 0, fmt("%.0f allocations in the frame loop", (double) allocations));
    std::printf("    info: AEC3 ERLE %.1f dB\n", erle);
}
#endif
