#include <jni.h>

#include <chrono>
#include <thread>

#include "../core/Telemetry.h"
#include "../engine/LiveEngine.h"

using av::LiveEngine;

namespace {

/**
 * Process-lifetime engine. Never destroyed: Oboe's disconnect handler restarts it from
 * a detached thread, which must never outlive its target.
 */
LiveEngine &engine() {
    static auto *instance = new LiveEngine();
    return *instance;
}

}  // namespace

#define JNI_FN(name) Java_com_auravox_live_engine_NativeBridge_##name

extern "C" {

JNIEXPORT jboolean JNICALL JNI_FN(nativeStart)(JNIEnv *, jobject, jint inputDeviceId) {
    return engine().start(inputDeviceId);
}

JNIEXPORT void JNICALL JNI_FN(nativeStop)(JNIEnv *, jobject) { engine().stop(); }

JNIEXPORT jboolean JNICALL JNI_FN(nativeRestart)(JNIEnv *, jobject) { return engine().restart(); }

JNIEXPORT jboolean JNICALL JNI_FN(nativeIsRunning)(JNIEnv *, jobject) { return engine().isRunning(); }

JNIEXPORT void JNICALL JNI_FN(nativeSetParam)(JNIEnv *, jobject, jint id, jfloat value) {
    engine().processor().params().set(id, value);
}

JNIEXPORT jint JNICALL JNI_FN(nativeEchoBackend)(JNIEnv *, jobject) {
    return av::compiledEchoBackend();
}

JNIEXPORT void JNICALL JNI_FN(nativeSnapshot)(JNIEnv *env, jobject, jfloatArray out) {
    if (env->GetArrayLength(out) < av::kTelCount) return;
    auto &e = engine();
    auto &p = e.processor();
    const auto &m = p.meters();
    const auto &music = p.music();
    const auto r = std::memory_order_relaxed;

    jfloat v[av::kTelCount];
    v[av::kTelMicPeakDb] = m.micPeakDb.load(r);
    v[av::kTelMicRmsDb] = m.micRmsDb.load(r);
    v[av::kTelOutputPeakDb] = m.outputPeakDb.load(r);
    v[av::kTelDuckGainDb] = m.duckGainDb.load(r);
    v[av::kTelVoiceActive] = m.voiceActive.load(r) ? 1.0f : 0.0f;
    v[av::kTelGateOpen] = m.gateOpen.load(r) ? 1.0f : 0.0f;
    v[av::kTelCompGainReductionDb] = m.compGainReductionDb.load(r);
    v[av::kTelLimiterGainDb] = m.limiterGainDb.load(r);
    v[av::kTelFeedbackNotches] = (float) p.feedback().activeNotches();
    v[av::kTelFeedbackLastHz] = p.feedback().lastFrequencyHz();
    v[av::kTelFeedbackEvents] = (float) p.feedback().eventCount();
    v[av::kTelEchoDelayMs] = m.echoDelayMs.load(r);
    v[av::kTelEchoErleDb] = m.echoErleDb.load(r);
    v[av::kTelEchoBackend] = (float) p.echoBackend();
    v[av::kTelEstimatedLatencyMs] = e.estimatedLatencyMs();
    v[av::kTelInputLatencyMs] = e.inputLatencyMs();
    v[av::kTelOutputLatencyMs] = e.outputLatencyMs();
    v[av::kTelXruns] = (float) e.xrunCount();
    v[av::kTelRestarts] = (float) e.restartCount();
    v[av::kTelSampleRate] = (float) e.sampleRate();
    v[av::kTelMusicPositionMs] = (float) music.positionMs();
    v[av::kTelMusicDurationMs] = (float) music.durationMs();
    v[av::kTelMusicPlaying] = music.playing() ? 1.0f : 0.0f;
    v[av::kTelMusicFinished] = music.finished() ? 1.0f : 0.0f;
    v[av::kTelMusicUnderruns] = (float) music.underruns();
    v[av::kTelRunning] = e.isRunning() ? 1.0f : 0.0f;
    v[av::kTelExclusiveOutput] = e.exclusiveOutput() ? 1.0f : 0.0f;
    v[av::kTelLowLatencyInput] = e.lowLatencyInput() ? 1.0f : 0.0f;
    v[av::kTelPitchHz] = m.pitchHz.load(r);
    v[av::kTelPitchNote] = (float) m.pitchNote.load(r);
    v[av::kTelPitchCents] = m.pitchCents.load(r);
    v[av::kTelTuneCorrection] = m.tuneCorrection.load(r);
    v[av::kTelCalibration] = m.calibration.load(r);
    v[av::kTelPinnedNotches] = (float) p.feedback().pinnedNotches();
    v[av::kTelRecording] = p.recorder().enabled() ? 1.0f : 0.0f;
    v[av::kTelRecordOverruns] = (float) p.recorder().overruns();
    v[av::kTelInputDeviceId] = (float) e.inputDeviceId();
    v[av::kTelDeEssDb] = m.deEssDb.load(r);
    env->SetFloatArrayRegion(out, 0, av::kTelCount, v);
}

// ---- room calibration ----

JNIEXPORT void JNICALL JNI_FN(nativeCalibrate)(JNIEnv *, jobject, jboolean start) {
    engine().processor().requestCalibration(start);
}

JNIEXPORT void JNICALL JNI_FN(nativeClearCalibration)(JNIEnv *, jobject) {
    engine().processor().requestClearCalibration();
}

// ---- recorder ----

JNIEXPORT jboolean JNICALL JNI_FN(nativeRecordStart)(JNIEnv *, jobject) {
    auto &e = engine();
    if (!e.isPrepared()) return JNI_FALSE;
    e.processor().recorder().start();
    return JNI_TRUE;
}

JNIEXPORT void JNICALL JNI_FN(nativeRecordStop)(JNIEnv *, jobject) {
    auto &e = engine();
    if (e.isPrepared()) e.processor().recorder().stop();
}

/** Pops up to maxFrames interleaved stereo frames; returns frames copied. */
JNIEXPORT jint JNICALL JNI_FN(nativeRecordRead)(JNIEnv *env, jobject, jfloatArray data, jint maxFrames) {
    auto &e = engine();
    if (!e.isPrepared()) return 0;
    const jsize len = env->GetArrayLength(data);
    if (maxFrames <= 0 || maxFrames * 2 > len) return 0;
    auto *ptr = static_cast<jfloat *>(env->GetPrimitiveArrayCritical(data, nullptr));
    if (!ptr) return 0;
    const int got = e.processor().recorder().read(ptr, maxFrames);
    env->ReleasePrimitiveArrayCritical(data, ptr, 0);
    return got;
}

// ---- music player ----

JNIEXPORT jboolean JNICALL JNI_FN(nativeMusicFlush)(JNIEnv *, jobject) {
    auto &e = engine();
    auto &music = e.processor().music();
    if (!e.isRunning()) {
        music.flushOffline();
        return JNI_TRUE;
    }
    music.requestFlush();
    for (int i = 0; i < 50 && music.flushPending(); ++i) {
        std::this_thread::sleep_for(std::chrono::milliseconds(4));
    }
    if (music.flushPending() && !e.isRunning()) music.flushOffline();
    return music.flushPending() ? JNI_FALSE : JNI_TRUE;
}

JNIEXPORT void JNICALL JNI_FN(nativeMusicSetSource)(JNIEnv *, jobject, jint rate, jlong frames) {
    engine().processor().music().setSource(rate, frames);
}

JNIEXPORT jint JNICALL JNI_FN(nativeMusicPush)(JNIEnv *env, jobject, jfloatArray data, jint frames) {
    auto &e = engine();
    if (!e.isPrepared()) return 0;
    const jsize len = env->GetArrayLength(data);
    if (frames <= 0 || frames * 2 > len) return 0;
    auto *ptr = static_cast<jfloat *>(env->GetPrimitiveArrayCritical(data, nullptr));
    if (!ptr) return 0;
    const int pushed = e.processor().music().push(ptr, frames);
    env->ReleasePrimitiveArrayCritical(data, ptr, JNI_ABORT);
    return pushed;
}

JNIEXPORT jint JNICALL JNI_FN(nativeMusicBuffered)(JNIEnv *, jobject) {
    auto &e = engine();
    return e.isPrepared() ? e.processor().music().buffered() : 0;
}

JNIEXPORT jlong JNICALL JNI_FN(nativeMusicConsumed)(JNIEnv *, jobject) {
    return (jlong) engine().processor().music().consumedFrames();
}

JNIEXPORT jint JNICALL JNI_FN(nativeMusicSpace)(JNIEnv *, jobject) {
    auto &e = engine();
    return e.isPrepared() ? e.processor().music().space() : 0;
}

JNIEXPORT void JNICALL JNI_FN(nativeMusicSetPlaying)(JNIEnv *, jobject, jboolean playing) {
    engine().processor().music().setPlaying(playing);
}

JNIEXPORT void JNICALL JNI_FN(nativeMusicSetEndOfStream)(JNIEnv *, jobject, jboolean eos) {
    engine().processor().music().setEndOfStream(eos);
}

JNIEXPORT void JNICALL JNI_FN(nativeMusicSetPosition)(JNIEnv *, jobject, jlong frame) {
    engine().processor().music().setPositionFrames(frame);
}

}  // extern "C"
