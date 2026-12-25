#include <algorithm>
#include "TestHarness.h"
#include "core/CaptureSync.h"
#include "dsp/AutoTune.h"
#include "dsp/Dynamics.h"
#include "engine/LiveProcessor.h"

using namespace av;
using test::fmt;

static constexpr float kSr = 48000.0f;
static constexpr int kFrame = 480;

/** Splices in a tone: places where the waveform bends far more than the tone itself can. */
static int clicks(const std::vector<float> &x, float freq, float amp, size_t from) {
    const double w = 2.0 * M_PI * freq / kSr;
    const double limit = amp * w * w * 4.0 + 1e-3;
    int count = 0;
    size_t last = 0;
    for (size_t i = from + 2; i < x.size(); ++i) {
        const double bend = std::fabs((double) x[i] - 2.0 * x[i - 1] + x[i - 2]);
        if (bend > limit && i - last > 240) {
            ++count;
            last = i;
        }
    }
    return count;
}

/** Microphone running `ppm` faster than the speaker, uneven callbacks and optional stalls. */
struct ClockSim {
    double ppm = 0.0;
    int burst = 192;
    float jitterMs = 0.0f;
    int stallEvery = 0;      // callbacks between capture stalls
    float stallMs = 0.0f;

    std::vector<float> out;
    int misses = 0;
    int cushion = 0;
    long allocations = 0;

    void run(int seconds) {
        CaptureSync sync;
        sync.prepare(kSr, 96, 8192);
        std::mt19937 rng(1);
        std::uniform_real_distribution<double> jitter(0.0, jitterMs * 0.001 * kSr);
        std::vector<float> block((size_t) burst), src(96);
        out.reserve((size_t) (seconds * kSr) + 4096);
        int64_t captured = 0;
        test::AllocationScope scope;
        for (int k = 1; (int64_t) k * burst < (int64_t) (seconds * kSr); ++k) {
            const double now = k * (double) burst + jitter(rng);
            // While stalled nothing arrives; the backlog then lands at once.
            const bool stalled = stallEvery > 0 && k > stallEvery && (k % stallEvery) * burst < stallMs * 0.001f * kSr;
            const int64_t due = stalled ? captured : (int64_t) (now * (1.0 + ppm * 1e-6)) / 96 * 96;
            while (captured < due) {
                for (int i = 0; i < 96; ++i) src[(size_t) i] = 0.3f * (float) std::sin(2.0 * M_PI * 200.0 * (double) (captured + i) / kSr);
                sync.write(src.data(), 96);
                captured += 96;
            }
            if (!sync.read(block.data(), burst)) ++misses;
            out.insert(out.end(), block.begin(), block.end());
        }
        allocations = scope.count();
        cushion = sync.cushionFrames();
    }
};

TEST_CASE(capture_sync_absorbs_clock_drift_without_clicks) {
    for (double ppm : {-300.0, -100.0, 0.0, 100.0, 300.0}) {
        ClockSim s;
        s.ppm = ppm;
        s.run(40);
        EXPECT(clicks(s.out, 200.0f, 0.3f, 4800) == 0, fmt("%.0f ppm: %.0f clicks", ppm, clicks(s.out, 200.0f, 0.3f, 4800)));
        EXPECT(s.misses == 0, fmt("%.0f ppm: %.0f misses", ppm, s.misses));
        EXPECT(s.allocations == 0, "no allocations");
    }
}

TEST_CASE(capture_sync_adapts_to_uneven_bluetooth_callbacks) {
    ClockSim s;
    s.ppm = -100.0;
    s.burst = 960;
    s.jitterMs = 12.0f;
    s.run(40);
    const int late = clicks(s.out, 200.0f, 0.3f, (size_t) kSr * 5);
    std::printf("    info: %d miss(es) while learning, cushion %.1f ms\n", s.misses, s.cushion * 1000.0f / kSr);
    EXPECT(clicks(s.out, 200.0f, 0.3f, 4800) == 0, fmt("%.0f clicks", clicks(s.out, 200.0f, 0.3f, 4800)));
    EXPECT(late == 0 && s.misses <= 3, fmt("%.0f misses", s.misses));
}

TEST_CASE(capture_sync_fades_through_real_dropouts) {
    ClockSim s;
    s.stallEvery = 500;  // every 2 s the microphone delivers nothing for 100 ms
    s.stallMs = 100.0f;
    s.run(12);
    EXPECT(s.misses > 0, "the stall is a real shortage");
    EXPECT(clicks(s.out, 200.0f, 0.3f, 4800) == 0, fmt("%.0f clicks", clicks(s.out, 200.0f, 0.3f, 4800)));
}

TEST_CASE(capture_sync_keeps_treble) {
    CaptureSync sync;
    sync.prepare(kSr, 96, 8192);
    std::vector<float> in(96), out(192), all;
    int64_t t = 0;
    for (int k = 0; k < 2000; ++k) {
        // 300 ppm fast mic, so the read position sweeps every fractional phase.
        const int64_t due = (int64_t) ((k + 1) * 192 * 1.0003) / 96 * 96;
        while (t < due) {
            for (int i = 0; i < 96; ++i) in[(size_t) i] = 0.3f * (float) std::sin(2.0 * M_PI * 12000.0 * (double) (t + i) / kSr);
            sync.write(in.data(), 96);
            t += 96;
        }
        sync.read(out.data(), 192);
        all.insert(all.end(), out.begin(), out.end());
    }
    const float level = test::rmsDb(all.data() + 48000, 240000) - 20.0f * std::log10(0.3f / std::sqrt(2.0f));
    EXPECT(std::fabs(level) < 0.5f, fmt("12 kHz at %.2f dB", level));
}

/** Consonants switch the pitch tracker off and on; each switch used to splice the waveform. */
TEST_CASE(autotune_does_not_click_between_vowels_and_consonants) {
    PsolaShifter s;
    s.prepare((int) kSr);
    s.pitchRatio = 1.02f;
    std::vector<float> out;
    for (int i = 0; i < (int) kSr * 4; ++i) {
        if (i % 9600 == 0) s.setPeriod((i / 9600) % 2 ? 0.0f : 240.0f);
        out.push_back(s.process(0.3f * std::sin(2.0f * (float) M_PI * 200.0f * (float) i / kSr)));
    }
    EXPECT(clicks(out, 200.0f, 0.3f, 4800) == 0, fmt("%.0f clicks", clicks(out, 200.0f, 0.3f, 4800)));
}

/** The shifter must only use audio already recorded: silence before a note stays out of it. */
TEST_CASE(autotune_keeps_a_steady_level) {
    PsolaShifter s;
    s.prepare((int) kSr);
    s.pitchRatio = 1.001f;
    s.setPeriod(kSr / 210.0f);
    std::vector<float> out;
    for (int i = 0; i < (int) kSr; ++i) out.push_back(s.process(0.3f * std::sin(2.0f * (float) M_PI * 210.0f * (float) i / kSr)));
    float lo = 100.0f, hi = -100.0f;
    for (int i = 2400; i + 960 < (int) kSr; i += 960) {
        const float db = test::rmsDb(out.data() + i, 960);
        lo = std::min(lo, db);
        hi = std::max(hi, db);
    }
    EXPECT(hi - lo < 1.0f, fmt("level moves %.2f dB", hi - lo));
}

TEST_CASE(limiter_ramps_before_the_peak) {
    Limiter lim;
    lim.prepare(kSr);
    lim.setCeilingDb(-1.0f);
    // A quiet tone jumps 12 dB over the ceiling: the gain must glide there, not snap.
    float prev = 1.0f, fastest = 0.0f;
    for (int i = 0; i < 9600; ++i) {
        float l = (i < 4800 ? 0.1f : 3.0f) * std::sin(2.0f * (float) M_PI * 1000.0f * (float) i / kSr), r = l;
        lim.process(l, r);
        fastest = std::max(fastest, std::fabs(lim.gain() - prev));
        prev = lim.gain();
    }
    EXPECT(fastest < 0.03f, fmt("largest gain step %.3f", fastest));
}

/** Runs the shipped defaults with speaker echo reaching the mic behind a Bluetooth delay. */
static std::vector<float> throughRoom(const std::vector<float> &voice, bool echoCancel, float echo) {
    LiveProcessor p;
    p.prepare((int) kSr, 1024, createEchoCanceller());
    p.params().set(kAntiFeedback, 0.0f);
    if (echoCancel) p.params().set(kEchoCancel, 1.0f);
    std::vector<float> line((size_t) (0.22f * kSr), 0.0f), mic((size_t) kFrame), out((size_t) kFrame * 2), all;
    size_t pos = 0;
    for (size_t f = 0; f + kFrame <= voice.size(); f += kFrame) {
        for (int i = 0; i < kFrame; ++i) mic[(size_t) i] = voice[f + (size_t) i] + echo * line[(pos + (size_t) i) % line.size()];
        p.process(mic.data(), out.data(), kFrame);
        for (int i = 0; i < kFrame; ++i) {
            line[pos] = out[(size_t) i * 2];
            pos = (pos + 1) % line.size();
            all.push_back(out[(size_t) i * 2]);
        }
    }
    return all;
}

TEST_CASE(default_chain_keeps_the_voice_whole) {
    auto voice = test::sungVowel(220.0f, kSr, (int) kSr * 10, 0.12f);
    auto reference = throughRoom(voice, false, 0.0f);
    auto live = throughRoom(voice, false, 0.1f);
    float worst = 0.0f;
    for (int i = (int) kSr; i + kFrame < (int) live.size(); i += kFrame) {
        worst = std::min(worst, test::rmsDb(&live[(size_t) i], kFrame) - test::rmsDb(&reference[(size_t) i], kFrame));
    }
    // The echo itself interferes by a few dB; the canceller used to punch 30 dB holes.
    EXPECT(worst > -6.0f, fmt("deepest hole %.1f dB", worst));
}

TEST_CASE(rumble_filter_removes_handling_noise_before_the_gate) {
    LiveProcessor p;
    p.prepare((int) kSr, 1024, createEchoCanceller());
    auto thump = test::sine(25.0f, kSr, (int) kSr * 2, 0.05f);  // -26 dBFS, far above the gate
    std::vector<float> out((size_t) kFrame * 2);
    for (size_t f = 0; f + kFrame <= thump.size(); f += kFrame) p.process(&thump[f], out.data(), kFrame);
    EXPECT(!p.meters().gateOpen.load(), "gate stays closed on rumble");
}

#if defined(AV_HAVE_WEBRTC_APM)
TEST_CASE(noise_reduction_lowers_steady_noise_when_enabled) {
    auto level = [](bool on, long &allocations) {
        LiveProcessor p;
        p.prepare((int) kSr, 1024, createEchoCanceller());
        p.params().set(kGateThresholdDb, -80.0f);  // measure the reducer, not the gate
        auto hiss = test::noise((int) kSr * 4, 0.004f, 5);
        std::vector<float> out((size_t) kFrame * 2), tail;
        test::AllocationScope scope;
        for (size_t f = 0; f + kFrame <= hiss.size(); f += kFrame) {
            if (f == (size_t) kFrame * 10) p.params().set(kNoiseReduction, on ? 1.0f : 0.0f);
            p.process(&hiss[f], out.data(), kFrame);
        }
        allocations = scope.count();
        return test::rmsDb(out.data(), kFrame * 2);
    };
    long a = 0, b = 0;
    const float off = level(false, a), on = level(true, b);
    std::printf("    info: noise reduction %.1f dB\n", on - off);
    EXPECT(on < off - 6.0f, fmt("%.1f dB", on - off));
    EXPECT(a + b == 0, "no allocations when toggled");
}
#endif
