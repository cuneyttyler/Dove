#include <jni.h>
#include "PianoEngine.h"

namespace {
PianoEngine gEngine;
}

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_example_androidpiano_AudioEngine_nativeStart(JNIEnv*, jobject) {
    return gEngine.start() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeStop(JNIEnv*, jobject) {
    gEngine.stop();
}

JNIEXPORT jboolean JNICALL
Java_com_example_androidpiano_AudioEngine_nativeLoadInsFd(JNIEnv*, jobject, jint fd, jlong fileSize) {
    return gEngine.loadInsFromFd(fd, fileSize) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_example_androidpiano_AudioEngine_nativeLoadInsPath(JNIEnv* env, jobject, jstring path) {
    if (!path) return JNI_FALSE;
    const char* cPath = env->GetStringUTFChars(path, nullptr);
    bool ok = gEngine.loadInsFromPath(cPath);
    env->ReleaseStringUTFChars(path, cPath);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativePushMidi(JNIEnv*, jobject, jint status, jint data1, jint data2) {
    gEngine.pushMidiEvent(
        static_cast<uint8_t>(status & 0xFF),
        static_cast<uint8_t>(data1 & 0x7F),
        static_cast<uint8_t>(data2 & 0x7F)
    );
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeAllNotesOff(JNIEnv*, jobject) {
    gEngine.allNotesOff();
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetMasterGain(JNIEnv*, jobject, jfloat gain) {
    gEngine.setMasterGain(gain);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetVelocityCurve(JNIEnv*, jobject, jint curve) {
    gEngine.setVelocityCurve(curve);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetTranspose(JNIEnv*, jobject, jint semitones) {
    gEngine.setTranspose(semitones);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetInvertSustain(JNIEnv*, jobject, jboolean invert) {
    gEngine.setInvertSustain(invert == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_example_androidpiano_AudioEngine_nativeSetReverbWet(JNIEnv*, jobject, jfloat wet) {
    gEngine.setReverbWet(wet);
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
Java_com_example_androidpiano_AudioEngine_nativeGetActiveVoiceCount(JNIEnv*, jobject) {
    return gEngine.getActiveVoiceCount();
}

JNIEXPORT jboolean JNICALL
Java_com_example_androidpiano_AudioEngine_nativeIsAAudio(JNIEnv*, jobject) {
    return gEngine.isAAudio() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_example_androidpiano_AudioEngine_nativeIsInsLoaded(JNIEnv*, jobject) {
    return gEngine.isInsLoaded() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_example_androidpiano_AudioEngine_nativeGetInsSamples(JNIEnv*, jobject) {
    return gEngine.getInsActiveSamples();
}

JNIEXPORT jint JNICALL
Java_com_example_androidpiano_AudioEngine_nativeGetInsLayers(JNIEnv*, jobject) {
    return gEngine.getInsLayersPerKey();
}

JNIEXPORT jboolean JNICALL
Java_com_example_androidpiano_AudioEngine_nativeIsSustainDown(JNIEnv*, jobject) {
    return gEngine.isSustainDown() ? JNI_TRUE : JNI_FALSE;
}

} // extern "C"
