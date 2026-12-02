package com.example.androidpiano

data class SynthPreset(
    val name: String,
    val category: String,
    val configure: (SynthState) -> Unit
)

object SynthPresets {
    val waveNames = listOf(
        "Sine", "Triangle", "Saw", "Square", "SuperSaw",
        "PWM", "Formant", "Bell FM", "Organ", "Wavefold"
    )
    val filterNames = listOf(
        "LP 12dB", "LP 24dB", "HP 12dB", "HP 24dB", "BandPass",
        "Notch", "Acid 303", "Warm Vintage", "Vocal Formant", "Airy Shelf"
    )
    val lfoWaves = listOf("Sine", "Tri", "Saw", "Square", "S&H")
    val modSources = listOf("None", "LFO 1", "LFO 2", "Mod Env", "Velocity")
    val modTargets = listOf(
        "Cutoff", "Resonance", "Pitch", "Detune", "FM/Fold", "Amp",
        "Osc 1 Lvl", "Osc 2 Lvl", "Sub Lvl", "Noise Lvl", "Drive", "Pan"
    )
    val arpModes = listOf("Up", "Down", "Up-Down", "Random", "Chord")
    val syncRateNames = listOf("4", "2", "1", "1/2", "1/4", "1/8", "1/16", "1/32")
    val arpRates = syncRateNames
    val categories = listOf("Pad", "Lead", "Sequence", "Arpeggiator", "Bass", "Keys")

    val all = listOf(
        // PAD
        SynthPreset("Warm Analog Pad", "Pad") { s ->
            s.osc1Wave = 4; s.osc2Wave = 2; s.osc1Detune = 0.45f; s.osc2Detune = 0.55f
            s.filterModel = 7; s.cutoff = 0.48f; s.resonance = 0.25f; s.filterDrive = 0.2f
            s.volAttack = 0.35f; s.volDecay = 0.4f; s.volSustain = 0.85f; s.volRelease = 0.65f
            s.lfo1Wave = 0; s.lfo1Rate = 0.12f
            s.modSources[1] = 1; s.modTargets[1] = 0; s.modAmounts[1] = 0.66f
            s.arpEnabled = false
            s.synthFxSlots[0] = DawFx.CHORUS; s.synthFxParams[0][2] = 0.55f
            s.synthFxSlots[1] = DawFx.VERB; s.synthFxParams[1][0] = 0.8f; s.synthFxParams[1][3] = 0.55f
        },
        SynthPreset("Ethereal Formant Choir", "Pad") { s ->
            s.osc1Wave = 6; s.osc2Wave = 4; s.osc2Coarse = 0.75f
            s.filterModel = 8; s.cutoff = 0.55f; s.resonance = 0.45f
            s.volAttack = 0.45f; s.volSustain = 0.9f; s.volRelease = 0.7f
            s.lfo1Wave = 1; s.lfo1Rate = 0.18f
            s.modSources[1] = 1; s.modTargets[1] = 0; s.modAmounts[1] = 0.72f
            s.arpEnabled = false
            s.synthFxSlots[0] = DawFx.VERB; s.synthFxParams[0][0] = 0.88f; s.synthFxParams[0][3] = 0.65f
        },
        SynthPreset("Glass Additive Wash", "Pad") { s ->
            s.osc1Wave = 8; s.osc2Wave = 7; s.fmAmount = 0.35f
            s.filterModel = 9; s.cutoff = 0.65f; s.resonance = 0.15f
            s.volAttack = 0.25f; s.volSustain = 0.8f; s.volRelease = 0.6f
            s.arpEnabled = false
            s.synthFxSlots[0] = DawFx.ECHO; s.synthFxParams[0][0] = 0.45f; s.synthFxParams[0][4] = 0.4f
            s.synthFxSlots[1] = DawFx.VERB; s.synthFxParams[1][3] = 0.5f
        },
        // LEAD
        SynthPreset("Classic Moog Lead", "Lead") { s ->
            s.osc1Wave = 2; s.osc2Wave = 3; s.osc2Detune = 0.18f; s.subLevel = 0.45f
            s.filterModel = 1; s.cutoff = 0.78f; s.resonance = 0.42f; s.filterDrive = 0.35f
            s.volAttack = 0.01f; s.volDecay = 0.25f; s.volSustain = 0.8f; s.volRelease = 0.2f
            s.lfo2Wave = 0; s.lfo2Rate = 0.3f
            s.modSources[2] = 2; s.modTargets[2] = 2; s.modAmounts[2] = 0.54f
            s.arpEnabled = false
            s.synthFxSlots[0] = DawFx.ECHO; s.synthFxParams[0][0] = 0.35f; s.synthFxParams[0][4] = 0.3f
        },
        SynthPreset("Screaming Acid 303", "Lead") { s ->
            s.osc1Wave = 2; s.osc2Wave = 3; s.osc2Level = 0.2f
            s.filterModel = 6; s.cutoff = 0.42f; s.resonance = 0.82f; s.filterDrive = 0.65f
            s.volAttack = 0.005f; s.volDecay = 0.2f; s.volSustain = 0.4f; s.volRelease = 0.15f
            s.modAttack = 0.005f; s.modDecay = 0.22f; s.modSustain = 0.0f
            s.modSources[0] = 3; s.modTargets[0] = 0; s.modAmounts[0] = 0.9f
            s.arpEnabled = false
            s.synthFxSlots[0] = DawFx.DRIVE; s.synthFxParams[0][0] = 0.55f; s.synthFxParams[0][2] = 0.5f
            s.synthFxSlots[1] = DawFx.ECHO; s.synthFxParams[1][4] = 0.35f
        },
        SynthPreset("Wavefold Cyber Lead", "Lead") { s ->
            s.osc1Wave = 9; s.osc2Wave = 5; s.fmAmount = 0.6f
            s.filterModel = 0; s.cutoff = 0.82f; s.resonance = 0.3f
            s.volAttack = 0.01f; s.volSustain = 0.85f; s.volRelease = 0.25f
            s.arpEnabled = false
            s.synthFxSlots[0] = DawFx.CHORUS; s.synthFxParams[0][2] = 0.4f
            s.synthFxSlots[1] = DawFx.VERB; s.synthFxParams[1][3] = 0.35f
        },
        // SEQUENCE
        SynthPreset("Dark Berlin Seq", "Sequence") { s ->
            s.osc1Wave = 2; s.osc2Wave = 3; s.subLevel = 0.5f
            s.filterModel = 1; s.cutoff = 0.38f; s.resonance = 0.55f; s.filterDrive = 0.3f
            s.volAttack = 0.002f; s.volDecay = 0.18f; s.volSustain = 0.15f; s.volRelease = 0.12f
            s.modSources[0] = 3; s.modTargets[0] = 0; s.modAmounts[0] = 0.85f
            s.arpEnabled = true; s.arpMode = 0; s.arpRateIdx = 6; s.arpOctaves = 2; s.arpGate = 0.55f
            s.synthFxSlots[0] = DawFx.ECHO; s.synthFxParams[0][0] = 0.25f; s.synthFxParams[0][3] = 0.8f; s.synthFxParams[0][4] = 0.4f
        },
        SynthPreset("Retro Synthwave Pulse", "Sequence") { s ->
            s.osc1Wave = 5; s.osc2Wave = 2; s.osc1Detune = 0.25f
            s.filterModel = 0; s.cutoff = 0.58f; s.resonance = 0.35f
            s.volAttack = 0.005f; s.volDecay = 0.22f; s.volSustain = 0.25f; s.volRelease = 0.15f
            s.arpEnabled = true; s.arpMode = 2; s.arpRateIdx = 6; s.arpOctaves = 2; s.arpGate = 0.65f
            s.synthFxSlots[0] = DawFx.CHORUS; s.synthFxParams[0][2] = 0.45f
            s.synthFxSlots[1] = DawFx.VERB; s.synthFxParams[1][3] = 0.35f
        },
        // ARPEGGIATOR
        SynthPreset("Trance Gate Arp", "Arpeggiator") { s ->
            s.osc1Wave = 4; s.osc2Wave = 4; s.osc2Coarse = 0.75f
            s.filterModel = 1; s.cutoff = 0.68f; s.resonance = 0.38f
            s.volAttack = 0.004f; s.volDecay = 0.2f; s.volSustain = 0.35f; s.volRelease = 0.25f
            s.arpEnabled = true; s.arpMode = 0; s.arpRateIdx = 6; s.arpOctaves = 3; s.arpGate = 0.5f
            s.synthFxSlots[0] = DawFx.ECHO; s.synthFxParams[0][3] = 0.9f; s.synthFxParams[0][4] = 0.45f
            s.synthFxSlots[1] = DawFx.VERB; s.synthFxParams[1][3] = 0.4f
        },
        SynthPreset("Crystal Chime Arp", "Arpeggiator") { s ->
            s.osc1Wave = 7; s.osc2Wave = 0; s.fmAmount = 0.55f
            s.filterModel = 9; s.cutoff = 0.85f; s.resonance = 0.2f
            s.volAttack = 0.002f; s.volDecay = 0.3f; s.volSustain = 0.1f; s.volRelease = 0.45f
            s.arpEnabled = true; s.arpMode = 2; s.arpRateIdx = 5; s.arpOctaves = 3; s.arpGate = 0.75f
            s.synthFxSlots[0] = DawFx.VERB; s.synthFxParams[0][0] = 0.85f; s.synthFxParams[0][3] = 0.55f
        },
        // BASS
        SynthPreset("Fat Sub Analog", "Bass") { s ->
            s.osc1Wave = 2; s.osc2Wave = 3; s.subLevel = 0.75f; s.osc2Coarse = 0.25f
            s.filterModel = 1; s.cutoff = 0.35f; s.resonance = 0.3f; s.filterDrive = 0.4f
            s.volAttack = 0.005f; s.volDecay = 0.3f; s.volSustain = 0.65f; s.volRelease = 0.15f
            s.modSources[0] = 3; s.modTargets[0] = 0; s.modAmounts[0] = 0.78f
            s.arpEnabled = false
            s.synthFxSlots[0] = DawFx.COMP; s.synthFxParams[0][0] = 0.4f; s.synthFxParams[0][1] = 0.6f
        },
        SynthPreset("Rubber FM Bass", "Bass") { s ->
            s.osc1Wave = 7; s.osc2Wave = 0; s.fmAmount = 0.7f; s.subLevel = 0.5f
            s.filterModel = 0; s.cutoff = 0.5f; s.resonance = 0.4f
            s.volAttack = 0.002f; s.volDecay = 0.22f; s.volSustain = 0.35f; s.volRelease = 0.12f
            s.modSources[0] = 3; s.modTargets[4] = 4; s.modAmounts[0] = 0.8f
            s.arpEnabled = false
        },
        // KEYS
        SynthPreset("DX Electric Keys", "Keys") { s ->
            s.osc1Wave = 7; s.osc2Wave = 0; s.fmAmount = 0.38f; s.osc2Coarse = 0.75f
            s.filterModel = 0; s.cutoff = 0.75f; s.resonance = 0.15f
            s.volAttack = 0.003f; s.volDecay = 0.45f; s.volSustain = 0.25f; s.volRelease = 0.35f
            s.arpEnabled = false
            s.synthFxSlots[0] = DawFx.CHORUS; s.synthFxParams[0][2] = 0.35f
            s.synthFxSlots[1] = DawFx.VERB; s.synthFxParams[1][3] = 0.3f
        },
        SynthPreset("Classic Organ Drawbar", "Keys") { s ->
            s.osc1Wave = 8; s.osc2Wave = 8; s.osc2Coarse = 0.75f
            s.filterModel = 7; s.cutoff = 0.8f; s.resonance = 0.1f
            s.volAttack = 0.008f; s.volDecay = 0.1f; s.volSustain = 0.95f; s.volRelease = 0.1f
            s.arpEnabled = false
            s.synthFxSlots[0] = DawFx.FLANGER; s.synthFxParams[0][0] = 0.35f; s.synthFxParams[0][3] = 0.3f
            s.synthFxSlots[1] = DawFx.VERB; s.synthFxParams[1][3] = 0.35f
        }
    )

    fun applyPreset(track: DawTrackState, preset: SynthPreset) {
        preset.configure(track.synth)
        track.synth.presetName = preset.name
        syncSynthToEngine(track)
    }

    fun syncSynthToEngine(track: DawTrackState) {
        val t = track.index
        val s = track.synth
        AudioEngine.nativeSetSynthParam(t, 0, s.osc1Wave.toFloat())
        AudioEngine.nativeSetSynthParam(t, 1, s.osc1Level)
        AudioEngine.nativeSetSynthParam(t, 2, s.osc1Coarse)
        AudioEngine.nativeSetSynthParam(t, 3, s.osc1Detune)
        AudioEngine.nativeSetSynthParam(t, 4, s.osc2Wave.toFloat())
        AudioEngine.nativeSetSynthParam(t, 5, s.osc2Level)
        AudioEngine.nativeSetSynthParam(t, 6, s.osc2Coarse)
        AudioEngine.nativeSetSynthParam(t, 7, s.osc2Detune)
        AudioEngine.nativeSetSynthParam(t, 8, s.subLevel)
        AudioEngine.nativeSetSynthParam(t, 9, s.noiseLevel)
        AudioEngine.nativeSetSynthParam(t, 10, s.fmAmount)
        AudioEngine.nativeSetSynthParam(t, 11, s.filterModel.toFloat())
        AudioEngine.nativeSetSynthParam(t, 12, s.cutoff)
        AudioEngine.nativeSetSynthParam(t, 13, s.resonance)
        AudioEngine.nativeSetSynthParam(t, 14, s.filterDrive)
        AudioEngine.nativeSetSynthParam(t, 15, s.volAttack)
        AudioEngine.nativeSetSynthParam(t, 16, s.volDecay)
        AudioEngine.nativeSetSynthParam(t, 17, s.volSustain)
        AudioEngine.nativeSetSynthParam(t, 18, s.volRelease)
        AudioEngine.nativeSetSynthParam(t, 19, s.modAttack)
        AudioEngine.nativeSetSynthParam(t, 20, s.modDecay)
        AudioEngine.nativeSetSynthParam(t, 21, s.modSustain)
        AudioEngine.nativeSetSynthParam(t, 22, s.modRelease)
        AudioEngine.nativeSetSynthParam(t, 23, s.lfo1Wave.toFloat())
        AudioEngine.nativeSetSynthParam(t, 24, s.lfo1Rate)
        AudioEngine.nativeSetSynthParam(t, 25, s.lfo2Wave.toFloat())
        AudioEngine.nativeSetSynthParam(t, 26, s.lfo2Rate)
        AudioEngine.nativeSetSynthParam(t, 27, if (s.arpEnabled) 1f else 0f)
        AudioEngine.nativeSetSynthParam(t, 28, s.arpMode.toFloat())
        AudioEngine.nativeSetSynthParam(t, 29, s.arpRateIdx.toFloat())
        AudioEngine.nativeSetSynthParam(t, 30, s.arpOctaves.toFloat())
        AudioEngine.nativeSetSynthParam(t, 31, s.arpGate)
        AudioEngine.nativeSetSynthParam(t, 32, if (s.lfo1Enabled) 1f else 0f)
        AudioEngine.nativeSetSynthParam(t, 33, if (s.lfo2Enabled) 1f else 0f)
        AudioEngine.nativeSetSynthParam(t, 34, s.lfo1Amount)
        AudioEngine.nativeSetSynthParam(t, 35, s.lfo2Amount)
        AudioEngine.nativeSetSynthParam(t, 36, if (s.lfo1Sync) 1f else 0f)
        AudioEngine.nativeSetSynthParam(t, 37, s.lfo1SyncRateIdx.toFloat())
        AudioEngine.nativeSetSynthParam(t, 38, if (s.lfo2Sync) 1f else 0f)
        AudioEngine.nativeSetSynthParam(t, 39, s.lfo2SyncRateIdx.toFloat())
        AudioEngine.nativeSetSynthParam(t, 64, if (s.osc1Enabled) 1f else 0f)
        AudioEngine.nativeSetSynthParam(t, 65, if (s.osc2Enabled) 1f else 0f)
        AudioEngine.nativeSetSynthParam(t, 66, if (s.subEnabled) 1f else 0f)
        AudioEngine.nativeSetSynthParam(t, 67, if (s.noiseEnabled) 1f else 0f)
        AudioEngine.nativeSetSynthParam(t, 68, s.osc1Noise)
        AudioEngine.nativeSetSynthParam(t, 69, s.osc2Noise)
        for (slot in 0 until 8) {
            AudioEngine.nativeSetSynthParam(t, 40 + slot * 3, s.modSources[slot].toFloat())
            AudioEngine.nativeSetSynthParam(t, 41 + slot * 3, s.modTargets[slot].toFloat())
            AudioEngine.nativeSetSynthParam(t, 42 + slot * 3, s.modAmounts[slot])
        }
        for (slot in 0 until 3) {
            val fx = s.synthFxSlots[slot]
            AudioEngine.nativeSetSynthFxSlot(t, slot, fx.id, fx != DawFx.NONE && s.synthFxEnabled[slot])
            for (p in 0 until 8) {
                AudioEngine.nativeSetSynthFxParam(t, slot, p, s.synthFxParams[slot][p])
            }
        }
    }
}
