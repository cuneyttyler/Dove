package com.example.androidpiano

object AudioEngine {
    init {
        System.loadLibrary("androidpiano")
    }

    external fun nativeStart(): Boolean
    external fun nativeStop()
    external fun nativePushMidi(status: Int, data1: Int, data2: Int)
    external fun nativePushTrackMidi(trackIdx: Int, status: Int, data1: Int, data2: Int)

    external fun nativeSetPlaying(play: Boolean)
    external fun nativeSetRecording(rec: Boolean)
    external fun nativeSetBpm(bpm: Float)
    external fun nativeSetMetronome(enabled: Boolean)
    external fun nativeSetLoop(enabled: Boolean, startBeat: Double, endBeat: Double)
    external fun nativeSetPlayheadBeat(beat: Double)
    external fun nativeGetPlayheadBeat(): Double

    external fun nativeSetTrackActive(trackIdx: Int, active: Boolean)
    external fun nativeSetTrackInstrument(trackIdx: Int, type: Int)
    external fun nativeSetTrackVolume(trackIdx: Int, vol: Float)
    external fun nativeSetTrackPan(trackIdx: Int, pan: Float)
    external fun nativeSetTrackMute(trackIdx: Int, mute: Boolean)
    external fun nativeSetTrackSolo(trackIdx: Int, solo: Boolean)
    external fun nativeSetTrackArmed(trackIdx: Int, armed: Boolean)
    external fun nativeSetTrackSustainLoop(trackIdx: Int, enabled: Boolean)

    external fun nativeSetSynthParam(trackIdx: Int, paramId: Int, value: Float)
    external fun nativeSetSamplerAdsr(trackIdx: Int, a: Float, d: Float, s: Float, r: Float)
    external fun nativeSetSynthFxSlot(trackIdx: Int, slotIdx: Int, fxType: Int, enabled: Boolean)
    external fun nativeSetSynthFxParam(trackIdx: Int, slotIdx: Int, paramId: Int, value: Float)

    external fun nativeSetFxSlot(trackIdx: Int, slotIdx: Int, fxType: Int, enabled: Boolean)
    external fun nativeSetFxParam(trackIdx: Int, slotIdx: Int, paramId: Int, value: Float)
    external fun nativeGetFxGainReduction(trackIdx: Int, slotIdx: Int): Float

    external fun nativeSetMasterVolume(vol: Float)
    external fun nativeSetMasterPan(pan: Float)
    external fun nativeSetMasterFxSlot(slotIdx: Int, fxType: Int, enabled: Boolean)
    external fun nativeSetMasterFxParam(slotIdx: Int, paramId: Int, value: Float)

    external fun nativeClearTrackEvents(trackIdx: Int)
    external fun nativeAddTrackEvent(trackIdx: Int, beat: Double, status: Int, data1: Int, data2: Int)
    external fun nativeClearTrackAutomation(trackIdx: Int)
    external fun nativeAddTrackAutomation(trackIdx: Int, beat: Double, paramId: Int, value: Float)

    external fun nativeClearTrackSamples(trackIdx: Int)
    external fun nativeAddTrackSampleRegion(
        trackIdx: Int,
        rootNote: Int,
        lowNote: Int,
        highNote: Int,
        lowVel: Int,
        highVel: Int,
        sampleRate: Int,
        channels: Int,
        pcmData: FloatArray
    )

    external fun nativeClearSamples()
    external fun nativeAddSampleRegion(
        rootNote: Int,
        lowNote: Int,
        highNote: Int,
        lowVel: Int,
        highVel: Int,
        sampleRate: Int,
        channels: Int,
        pcmData: FloatArray
    )
    external fun nativeSetPadSample(
        trackIdx: Int,
        padIdx: Int,
        sampleRate: Int,
        channels: Int,
        pcmData: FloatArray
    )

    external fun nativeGetSampleRate(): Int
    external fun nativeGetFramesPerBurst(): Int
    external fun nativeGetActiveVoices(): Int
    external fun nativeGetExportProgress(): Int
    external fun nativeRenderOffline(outStereo: FloatArray, numFrames: Int, sampleRate: Int)
    external fun nativeRenderOfflineEx(
        outStereo: FloatArray,
        numFrames: Int,
        sampleRate: Int,
        startBeat: Double,
        isolatedTrackIdx: Int
    )
}
