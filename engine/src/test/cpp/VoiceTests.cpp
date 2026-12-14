#include <algorithm>
#include "TestHarness.h"
#include "aec/EchoCanceller.h"
#include "dsp/AutoTune.h"
#include "dsp/PitchDetector.h"
#include "dsp/VoiceEnhancer.h"
#include "engine/LiveProcessor.h"

using namespace av;
using test::fmt;

static constexpr float kSr = 48000.0f;
static constexpr int kFrame = 480;

/** Steady harmonic tone (no vibrato), like a held sung note. */
static std::vector<float> heldNote(float f0, int frames, float amp = 0.2f) {
    std::vector<float> out((size_t) frames);
    for (int i = 0; i < frames; ++i) {
        float v = 0.0f;
        for (int h = 1; h <= 8; ++h) v += std::sin(2.0f * (float) M_PI * f0 * h * i / kSr) / (float) h;
        out[(size_t) i] = v * amp;
    }
    return out;
}

/** Median pitch of the last `seconds` of a signal. */
static float measuredHz(const std::vector<float> &x, float seconds) {
    PitchDetector det;
    det.prepare((int) kSr);
    std::vector<float> found;
    const size_t start = x.size() - (size_t) (seconds * kSr);
    for (size_t i = 0; i < x.size(); ++i) {
        if (det.push(x[i]) && i >= start && det.voiced()) found.push_back(det.frequency());
    }
    if (found.empty()) return 0.0f;
    std::sort(found.begin(), found.end());
    return found[found.size() / 2];
}

static float cents(float a, float b) { return 1200.0f * std::log2(a / b); }

static std::vector<float> runTune(const std::vector<float> &in, float amount, int key, ScaleType scale) {
    AutoTune t;
    t.prepare(kSr);
    t.setAmount(amount);
    t.setKey(key);
    t.setScale((int) scale);
    t.setSpeedMs(20.0f);
    std::vector<float> out(in.size());
    for (size_t i = 0; i < in.size(); ++i) out[i] = t.process(in[i]);
    return out;
}

TEST_CASE(autotune_pulls_flat_note_into_tune) {
    const float sung = 430.0f;  // 39 cents flat of A4
    auto out = runTune(heldNote(sung, (int) kSr * 2), 1.0f, 0, ScaleType::Chromatic);
    const float hz = measuredHz(out, 1.0f);
    std::printf("    info: sung %.1f Hz -> %.1f Hz (%.1f cents from A4)\n", sung, hz, cents(hz, 440.0f));
    EXPECT(std::fabs(cents(hz, 440.0f)) < 8.0f, fmt("output %.1f Hz", hz));
}

TEST_CASE(autotune_snaps_to_the_chosen_scale) {
    // 290 Hz sits between C#4 and D4; C major has no C#, so it must land on D4 (293.7 Hz).
    auto out = runTune(heldNote(290.0f, (int) kSr * 2), 1.0f, 0, ScaleType::Major);
    const float hz = measuredHz(out, 1.0f);
    EXPECT(std::fabs(cents(hz, 293.66f)) < 10.0f, fmt("output %.1f Hz", hz));
}

TEST_CASE(autotune_off_is_a_clean_delay) {
    AutoTune t;
    t.prepare(kSr);
    t.setAmount(0.0f);
    auto in = test::sungVowel(220.0f, kSr, (int) kSr, 0.2f);
    const int lat = t.latencySamples();
    double err = 0.0;
    for (size_t i = 0; i < in.size(); ++i) {
        const float y = t.process(in[i]);
        if ((int) i >= lat) err = std::max(err, (double) std::fabs(y - in[i - (size_t) lat]));
    }
    EXPECT(err < 1e-5, fmt("max error %.2e", err));
    EXPECT(lat * 1000.0f / kSr < 15.0f, fmt("latency %.1f ms", lat * 1000.0 / kSr));
}

TEST_CASE(autotune_reports_sung_note_and_never_allocates) {
    AutoTune t;
    t.prepare(kSr);
    t.setAmount(0.7f);
    auto in = heldNote(261.63f, (int) kSr);  // C4
    long allocations;
    {
        test::AllocationScope scope;
        for (float v : in) t.process(v);
        allocations = scope.count();
    }
    EXPECT(allocations == 0, fmt("%.0f allocations", (double) allocations));
    EXPECT(t.note() == 0, fmt("note %.0f", t.note()));
    EXPECT(std::fabs(t.cents()) < 5.0f, fmt("cents %.1f", t.cents()));
}

TEST_CASE(enhancer_adds_body_and_harmonics_within_bounds) {
    auto in = test::sine(200.0f, kSr, (int) kSr, 0.3f);
    auto run = [&](float amount) {
        VoiceEnhancer e;
        e.prepare(kSr);
        e.setAmount(amount);
        std::vector<float> out(in.size());
        for (size_t i = 0; i < in.size(); ++i) out[i] = e.process(in[i]);
        return out;
    };
    auto dry = run(0.0f);
    auto full = run(1.0f);
    const int n = (int) kSr / 2;
    const float *tail0 = dry.data() + n, *tail1 = full.data() + n;
    const float fundGain = 20.0f * std::log10(test::toneAmplitude(tail1, n, 200.0f, kSr) / test::toneAmplitude(tail0, n, 200.0f, kSr));
    const float third = 20.0f * std::log10(test::toneAmplitude(tail1, n, 600.0f, kSr) + 1e-9f);
    const float third0 = 20.0f * std::log10(test::toneAmplitude(tail0, n, 600.0f, kSr) + 1e-9f);
    float peak = 0.0f;
    for (float v : full) peak = std::max(peak, std::fabs(v));
    std::printf("    info: body +%.1f dB at 200 Hz, 3rd harmonic %.1f dB (dry %.1f dB)\n", fundGain, third, third0);
    EXPECT(fundGain > 2.0f && fundGain < 7.0f, fmt("warmth %.1f dB", fundGain));
    EXPECT(third > third0 + 30.0f && third > -60.0f, fmt("3rd harmonic %.1f dB", third));
    EXPECT(peak < 0.3f * 2.5f, fmt("peak %.3f", peak));
    EXPECT(std::equal(dry.begin(), dry.end(), in.begin()), "amount 0 is bypass");
}

TEST_CASE(enhancer_de_esses_loud_sibilance_only) {
    // Sibilance: noise above 5 kHz. Quiet sibilance keeps the static presence boost; loud
    // sibilance gets pulled down.
    auto hiss = test::noise((int) kSr, 1.0f, 3);
    Biquad hp1, hp2;
    hp1.highPass(kSr, 6000.0f, 0.707f);
    hp2.highPass(kSr, 6000.0f, 0.707f);
    for (auto &v : hiss) v = hp2.process(hp1.process(v));
    auto gainAt = [&](float level) {
        VoiceEnhancer e;
        e.prepare(kSr);
        e.setAmount(1.0f);
        std::vector<float> in(hiss.size()), out(hiss.size());
        for (size_t i = 0; i < hiss.size(); ++i) {
            in[i] = hiss[i] * level;
            out[i] = e.process(in[i]);
        }
        const int n = (int) kSr / 2;
        return test::rmsDb(out.data() + n, n) - test::rmsDb(in.data() + n, n);
    };
    const float quiet = gainAt(0.003f), loud = gainAt(0.3f);
    std::printf("    info: sibilance gain %.1f dB quiet, %.1f dB loud\n", quiet, loud);
    EXPECT(loud < quiet - 4.0f, fmt("loud %.1f dB vs quiet %.1f dB", loud, quiet));
}

TEST_CASE(doubler_widens_voice_only_when_enabled) {
    auto voice = test::sungVowel(220.0f, kSr, (int) kSr, 0.2f);
    auto run = [&](float amount, double &corr) {
        Doubler d;
        d.prepare(kSr);
        d.setAmount(amount);
        double lr = 0.0, ll = 0.0, rr = 0.0;
        for (size_t i = 0; i < voice.size(); ++i) {
            float l = voice[i], r = voice[i];
            d.process(voice[i], l, r);
            if (i > voice.size() / 2) { lr += (double) l * r; ll += (double) l * l; rr += (double) r * r; }
        }
        corr = lr / std::sqrt(ll * rr);
    };
    double off = 0.0, on = 0.0;
    run(0.0f, off);
    run(1.0f, on);
    EXPECT(off > 0.9999, fmt("bypass correlation %.4f", off));
    EXPECT(on < 0.97, fmt("doubled correlation %.4f", on));
}

/**
 * Room loop around the full processor: stable at the user's gain, unstable 9 dB above it
 * (resonance at 2 kHz, 20 ms acoustic delay, speaker saturation).
 */
struct RoomLoop {
    LiveProcessor p;
    Biquad room;
    std::vector<float> loop = std::vector<float>(960, 0.0f);
    int loopPos = 0;
    std::vector<float> bed = test::noise((int) (kSr * 40), 0.001f, 21);
    size_t t = 0;
    std::vector<float> mic = std::vector<float>(kFrame), out = std::vector<float>(kFrame * 2);
    static constexpr float kGain = 0.12f;  // ~ -4.6 dB small-signal loop gain at the resonance

    RoomLoop() {
        p.prepare((int) kSr, 1024, std::make_unique<PassthroughEchoCanceller>());
        p.params().set(kFeedbackSensitivity, 0.5f);
        p.params().set(kGateThresholdDb, -80.0f);  // keep the room noise flowing round the loop
        room.peaking(kSr, 2000.0f, 8.0f, 9.0f);
    }

    /** Runs the loop; returns the output level of its last second in dBFS. */
    double run(float seconds) {
        const int delay = (int) loop.size();
        const int frames = (int) (seconds * kSr) / kFrame;
        double energy = 0.0;
        int count = 0;
        for (int f = 0; f < frames; ++f) {
            for (int i = 0; i < kFrame; ++i) {
                mic[(size_t) i] = bed[t++ % bed.size()] + room.process(loop[(size_t) ((loopPos + i) % delay)] * kGain);
            }
            p.process(mic.data(), out.data(), kFrame);
            for (int i = 0; i < kFrame; ++i) {
                const float y = std::tanh(out[(size_t) i * 2]);
                loop[(size_t) loopPos] = y;
                loopPos = (loopPos + 1) % delay;
                if (f >= frames - 100) { energy += (double) y * y; ++count; }
            }
        }
        return 10.0 * std::log10(energy / std::max(count, 1) + 1e-12);
    }
};

TEST_CASE(show_without_calibration_needs_live_notches) {
    RoomLoop r;
    r.run(2.0f);
    r.p.params().set(kVoiceGainDb, 6.0f);
    r.run(6.0f);
    EXPECT(r.p.feedback().eventCount() > 0, "the hotter show howls and is caught live");
}

/** Calibration must find and pin the howl so the hotter show has no feedback events. */
TEST_CASE(calibration_pins_room_resonances_before_the_show) {
    RoomLoop r;
    LiveProcessor &p = r.p;
    r.run(2.0f);
    EXPECT(p.feedback().eventCount() == 0, "stable at the user's gain");

    p.requestCalibration(true);
    long allocations;
    {
        test::AllocationScope scope;
        r.run(1.0f);
        allocations = scope.count();
    }
    EXPECT(p.meters().calibration.load() > 0.0f, "calibration running");
    r.run(LiveProcessor::kCalibrationSeconds - 0.5f);
    EXPECT(allocations == 0, fmt("%.0f allocations", (double) allocations));
    EXPECT(p.meters().calibration.load() < 0.0f, "calibration finished");
    const int pinned = p.feedback().pinnedNotches();
    EXPECT(pinned >= 1, fmt("%.0f pinned", pinned));
    EXPECT(std::fabs(p.feedback().lastFrequencyHz() - 2000.0f) < 120.0f, fmt("found %.0f Hz", p.feedback().lastFrequencyHz()));

    // Show: 6 dB hotter than before calibration, inside the 9 dB that was tested.
    p.params().set(kVoiceGainDb, 6.0f);
    const int before = p.feedback().eventCount();
    const double tail = r.run(6.0f);
    std::printf("    info: %d pinned notch(es), show tail %.1f dBFS, %d new event(s)\n", pinned, tail,
                p.feedback().eventCount() - before);
    EXPECT(p.feedback().eventCount() == before, fmt("%.0f new events", p.feedback().eventCount() - before));
    EXPECT(tail < -40.0, fmt("tail %.1f dBFS", tail));

    // A stream restart (Bluetooth reconnect) keeps the room calibration.
    p.reset();
    EXPECT(p.feedback().notches().pinnedCount() == pinned, "pinned notches survive a restart");

    p.requestClearCalibration();
    r.run(0.1f);
    EXPECT(p.feedback().pinnedNotches() == 0, "cleared");
}

TEST_CASE(recorder_taps_the_final_mix) {
    LiveProcessor p;
    p.prepare((int) kSr, 1024, std::make_unique<PassthroughEchoCanceller>());
    auto mic = test::sungVowel(220.0f, kSr, kFrame * 50, 0.2f);
    std::vector<float> out((size_t) kFrame * 2), rec((size_t) kFrame * 2);
    p.process(mic.data(), out.data(), kFrame);
    EXPECT(p.recorder().read(rec.data(), kFrame) == 0, "idle until started");

    // The frame adapter delivers each processed frame one call later, so the tap of call k
    // matches the output of call k + 1.
    p.recorder().start();
    double maxDiff = 0.0;
    int total = 0;
    std::vector<float> prev((size_t) kFrame * 2);
    for (int f = 1; f < 50; ++f) {
        p.process(mic.data() + f * kFrame, out.data(), kFrame);
        if (f > 1) {
            for (int i = 0; i < kFrame * 2; ++i) maxDiff = std::max(maxDiff, (double) std::fabs(prev[(size_t) i] - out[(size_t) i]));
        }
        const int got = p.recorder().read(prev.data(), kFrame);
        total += got;
    }
    p.recorder().stop();
    EXPECT(total == 49 * kFrame, fmt("%.0f frames", total));
    EXPECT(maxDiff == 0.0, fmt("diff %.2e", maxDiff));
    EXPECT(p.recorder().overruns() == 0, "no overruns");
}
