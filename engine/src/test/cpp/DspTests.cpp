#include "TestHarness.h"
#include "dsp/Biquad.h"
#include "dsp/Dynamics.h"
#include "dsp/Fft.h"
#include "dsp/NotchBank.h"
#include "dsp/Resampler.h"
#include "dsp/ThreeBandEq.h"
#include "dsp/Vad.h"

using namespace av;
using test::fmt;

static constexpr float kSr = 48000.0f;

TEST_CASE(notch_attenuates_center_and_spares_neighbours) {
    Biquad notch;
    notch.peaking(kSr, 2500.0f, 17.3f, -24.0f);  // NotchBank's semitone bandwidth
    EXPECT(std::fabs(notch.magnitudeDb(kSr, 2500.0f) + 24.0) < 0.5, fmt("center %.2f dB", notch.magnitudeDb(kSr, 2500.0f)));
    // Musical neighbours a whole tone and a fourth away keep almost all their level.
    EXPECT(notch.magnitudeDb(kSr, 2500.0f * 1.335f) > -0.7, fmt("+4th %.2f dB", notch.magnitudeDb(kSr, 3337.5f)));
    EXPECT(notch.magnitudeDb(kSr, 2500.0f / 1.335f) > -0.7, fmt("-4th %.2f dB", notch.magnitudeDb(kSr, 1872.7f)));
    EXPECT(notch.magnitudeDb(kSr, 2500.0f * 1.1225f) > -3.5, fmt("+tone %.2f dB", notch.magnitudeDb(kSr, 2806.0f)));

    // Time domain agrees with the analytic response.
    auto x = test::sine(2500.0f, kSr, 48000, 0.5f);
    for (auto &v : x) v = notch.process(v);
    const float amp = test::toneAmplitude(x.data() + 24000, 24000, 2500.0f, kSr);
    EXPECT(20.0f * std::log10(amp / 0.5f) < -22.0f, fmt("measured %.2f dB", 20.0 * std::log10(amp / 0.5f)));
}

TEST_CASE(notch_bank_places_deepens_and_releases) {
    NotchBank bank;
    bank.prepare(kSr);
    bank.holdSeconds = 1.0f;
    bank.releaseDbPerSecond = 10.0f;

    const int slot = bank.engage(1000.0f);
    EXPECT(slot >= 0, "slot allocated");
    bank.update(4800);  // 100 ms of attack
    EXPECT(std::fabs(bank.depthDb(slot) - NotchBank::kInitialDepthDb) < 0.1f, fmt("depth %.2f", bank.depthDb(slot)));

    EXPECT(bank.engage(1010.0f) == slot, "nearby frequency reuses the slot");
    bank.update(4800);
    EXPECT(bank.depthDb(slot) > NotchBank::kInitialDepthDb + 5.0f, fmt("deepened to %.2f", bank.depthDb(slot)));

    EXPECT(bank.engage(3000.0f) != slot, "distant frequency gets its own slot");
    EXPECT(bank.activeCount() == 2, "two active");

    for (int i = 0; i < 200; ++i) bank.update(4800);  // 20 s: hold then full release
    EXPECT(bank.activeCount() == 0, fmt("released, %g active", bank.activeCount()));
}

TEST_CASE(notch_bank_recycles_oldest_when_full) {
    NotchBank bank;
    bank.prepare(kSr);
    for (int i = 0; i < NotchBank::kSlots; ++i) {
        bank.engage(500.0f * (float) (i + 1));
        bank.update(480);
    }
    EXPECT(bank.activeCount() == NotchBank::kSlots, "all slots busy");
    const int reused = bank.engage(9500.0f);
    EXPECT(reused == 0, "oldest slot recycled");
    EXPECT(std::fabs(bank.frequency(0) - 9500.0f) < 1.0f, "slot moved to the new howl");
}

TEST_CASE(gate_closes_on_noise_and_opens_on_signal) {
    NoiseGate gate;
    gate.prepare(kSr);
    gate.setThresholdDb(-40.0f);
    gate.setRangeDb(-40.0f);

    auto quiet = test::noise(24000, 0.002f);  // ~ -54 dBFS
    for (auto &v : quiet) v = gate.process(v);
    EXPECT(!gate.isOpen(), "closed on room noise");
    EXPECT(test::rmsDb(quiet.data() + 12000, 12000) < -85.0f, fmt("residual %.1f dB", test::rmsDb(quiet.data() + 12000, 12000)));

    auto loud = test::sine(300.0f, kSr, 24000, 0.1f);  // -20 dBFS
    for (auto &v : loud) v = gate.process(v);
    EXPECT(gate.isOpen(), "open on voice");
    EXPECT(std::fabs(test::rmsDb(loud.data() + 12000, 12000) - test::rmsDb(test::sine(300.0f, kSr, 12000, 0.1f).data(), 12000)) < 0.5f,
           "passes signal unchanged");
}

TEST_CASE(gate_hysteresis_prevents_chatter) {
    NoiseGate gate;
    gate.prepare(kSr);
    gate.setThresholdDb(-30.0f);
    // A level oscillating 2 dB around the threshold must not toggle the gate.
    int toggles = 0;
    bool last = false;
    for (int block = 0; block < 100; ++block) {
        const float amp = dbToLin(-30.0f + (block % 2 ? 1.0f : -2.0f)) * 1.41f;
        for (int i = 0; i < 480; ++i) {
            gate.process(amp * std::sin(2.0f * (float) M_PI * 400.0f * (block * 480 + i) / kSr));
        }
        if (gate.isOpen() != last) ++toggles;
        last = gate.isOpen();
    }
    EXPECT(toggles <= 1, fmt("toggles %.0f", toggles));
}

TEST_CASE(compressor_static_curve) {
    Compressor comp;
    comp.prepare(kSr);
    comp.thresholdDb = -20.0f;
    comp.ratio = 4.0f;
    comp.kneeDb = 0.0f;
    EXPECT(comp.staticGainDb(-30.0f) == 0.0f, "no gain change below threshold");
    EXPECT(std::fabs(comp.staticGainDb(0.0f) + 15.0f) < 1e-3f, fmt("20 dB over -> %.2f", comp.staticGainDb(0.0f)));
    comp.kneeDb = 6.0f;
    const float inKnee = comp.staticGainDb(-20.0f);
    EXPECT(inKnee < 0.0f && inKnee > -1.5f, fmt("soft knee %.3f", inKnee));
}

TEST_CASE(compressor_dynamic_reduction_matches_ratio) {
    Compressor comp;
    comp.prepare(kSr);
    comp.thresholdDb = -24.0f;
    comp.ratio = 3.0f;
    comp.kneeDb = 0.0f;
    auto x = test::sine(1000.0f, kSr, 48000, dbToLin(-6.0f));
    for (auto &v : x) v = comp.process(v);
    // Peak detector sees -6 dB: 18 dB over -> 12 dB reduction.
    const float outPeakDb = linToDb(test::toneAmplitude(x.data() + 24000, 24000, 1000.0f, kSr));
    EXPECT(std::fabs(outPeakDb - (-18.0f)) < 1.0f, fmt("out peak %.2f dB", outPeakDb));
}

TEST_CASE(limiter_never_exceeds_ceiling) {
    Limiter lim;
    lim.prepare(kSr);
    lim.setCeilingDb(-1.0f);
    const float ceiling = dbToLin(-1.0f);
    auto x = test::noise(48000, 0.8f, 7);
    float maxOut = 0.0f;
    for (size_t i = 0; i < x.size(); ++i) {
        float l = x[i] * 3.0f, r = -x[i] * 2.0f;
        lim.process(l, r);
        maxOut = std::max(maxOut, std::max(std::fabs(l), std::fabs(r)));
    }
    EXPECT(maxOut <= ceiling + 1e-6f, fmt("max %.4f", maxOut));
    // Quiet signal after release passes at unity.
    for (int i = 0; i < 48000; ++i) { float l = 0.0f, r = 0.0f; lim.process(l, r); }
    float l = 0.0f, r = 0.0f;
    for (int i = 0; i <= lim.latencySamples(); ++i) {
        l = r = 0.1f;
        lim.process(l, r);
    }
    EXPECT(std::fabs(l - 0.1f) < 0.002f, fmt("recovered gain %.4f", l / 0.1f));
}

TEST_CASE(eq_bands_move_their_region_only) {
    ThreeBandEq eq;
    eq.prepare(kSr);
    eq.setLowDb(6.0f);
    auto lowTone = test::sine(160.0f, kSr, 48000, 0.1f);
    auto highTone = test::sine(10000.0f, kSr, 48000, 0.1f);
    for (auto &v : lowTone) v = eq.process(v);
    eq.reset();
    for (auto &v : highTone) v = eq.process(v);
    const float lowGain = linToDb(test::toneAmplitude(lowTone.data() + 24000, 24000, 160.0f, kSr) / 0.1f);
    const float highGain = linToDb(test::toneAmplitude(highTone.data() + 24000, 24000, 10000.0f, kSr) / 0.1f);
    EXPECT(lowGain > 3.0f, fmt("bass boost %.2f dB", lowGain));
    EXPECT(std::fabs(highGain) < 0.5f, fmt("treble untouched %.2f dB", highGain));
}

TEST_CASE(vad_and_ducker_follow_voice_with_attack_and_release) {
    VoiceActivityDetector vad;
    Ducker duck;
    vad.prepare(kSr);
    duck.prepare(kSr);
    duck.setDepthDb(12.0f);
    duck.setAttackMs(50.0f);
    duck.setReleaseMs(400.0f);

    auto floor = test::noise(48000, 0.001f, 3);
    for (float v : floor) duck.process(vad.process(v));
    EXPECT(!vad.active(), "silence is not voice");
    EXPECT(duck.gain() > 0.99f, "music at full level");

    auto voice = test::sungVowel(220.0f, kSr, 24000);
    for (size_t i = 0; i < voice.size(); ++i) duck.process(vad.process(voice[i] + floor[i]));
    EXPECT(vad.active(), "voice detected");
    EXPECT(std::fabs(linToDb(duck.gain()) + 12.0f) < 0.5f, fmt("ducked to %.2f dB", linToDb(duck.gain())));

    // 250 ms hangover + 400 ms release time constant: after 2 s it is back.
    for (int i = 0; i < 96000; ++i) duck.process(vad.process(floor[(size_t) i % floor.size()]));
    EXPECT(!vad.active(), "voice ended");
    EXPECT(linToDb(duck.gain()) > -0.5f, fmt("released to %.2f dB", linToDb(duck.gain())));
}

TEST_CASE(fft_finds_bin_of_sine) {
    Fft fft;
    fft.prepare(1024);
    std::vector<float> re(1024), im(1024, 0.0f);
    for (int i = 0; i < 1024; ++i) re[(size_t) i] = std::cos(2.0f * (float) M_PI * 37.0f * i / 1024.0f);
    fft.transform(re.data(), im.data());
    int best = 0;
    float bestMag = 0.0f;
    for (int k = 0; k < 512; ++k) {
        const float m = std::hypot(re[(size_t) k], im[(size_t) k]);
        if (m > bestMag) { bestMag = m; best = k; }
    }
    EXPECT(best == 37, fmt("peak at bin %.0f", best));
    EXPECT(std::fabs(bestMag - 512.0f) < 0.5f, fmt("magnitude %.2f", bestMag));
}

TEST_CASE(resampler_preserves_frequency) {
    StereoResampler rs;
    rs.setRatio(44100.0, 48000.0);
    auto src = test::sine(1000.0f, 44100.0f, 44100, 0.5f);
    size_t cursor = 0;
    std::vector<float> out(48000 * 2);
    rs.pull(out.data(), 48000, [&](float *in, int) {
        if (cursor >= src.size()) return 0;
        in[0] = in[1] = src[cursor++];
        return 1;
    });
    std::vector<float> left(48000);
    for (int i = 0; i < 48000; ++i) left[(size_t) i] = out[(size_t) i * 2];
    const float at1k = test::toneAmplitude(left.data() + 4800, 38400, 1000.0f, 48000.0f);
    const float off = test::toneAmplitude(left.data() + 4800, 38400, 1088.0f, 48000.0f);
    EXPECT(std::fabs(at1k - 0.5f) < 0.01f, fmt("1 kHz amplitude %.4f", at1k));
    EXPECT(off < 0.005f, fmt("wrong-pitch energy %.4f", off));
    EXPECT(cursor > 44000, "consumed the whole second");
}
