#include "TestHarness.h"
#include "dsp/Biquad.h"
#include "dsp/FeedbackDetector.h"
#include "dsp/FeedbackSuppressor.h"

using namespace av;
using test::fmt;

static constexpr float kSr = 48000.0f;
static constexpr int kBlock = 480;

TEST_CASE(detector_flags_growing_tone_quickly_and_precisely) {
    FeedbackDetector det;
    det.prepare(kSr);
    det.setSensitivity(0.5f);
    auto bed = test::noise(96000, 0.003f, 11);

    // Howl at 2730 Hz rising 30 dB/s from -50 dBFS.
    float found = -1.0f;
    int foundAt = -1;
    std::vector<float> block(kBlock);
    for (int b = 0; b < 96000 / kBlock && found < 0.0f; ++b) {
        for (int i = 0; i < kBlock; ++i) {
            const int n = b * kBlock + i;
            const float amp = dbToLin(-50.0f + 30.0f * n / kSr);
            block[(size_t) i] = bed[(size_t) n] + amp * std::sin(2.0f * (float) M_PI * 2730.0f * n / kSr);
        }
        if (det.push(block.data(), kBlock) > 0) {
            found = det.detections()[0].freqHz;
            foundAt = b * kBlock;
        }
    }
    EXPECT(found > 0.0f, "howl detected");
    EXPECT(std::fabs(found - 2730.0f) < 2730.0f * 0.005f, fmt("frequency %.1f Hz", found));
    EXPECT(foundAt >= 0 && foundAt < (int) (0.6f * kSr), fmt("after %.0f ms", foundAt * 1000.0 / kSr));
}

TEST_CASE(detector_ignores_sung_vowels) {
    FeedbackDetector det;
    det.prepare(kSr);
    det.setSensitivity(0.5f);
    int detections = 0;
    const float notes[] = {196.0f, 261.6f, 329.6f, 440.0f};
    for (float f0 : notes) {
        auto v = test::sungVowel(f0, kSr, 96000, 0.25f);
        for (int b = 0; b < 96000 / kBlock; ++b) detections += det.push(v.data() + b * kBlock, kBlock);
    }
    EXPECT(detections == 0, fmt("false positives %.0f", detections));
}

TEST_CASE(detector_ignores_broadband_music_like_noise) {
    FeedbackDetector det;
    det.prepare(kSr);
    det.setSensitivity(1.0f);  // most aggressive setting
    auto x = test::noise(144000, 0.1f, 5);
    // Amplitude-modulated noise bursts, like drums/consonants.
    for (size_t i = 0; i < x.size(); ++i) x[i] *= 0.5f + 0.5f * std::sin(2.0f * (float) M_PI * 3.0f * i / kSr);
    int detections = 0;
    for (int b = 0; b < 144000 / kBlock; ++b) detections += det.push(x.data() + b * kBlock, kBlock);
    EXPECT(detections == 0, fmt("false positives %.0f", detections));
}

/**
 * Closed acoustic loop: speaker -> resonant room/mic path -> processing -> speaker,
 * with loop gain above 1 at the resonance. Without the suppressor it howls into
 * saturation; with it the loop must settle far below that.
 */
static float runLoop(bool suppress, int &notches, float &howlHz) {
    FeedbackSuppressor fs;
    fs.prepare(kSr);
    fs.setEnabled(suppress);
    fs.setSensitivity(0.6f);

    Biquad room;
    room.peaking(kSr, 2000.0f, 8.0f, 9.0f);  // resonance that makes the loop unstable
    const int delay = 960;  // 20 ms, >= block size; 2 kHz stays in phase (40 cycles)
    std::vector<float> loopBuf((size_t) delay, 0.0f);
    int loopPos = 0;
    const float gain = 0.42f;  // ~1.18 loop gain at 2 kHz, < 1 away from the resonance

    auto voice = test::sungVowel(220.0f, kSr, (int) (kSr * 6), 0.05f);
    auto bed = test::noise((int) (kSr * 6), 0.001f, 9);
    std::vector<float> block(kBlock);
    const int blocks = (int) (kSr * 6) / kBlock;
    double tailEnergy = 0.0;
    int tailCount = 0;
    for (int b = 0; b < blocks; ++b) {
        for (int i = 0; i < kBlock; ++i) {
            const int n = b * kBlock + i;
            const float fed = room.process(loopBuf[(size_t) ((loopPos + i) % delay)] * gain);
            block[(size_t) i] = voice[(size_t) n] + bed[(size_t) n] + fed;
        }
        fs.process(block.data(), kBlock);
        for (int i = 0; i < kBlock; ++i) {
            const float y = std::tanh(block[(size_t) i]);  // speaker/limiter saturation
            loopBuf[(size_t) loopPos] = y;
            loopPos = (loopPos + 1) % delay;
            if (b >= blocks - 100) { tailEnergy += (double) y * y; ++tailCount; }
        }
    }
    notches = fs.activeNotches();
    howlHz = fs.lastFrequencyHz();
    return 10.0f * std::log10((float) (tailEnergy / tailCount) + 1e-12f);
}

TEST_CASE(suppressor_stabilises_closed_loop) {
    int notchesOff = 0, notchesOn = 0;
    float hzOff = 0.0f, hzOn = 0.0f;
    const float off = runLoop(false, notchesOff, hzOff);
    const float on = runLoop(true, notchesOn, hzOn);
    std::printf("    info: loop %.1f dBFS unprotected, %.1f dBFS with %d notch(es) at %.0f Hz\n", off, on, notchesOn, hzOn);
    EXPECT(off > -6.0f, fmt("unprotected loop howls at %.1f dBFS", off));
    EXPECT(on < off - 20.0f, fmt("protected %.1f dB vs %.1f dB", on, off));
    EXPECT(notchesOn >= 1 && notchesOn <= NotchBank::kSlots, fmt("%.0f notches", notchesOn));
    EXPECT(std::fabs(hzOn - 2000.0f) < 60.0f, fmt("notched at %.1f Hz", hzOn));
}

TEST_CASE(suppressor_disabled_is_bit_transparent) {
    FeedbackSuppressor fs;
    fs.prepare(kSr);
    fs.setEnabled(false);
    auto x = test::noise(kBlock, 0.3f);
    auto y = x;
    fs.process(y.data(), kBlock);
    EXPECT(x == y, "untouched");
}
