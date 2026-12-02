#include <jni.h>
#include "DoveEngine.h"

static DoveEngine gEngine;

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_example_androidpiano_AudioEngine_nativeStart(JNIEnv*, jobject) {
    return gEngine.start() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeStop(JNIEnv*, jobject) {
    gEngine.stop();
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativePushMidi(
    JNIEnv*, jobject, jint status, jint data1, jint data2) {
    gEngine.pushMidiEvent(0, static_cast<uint8_t>(status),
                          static_cast<uint8_t>(data1),
                          static_cast<uint8_t>(data2));
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativePushTrackMidi(
    JNIEnv*, jobject, jint trackIdx, jint status, jint data1, jint data2) {
    gEngine.pushMidiEvent(trackIdx, static_cast<uint8_t>(status),
                          static_cast<uint8_t>(data1),
                          static_cast<uint8_t>(data2));
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetPlaying(JNIEnv*, jobject, jboolean play) {
    gEngine.setPlaying(play == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetRecording(JNIEnv*, jobject, jboolean rec) {
    gEngine.setRecording(rec == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetBpm(JNIEnv*, jobject, jfloat bpm) {
    gEngine.setBpm(bpm);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetMetronome(JNIEnv*, jobject, jboolean enabled) {
    gEngine.setMetronome(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetLoop(
    JNIEnv*, jobject, jboolean enabled, jdouble startBeat, jdouble endBeat) {
    gEngine.setLoop(enabled == JNI_TRUE, startBeat, endBeat);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetPlayheadBeat(JNIEnv*, jobject, jdouble beat) {
    gEngine.setPlayheadBeat(beat);
}

JNIEXPORT jdouble JNICALL
Java_com_example_androidpiano_AudioEngine_nativeGetPlayheadBeat(JNIEnv*, jobject) {
    return gEngine.getPlayheadBeat();
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetTrackActive(JNIEnv*, jobject, jint trackIdx, jboolean active) {
    gEngine.setTrackActive(trackIdx, active == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetTrackInstrument(JNIEnv*, jobject, jint trackIdx, jint type) {
    gEngine.setTrackInstrument(trackIdx, static_cast<InstrumentType>(type));
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetTrackVolume(JNIEnv*, jobject, jint trackIdx, jfloat vol) {
    gEngine.setTrackVolume(trackIdx, vol);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetTrackPan(JNIEnv*, jobject, jint trackIdx, jfloat pan) {
    gEngine.setTrackPan(trackIdx, pan);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetTrackMute(JNIEnv*, jobject, jint trackIdx, jboolean mute) {
    gEngine.setTrackMute(trackIdx, mute == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetTrackSolo(JNIEnv*, jobject, jint trackIdx, jboolean solo) {
    gEngine.setTrackSolo(trackIdx, solo == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetTrackArmed(JNIEnv*, jobject, jint trackIdx, jboolean armed) {
    gEngine.setTrackArmed(trackIdx, armed == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetTrackSustainLoop(JNIEnv*, jobject, jint trackIdx, jboolean enabled) {
    gEngine.setTrackSustainLoop(trackIdx, enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetSynthParam(JNIEnv*, jobject, jint trackIdx, jint paramId, jfloat val) {
    gEngine.setSynthParam(trackIdx, paramId, val);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetSamplerAdsr(
    JNIEnv*, jobject, jint trackIdx, jfloat a, jfloat d, jfloat s, jfloat r) {
    gEngine.setSamplerAdsr(trackIdx, a, d, s, r);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetSynthFxSlot(
    JNIEnv*, jobject, jint trackIdx, jint slotIdx, jint fxType, jboolean enabled) {
    gEngine.setSynthFxSlot(trackIdx, slotIdx, static_cast<FxType>(fxType), enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetSynthFxParam(
    JNIEnv*, jobject, jint trackIdx, jint slotIdx, jint paramId, jfloat val) {
    gEngine.setSynthFxParam(trackIdx, slotIdx, paramId, val);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetFxSlot(
    JNIEnv*, jobject, jint trackIdx, jint slotIdx, jint fxType, jboolean enabled) {
    gEngine.setFxSlot(trackIdx, slotIdx, static_cast<FxType>(fxType), enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetFxParam(
    JNIEnv*, jobject, jint trackIdx, jint slotIdx, jint paramId, jfloat val) {
    gEngine.setFxParam(trackIdx, slotIdx, paramId, val);
}

JNIEXPORT jfloat JNICALL
Java_com_example_androidpiano_AudioEngine_nativeGetFxGainReduction(JNIEnv*, jobject, jint trackIdx, jint slotIdx) {
    return gEngine.getFxGainReduction(trackIdx, slotIdx);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetMasterVolume(JNIEnv*, jobject, jfloat vol) {
    gEngine.setMasterVolume(vol);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetMasterPan(JNIEnv*, jobject, jfloat pan) {
    gEngine.setMasterPan(pan);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetMasterFxSlot(
    JNIEnv*, jobject, jint slotIdx, jint fxType, jboolean enabled) {
    gEngine.setMasterFxSlot(slotIdx, static_cast<FxType>(fxType), enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetMasterFxParam(
    JNIEnv*, jobject, jint slotIdx, jint paramId, jfloat val) {
    gEngine.setMasterFxParam(slotIdx, paramId, val);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeClearTrackEvents(JNIEnv*, jobject, jint trackIdx) {
    gEngine.clearTrackEvents(trackIdx);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeAddTrackEvent(
    JNIEnv*, jobject, jint trackIdx, jdouble beat, jint status, jint d1, jint d2) {
    gEngine.addTrackEvent(trackIdx, beat, static_cast<uint8_t>(status),
                          static_cast<uint8_t>(d1), static_cast<uint8_t>(d2));
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeClearTrackAutomation(JNIEnv*, jobject, jint trackIdx) {
    gEngine.clearTrackAutomation(trackIdx);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeAddTrackAutomation(
    JNIEnv*, jobject, jint trackIdx, jdouble beat, jint paramId, jfloat val) {
    gEngine.addTrackAutomation(trackIdx, beat, paramId, val);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeClearTrackSamples(JNIEnv*, jobject, jint trackIdx) {
    gEngine.clearTrackSamples(trackIdx);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeAddTrackSampleRegion(
    JNIEnv* env, jobject, jint trackIdx,
    jint rootNote, jint lowNote, jint highNote,
    jint lowVel, jint highVel, jint sampleRate,
    jint channels, jfloatArray pcmData) {

    jsize len = env->GetArrayLength(pcmData);
    jfloat* ptr = env->GetFloatArrayElements(pcmData, nullptr);
    if (ptr) {
        size_t numFrames = static_cast<size_t>(len) / static_cast<size_t>(channels);
        gEngine.addTrackSampleRegion(trackIdx, rootNote, lowNote, highNote, lowVel, highVel,
                                     sampleRate, channels, ptr, numFrames);
        env->ReleaseFloatArrayElements(pcmData, ptr, JNI_ABORT);
    }
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeClearSamples(JNIEnv*, jobject) {
    gEngine.clearTrackSamples(0);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeAddSampleRegion(
    JNIEnv* env, jobject,
    jint rootNote, jint lowNote, jint highNote,
    jint lowVel, jint highVel, jint sampleRate,
    jint channels, jfloatArray pcmData) {
    Java_com_example_androidpiano_AudioEngine_nativeAddTrackSampleRegion(
        env, nullptr, 0, rootNote, lowNote, highNote, lowVel, highVel, sampleRate, channels, pcmData);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetPadSample(
    JNIEnv* env, jobject, jint trackIdx, jint padIdx,
    jint sampleRate, jint channels, jfloatArray pcmData) {

    jsize len = env->GetArrayLength(pcmData);
    jfloat* ptr = env->GetFloatArrayElements(pcmData, nullptr);
    if (ptr) {
        size_t numFrames = static_cast<size_t>(len) / static_cast<size_t>(channels);
        gEngine.setPadSample(trackIdx, padIdx, sampleRate, channels, ptr, numFrames);
        env->ReleaseFloatArrayElements(pcmData, ptr, JNI_ABORT);
    }
}

JNIEXPORT jint JNICALL
Java_com_example_androidpiano_AudioEngine_nativeGetSampleRate(JNIEnv*, jobject) {
    return gEngine.getSampleRate();
}

JNIEXPORT jint JNICALL
Java_com_example_androidpiano_AudioEngine_nativeGetFramesPerBurst(JNIEnv*, jobject) {
    return gEngine.getFramesPerBurst();
}

JNIEXPORT jint JNICALL
Java_com_example_androidpiano_AudioEngine_nativeGetActiveVoices(JNIEnv*, jobject) {
    return 0;
}

JNIEXPORT jint JNICALL
Java_com_example_androidpiano_AudioEngine_nativeGetExportProgress(JNIEnv*, jobject) {
    return gEngine.getExportProgress();
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeRenderOffline(
    JNIEnv* env, jobject, jfloatArray outStereo, jint numFrames, jint sampleRate) {
    jfloat* ptr = env->GetFloatArrayElements(outStereo, nullptr);
    if (ptr) {
        gEngine.renderOffline(ptr, numFrames, sampleRate);
        env->ReleaseFloatArrayElements(outStereo, ptr, 0);
    }
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeRenderOfflineEx(
    JNIEnv* env, jobject, jfloatArray outStereo, jint numFrames, jint sampleRate,
    jdouble startBeat, jint isolatedTrackIdx) {
    jfloat* ptr = env->GetFloatArrayElements(outStereo, nullptr);
    if (ptr) {
        gEngine.renderOffline(ptr, numFrames, sampleRate, startBeat, isolatedTrackIdx);
        env->ReleaseFloatArrayElements(outStereo, ptr, 0);
    }
}

} // extern "C"
