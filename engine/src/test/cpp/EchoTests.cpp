#include <algorithm>
#include "TestHarness.h"
#include "dsp/FeedbackSuppressor.h"
#include "dsp/VocalEcho.h"
#include "engine/LiveProcessor.h"

using namespace av;
using test::fmt;

static constexpr float kSr = 48000.0f;
static constexpr int kFrame = 480;

struct Stereo {
    std::vector<float> l, r;
};

/** Wet signal only. */
static Stereo echoOf(VocalEcho &e, const std::vector<float> &in) {
    Stereo s;
    for (float v : in) {
        float l = 0.0f, r = 0.0f;
        e.process(v, l, r);
        s.l.push_back(l);
        s.r.push_back(r);
    }
    return s;
}

static VocalEcho makeEcho(float mix, float ms, float repeats) {
    VocalEcho e;
    e.prepare(kSr);
    e.setTimeMs(ms);
    e.reset();
    e.setMix(mix);
    e.setRepeats(repeats);
    echoOf(e, std::vector<float>((size_t) kSr / 2, 0.0f));  // let the controls settle
    return e;
}

/** A 50 ms sung syllable followed by silence. */
static std::vector<float> syllable(float seconds) {
    std::vector<float> x((size_t) (seconds * kSr), 0.0f);
    for (int i = 0; i < 2400; ++i) {
        x[(size_t) i] = 0.3f * std::sin(2.0f * (float) M_PI * 800.0f * (float) i / kSr) * std::sin((float) M_PI * (float) i / 2400.0f);
    }
    return x;
}

TEST_CASE(echo_repeats_on_time_alternating_and_decaying) {
    VocalEcho e = makeEcho(0.5f, 300.0f, 0.5f);
    auto s = echoOf(e, syllable(3.0f));
    const int d = (int) (0.300f * kSr);
    float level[5];
    for (int k = 1; k <= 4; ++k) {
        const float l = test::rmsDb(&s.l[(size_t) (k * d)], 2400), r = test::rmsDb(&s.r[(size_t) (k * d)], 2400);
        level[k] = std::max(l, r);
        EXPECT((l > r) == (k % 2 == 1), fmt("repeat %.0f side (l-r %.1f dB)", k, l - r));
        EXPECT(test::rmsDb(&s.l[(size_t) (k * d - 4800)], 2400) < level[k] - 30.0f, fmt("silence before repeat %.0f", k));
        if (k > 1) EXPECT(level[k] < level[k - 1] - 4.0f && level[k] > level[k - 1] - 9.0f, fmt("step %.1f dB", level[k] - level[k - 1]));
    }
    const float dry = test::rmsDb(syllable(0.1f).data(), 2400);
    std::printf("    info: repeats at %.1f / %.1f dB under the voice\n", dry - level[1], dry - level[2]);
    EXPECT(dry - level[1] > 3.0f && dry - level[1] < 12.0f, fmt("first repeat %.1f dB under the voice", dry - level[1]));
}

TEST_CASE(echo_off_is_silent_and_longest_setting_still_dies_out) {
    VocalEcho off = makeEcho(0.0f, 300.0f, 0.5f);
    auto quiet = echoOf(off, syllable(1.0f));
    EXPECT(test::rmsDb(quiet.l.data(), (int) quiet.l.size()) < -80.0f, "no wet signal when off");

    VocalEcho e = makeEcho(1.0f, 300.0f, 5.0f);  // out of range on purpose
    auto s = echoOf(e, syllable(12.0f));
    EXPECT(test::rmsDb(&s.l[(size_t) kSr * 11], (int) kSr) < -70.0f, "tail decays");
}

TEST_CASE(echo_steps_back_while_singing) {
    // The same repeat is louder in a pause than under a held voice.
    VocalEcho a = makeEcho(0.5f, 300.0f, 0.0f), b = makeEcho(0.5f, 300.0f, 0.0f);
    auto phrase = test::sine(800.0f, kSr, (int) kSr, 0.2f);
    auto paused = phrase, held = phrase;
    held.insert(held.end(), phrase.begin(), phrase.end());
    paused.insert(paused.end(), (size_t) kSr, 0.0f);
    auto sp = echoOf(a, paused), sh = echoOf(b, held);
    const size_t at = (size_t) (kSr * 1.2f);
    const float gain = test::rmsDb(&sp.l[at], 2400) - test::rmsDb(&sh.l[at], 2400);
    EXPECT(gain > 1.0f, fmt("%.1f dB louder in the pause", gain));
}

TEST_CASE(echo_time_and_mix_changes_do_not_click) {
    VocalEcho e = makeEcho(0.5f, 300.0f, 0.4f);
    const float f = 300.0f, amp = 0.3f;
    std::vector<float> wet;
    test::AllocationScope scope;
    long allocations = 0;
    for (int i = 0; i < (int) kSr * 4; ++i) {
        if (i % 4800 == 0) {
            e.setTimeMs(150.0f + (float) ((i / 4800) % 7) * 61.0f);
            e.setMix((i / 4800) % 3 * 0.4f);
        }
        float l = 0.0f, r = 0.0f;
        e.process(amp * std::sin(2.0f * (float) M_PI * f * (float) i / kSr), l, r);
        if (i == 0) allocations = scope.count();
        wet.push_back(l);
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
