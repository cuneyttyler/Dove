package com.example.androidpiano

object AudioEngine {
    init {
        System.loadLibrary("androidpiano")
    }

    external fun nativeStart(): Boolean
    external fun nativeStop()

    external fun nativeLoadInsFd(fd: Int, fileSize: Long): Boolean
    external fun nativeLoadInsPath(path: String): Boolean

    external fun nativePushMidi(status: Int, data1: Int, data2: Int)
    external fun nativeAllNotesOff()

    external fun nativeSetMasterGain(gain: Float)
    external fun nativeSetVelocityCurve(curve: Int)
    external fun nativeSetTranspose(semitones: Int)
    external fun nativeSetInvertSustain(invert: Boolean)
    external fun nativeSetReverbWet(wet: Float)

    external fun nativeGetSampleRate(): Int
    external fun nativeGetFramesPerBurst(): Int
    external fun nativeGetActiveVoiceCount(): Int
    external fun nativeIsAAudio(): Boolean
    external fun nativeIsInsLoaded(): Boolean
    external fun nativeGetInsSamples(): Int
    external fun nativeGetInsLayers(): Int
    external fun nativeIsSustainDown(): Boolean
}
