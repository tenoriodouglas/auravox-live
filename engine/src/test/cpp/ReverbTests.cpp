#include <algorithm>
#include "TestHarness.h"
#include "dsp/FeedbackSuppressor.h"
#include "dsp/Reverb.h"
#include "engine/LiveProcessor.h"

using namespace av;
using test::fmt;

static constexpr float kSr = 48000.0f;
static constexpr int kFrame = 480;

/** Mono sum of the wet signal only, as a single Bluetooth speaker plays it. */
static std::vector<float> wetOf(Reverb &rev, const std::vector<float> &in) {
    std::vector<float> out;
    for (float v : in) {
        float l = 0.0f, r = 0.0f;
        rev.process(v, l, r);
        out.push_back(0.5f * (l + r));
    }
    return out;
}

static Reverb makeReverb(float mix, float decay) {
    Reverb r;
    r.prepare(kSr);
    r.setDecay(decay);
    r.reset();
    r.setMix(mix);
    wetOf(r, std::vector<float>((size_t) kSr / 2, 0.0f));  // let the controls settle
    return r;
}

TEST_CASE(reverb_tail_lasts_what_was_asked) {
    for (float t60 : {0.8f, 1.8f, 3.5f}) {
        Reverb r = makeReverb(1.0f, t60);
        auto burst = test::noise((int) kSr / 4, 0.2f, 7);
        burst.resize((size_t) (kSr * (t60 + 1.0f)), 0.0f);
        auto wet = wetOf(r, burst);
        // Slope between 0.1 T60 and 0.6 T60 after the burst, in the mids where a voice lives.
        Biquad band;
        band.lowPass(kSr, 1500.0f, 0.707f);
        for (auto &v : wet) v = band.process(v);
        const int start = (int) (kSr * 0.3f), win = (int) (kSr * 0.05f);
        const int a = start + (int) (0.1f * t60 * kSr), b = start + (int) (0.6f * t60 * kSr);
        const float drop = test::rmsDb(&wet[(size_t) a], win) - test::rmsDb(&wet[(size_t) b], win);
        const float measured = 60.0f * 0.5f * t60 / drop;
        std::printf("    info: decay asked %.1f s, measured %.2f s\n", t60, measured);
        EXPECT(measured > t60 * 0.7f && measured < t60 * 1.25f, fmt("%.2f s for %.1f s", measured, t60));
    }
}

TEST_CASE(reverb_level_does_not_depend_on_decay) {
    auto voice = test::sungVowel(220.0f, kSr, (int) kSr * 6, 0.15f);
    float lo = 100.0f, hi = -100.0f;
    for (float t60 : {0.8f, 1.8f, 3.5f}) {
        Reverb r = makeReverb(1.0f, t60);
        auto wet = wetOf(r, voice);
        const float rel = test::rmsDb(&wet[(size_t) kSr * 4], (int) kSr * 2) - test::rmsDb(&voice[(size_t) kSr * 4], (int) kSr * 2);
        std::printf("    info: wet at full mix %.1f dB relative to the voice (%.1f s)\n", rel, t60);
        lo = std::min(lo, rel);
        hi = std::max(hi, rel);
    }
    EXPECT(hi - lo < 4.0f, fmt("spread %.1f dB", hi - lo));
    EXPECT(lo > -7.0f && hi < 2.0f, fmt("%.1f..%.1f dB", lo, hi));
}

/** Separate echoes make a spiky tail; a smooth room is as dense as noise (kurtosis 3). */
TEST_CASE(reverb_tail_is_smooth_not_a_series_of_echoes) {
    Reverb r = makeReverb(1.0f, 1.8f);
    std::vector<float> click((size_t) kSr, 0.0f);
    click[0] = 1.0f;
    auto wet = wetOf(r, click);
    double m2 = 0.0, m4 = 0.0;
    const int from = (int) (0.15f * kSr), n = (int) (0.05f * kSr);
    for (int i = from; i < from + n; ++i) {
        const double v = wet[(size_t) i] * wet[(size_t) i];
        m2 += v / n;
        m4 += v * v / n;
    }
    const double kurtosis = m4 / (m2 * m2);
    EXPECT(kurtosis < 4.5, fmt("kurtosis %.1f", kurtosis));
}

TEST_CASE(reverb_off_is_silent_and_controls_do_not_click) {
    Reverb off = makeReverb(0.0f, 1.8f);
    auto quiet = wetOf(off, test::sungVowel(220.0f, kSr, (int) kSr, 0.2f));
    EXPECT(test::rmsDb(quiet.data(), (int) quiet.size()) < -80.0f, "no wet signal when off");

    Reverb r = makeReverb(0.5f, 1.8f);
    const float f = 300.0f, amp = 0.3f;
    std::vector<float> wet((size_t) kSr * 4);
    long allocations;
    {
        test::AllocationScope scope;
        for (int i = 0; i < (int) wet.size(); ++i) {
            if (i % 4800 == 0) {
                r.setDecay(0.6f + (float) ((i / 4800) % 5) * 0.9f);
                r.setMix((float) ((i / 4800) % 3) * 0.4f);
            }
            float l = 0.0f, right = 0.0f;
            r.process(amp * std::sin(2.0f * (float) M_PI * f * (float) i / kSr), l, right);
            wet[(size_t) i] = l;
        }
        allocations = scope.count();
    }
    const double w = 2.0 * M_PI * f / kSr;
    double worst = 0.0;
    for (size_t i = 24002; i < wet.size(); ++i) worst = std::max(worst, std::fabs((double) wet[i] - 2.0 * wet[i - 1] + wet[i - 2]));
    EXPECT(worst < 4.0 * amp * w * w, fmt("largest bend %.5f vs tone %.5f", worst, amp * w * w));
    EXPECT(allocations == 0, "no allocations");
}

TEST_CASE(loud_held_notes_are_not_taken_for_feedback) {
    for (float f0 : {220.0f, 440.0f, 660.0f}) {
        for (float amp : {0.12f, 0.35f, 0.6f, 0.9f}) {
            FeedbackSuppressor fs;
            fs.prepare(kSr);
            std::vector<float> x((size_t) kSr * 5);
            double phase = 0.0;
            for (size_t i = 0; i < x.size(); ++i) {
                phase += 2.0 * M_PI * f0 * (1.0 + 0.0015 * std::sin(2.0 * M_PI * 5.0 * (double) i / kSr)) / kSr;
                for (int h = 1; h <= 6; ++h) x[i] += amp * (float) std::sin(phase * h) / ((float) h * std::sqrt((float) h));
            }
            for (size_t i = 0; i + kFrame <= x.size(); i += kFrame) fs.process(&x[i], kFrame);
            EXPECT(fs.eventCount() == 0, fmt("%.0f Hz at %.2f", f0, amp));
        }
    }
}

TEST_CASE(default_chain_keeps_the_body_of_low_voices) {
    auto level = [](float freq) {
        LiveProcessor p;
        p.prepare((int) kSr, 1024, createEchoCanceller());
        p.params().set(kAntiFeedback, 0.0f);
        auto x = test::sine(freq, kSr, (int) kSr * 2, 0.02f);
        std::vector<float> out((size_t) kFrame * 2), all;
        for (size_t f = 0; f + kFrame <= x.size(); f += kFrame) {
            p.process(&x[f], out.data(), kFrame);
            for (int i = 0; i < kFrame; ++i) all.push_back(out[(size_t) i * 2]);
        }
        return 20.0f * std::log10(test::toneAmplitude(&all[(size_t) kSr], (int) kSr, freq, kSr) / 0.02f);
    };
    const float mid = level(1000.0f), low = level(100.0f);
    EXPECT(low > mid - 1.0f, fmt("100 Hz %.1f dB below the mids", mid - low));
}
