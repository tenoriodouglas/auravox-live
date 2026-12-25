package com.auravox.live.engine

/** Engine parameter ids. Must match core/LiveParams.h (enforced by NativeContractTest). */
object LiveParam {
    const val VOICE_GAIN_DB = 0
    const val MUSIC_GAIN_DB = 1
    const val DUCK_DEPTH_DB = 2
    const val DUCK_ATTACK_MS = 3
    const val DUCK_RELEASE_MS = 4
    const val ANTI_FEEDBACK = 5
    const val FEEDBACK_SENSITIVITY = 6
    const val EQ_LOW_DB = 7
    const val EQ_MID_DB = 8
    const val EQ_HIGH_DB = 9
    const val REVERB_MIX = 10
    const val GATE_THRESHOLD_DB = 11
    const val COMP_THRESHOLD_DB = 12
    const val COMP_RATIO = 13
    const val ECHO_CANCEL = 14
    const val MIC_MUTED = 15
    const val MASTER_GAIN_DB = 16
    const val LIMITER_CEILING_DB = 17
    const val TUNE_AMOUNT = 18
    const val TUNE_KEY = 19
    const val TUNE_SCALE = 20
    const val TUNE_SPEED_MS = 21
    const val VOICE_BODY = 22
    const val DOUBLER = 23
    const val NOISE_REDUCTION = 24
}
