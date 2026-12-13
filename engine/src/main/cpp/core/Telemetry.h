#pragma once

namespace av {

/** Slots of the telemetry snapshot shared with Telemetry.kt (checked by a unit test). */
enum TelemetrySlot {
    kTelMicPeakDb = 0,
    kTelMicRmsDb = 1,
    kTelOutputPeakDb = 2,
    kTelDuckGainDb = 3,
    kTelVoiceActive = 4,
    kTelGateOpen = 5,
    kTelCompGainReductionDb = 6,
    kTelLimiterGainDb = 7,
    kTelFeedbackNotches = 8,
    kTelFeedbackLastHz = 9,
    kTelFeedbackEvents = 10,
    kTelEchoDelayMs = 11,
    kTelEchoErleDb = 12,
    kTelEchoBackend = 13,
    kTelEstimatedLatencyMs = 14,
    kTelInputLatencyMs = 15,
    kTelOutputLatencyMs = 16,
    kTelXruns = 17,
    kTelRestarts = 18,
    kTelSampleRate = 19,
    kTelMusicPositionMs = 20,
    kTelMusicDurationMs = 21,
    kTelMusicPlaying = 22,
    kTelMusicFinished = 23,
    kTelMusicUnderruns = 24,
    kTelRunning = 25,
    kTelExclusiveOutput = 26,
    kTelLowLatencyInput = 27,
    kTelCount = 28
};

}  // namespace av
