package com.example.androidpiano

import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.Spinner
import android.widget.TextView

object SynthVstBuilder {

    private var activeTab = 0 // 0=Presets&Osc, 1=Filter&Env, 2=LFO&Mod, 3=Arp&FX
    private var selectedCategory = "Pad"

    fun build(context: Context, parent: LinearLayout, track: DawTrackState, onPresetApplied: () -> Unit) {
        parent.removeAllViews()
        val s = track.synth

        // Synth VST Header
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(12, 10, 12, 10)
            setBackgroundColor(Color.parseColor("#171E2B"))
        }
        header.addView(TextView(context).apply {
            text = "DOVE POLYSYNTH"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(context).apply {
            text = "Preset: ${s.presetName}"
            setTextColor(Color.parseColor("#F59E0B"))
            textSize = 13f
        })
        parent.addView(header)

        // Sub-tab bar
        val tabBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8, 0, 8)
        }
        val tabTitles = listOf("Presets & Osc", "Filter & Env", "LFO & Mod", "Arp & FX")
        tabTitles.forEachIndexed { idx, title ->
            val btn = Button(context).apply {
                text = title
                textSize = 11f
                setTextColor(Color.WHITE)
                setBackgroundColor(
                    if (activeTab == idx) Color.parseColor("#0284C7")
                    else Color.parseColor("#1E293B")
                )
                setOnClickListener {
                    activeTab = idx
                    build(context, parent, track, onPresetApplied)
                }
            }
            tabBar.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 72).apply { marginEnd = 6 })
        }
        parent.addView(tabBar)

        when (activeTab) {
            0 -> buildPresetsAndOsc(context, parent, track, onPresetApplied)
            1 -> buildFilterAndEnv(context, parent, track)
            2 -> buildLfoAndMod(context, parent, track)
            3 -> buildArpAndFx(context, parent, track)
        }
    }

    private fun buildPresetsAndOsc(
        context: Context,
        parent: LinearLayout,
        track: DawTrackState,
        onPresetApplied: () -> Unit
    ) {
        val s = track.synth
        parent.addView(sectionTitle(context, "PRESET BANK"))

        val catScroll = HorizontalScrollView(context)
        val catRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        for (cat in SynthPresets.categories) {
            catRow.addView(Button(context).apply {
                text = cat
                textSize = 11f
                setTextColor(if (selectedCategory == cat) Color.BLACK else Color.WHITE)
                setBackgroundColor(
                    if (selectedCategory == cat) Color.parseColor("#F59E0B")
                    else Color.parseColor("#1E293B")
                )
                setOnClickListener {
                    selectedCategory = cat
                    build(context, parent, track, onPresetApplied)
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 68).apply { marginEnd = 6 })
        }
        catScroll.addView(catRow)
        parent.addView(catScroll)

        val presetGrid = GridLayout(context).apply {
            columnCount = 3
            setPadding(0, 6, 0, 10)
        }
        for (p in SynthPresets.all.filter { it.category == selectedCategory }) {
            val b = Button(context).apply {
                text = p.name
                textSize = 11f
                setTextColor(Color.WHITE)
                setBackgroundColor(
                    if (s.presetName == p.name) Color.parseColor("#0284C7")
                    else Color.parseColor("#1B2230")
                )
                setOnClickListener {
                    SynthPresets.applyPreset(track, p)
                    onPresetApplied()
                    build(context, parent, track, onPresetApplied)
                }
            }
            presetGrid.addView(b, GridLayout.LayoutParams().apply {
                width = 210
                height = 74
                setMargins(4, 4, 4, 4)
            })
        }
        parent.addView(presetGrid)

        // Oscillator 1: Left Waveform Visual, Right Knobs
        val wf1 = WaveformView(context).apply {
            waveType = s.osc1Wave
            fmAmount = s.fmAmount
        }
        val osc1Right = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addSpinner(context, osc1Right, "Wave 1", SynthPresets.waveNames, s.osc1Wave) {
            s.osc1Wave = it
            wf1.waveType = it
            AudioEngine.nativeSetSynthParam(track.index, 0, it.toFloat())
        }
        val osc1Knobs = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        osc1Knobs.addView(makeModKnob(context, track, "Level", s.osc1Level, 6) {
            s.osc1Level = it; AudioEngine.nativeSetSynthParam(track.index, 1, it)
        })
        osc1Knobs.addView(makeModKnob(context, track, "Coarse", s.osc1Coarse, 2) {
            s.osc1Coarse = it; AudioEngine.nativeSetSynthParam(track.index, 2, it)
        })
        osc1Knobs.addView(makeModKnob(context, track, "Detune", s.osc1Detune, 3) {
            s.osc1Detune = it; AudioEngine.nativeSetSynthParam(track.index, 3, it)
        })
        osc1Right.addView(osc1Knobs)
        parent.addView(splitCard(context, "OSCILLATOR 1 (Long-tap any knob to Modulate)", wf1, osc1Right, 150))

        // Oscillator 2 + Sub/FM: Left Waveform Visual, Right Knobs
        val wf2 = WaveformView(context).apply {
            waveType = s.osc2Wave
            fmAmount = s.fmAmount
            strokeColor = Color.parseColor("#F59E0B")
        }
        val osc2Right = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addSpinner(context, osc2Right, "Wave 2", SynthPresets.waveNames, s.osc2Wave) {
            s.osc2Wave = it
            wf2.waveType = it
            AudioEngine.nativeSetSynthParam(track.index, 4, it.toFloat())
        }
        val osc2KnobsA = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        osc2KnobsA.addView(makeModKnob(context, track, "Level", s.osc2Level, 7) {
            s.osc2Level = it; AudioEngine.nativeSetSynthParam(track.index, 5, it)
        })
        osc2KnobsA.addView(makeModKnob(context, track, "Coarse", s.osc2Coarse, 2) {
            s.osc2Coarse = it; AudioEngine.nativeSetSynthParam(track.index, 6, it)
        })
        osc2KnobsA.addView(makeModKnob(context, track, "Detune", s.osc2Detune, 3) {
            s.osc2Detune = it; AudioEngine.nativeSetSynthParam(track.index, 7, it)
        })
        val osc2KnobsB = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        osc2KnobsB.addView(makeModKnob(context, track, "Sub", s.subLevel, 8) {
            s.subLevel = it; AudioEngine.nativeSetSynthParam(track.index, 8, it)
        })
        osc2KnobsB.addView(makeModKnob(context, track, "Noise", s.noiseLevel, 9) {
            s.noiseLevel = it; AudioEngine.nativeSetSynthParam(track.index, 9, it)
        })
        osc2KnobsB.addView(makeModKnob(context, track, "FM/Fold", s.fmAmount, 4) {
            s.fmAmount = it; wf1.fmAmount = it; wf2.fmAmount = it
            AudioEngine.nativeSetSynthParam(track.index, 10, it)
        })
        osc2Right.addView(osc2KnobsA)
        osc2Right.addView(osc2KnobsB)
        parent.addView(splitCard(context, "OSCILLATOR 2 • SUB • FM", wf2, osc2Right, 260))
    }

    private fun buildFilterAndEnv(context: Context, parent: LinearLayout, track: DawTrackState) {
        val s = track.synth

        // Filter Card: Left Interactive Curve, Right Type + Knobs (Long-tap for Mod Assign!)
        val filterCurve = FilterCurveView(context).apply {
            filterModel = s.filterModel
            cutoff = s.cutoff
            resonance = s.resonance
        }
        val filterRight = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addSpinner(context, filterRight, "Model", SynthPresets.filterNames, s.filterModel) {
            s.filterModel = it
            filterCurve.filterModel = it
            AudioEngine.nativeSetSynthParam(track.index, 11, it.toFloat())
        }
        val cutoffKnob = makeModKnob(context, track, "Cutoff", s.cutoff, 0) {
            s.cutoff = it; filterCurve.cutoff = it
            AudioEngine.nativeSetSynthParam(track.index, 12, it)
        }
        val resKnob = makeModKnob(context, track, "Res", s.resonance, 1) {
            s.resonance = it; filterCurve.resonance = it
            AudioEngine.nativeSetSynthParam(track.index, 13, it)
        }
        val drvKnob = makeModKnob(context, track, "Drive", s.filterDrive, 10) {
            s.filterDrive = it; AudioEngine.nativeSetSynthParam(track.index, 14, it)
        }
        filterCurve.onFilterChanged = { c, r ->
            s.cutoff = c; s.resonance = r
            cutoffKnob.value = c; resKnob.value = r
            AudioEngine.nativeSetSynthParam(track.index, 12, c)
            AudioEngine.nativeSetSynthParam(track.index, 13, r)
        }
        val fKnobs = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        fKnobs.addView(cutoffKnob)
        fKnobs.addView(resKnob)
        fKnobs.addView(drvKnob)
        filterRight.addView(fKnobs)
        parent.addView(splitCard(context, "FILTER (Drag graph • Long-tap knobs to Modulate)", filterCurve, filterRight, 195))

        // Volume Env Card: Left Interactive Envelope, Right 4 ADSR Knobs
        val volEnvView = EnvelopeView(context).apply {
            title = "Volume Env"
            strokeColor = Color.parseColor("#10B981")
            setAdsr(s.volAttack, s.volDecay, s.volSustain, s.volRelease)
        }
        val vA = makeKnob(context, "Atk", s.volAttack) {
            s.volAttack = it; AudioEngine.nativeSetSynthParam(track.index, 15, it)
            volEnvView.setAdsr(s.volAttack, s.volDecay, s.volSustain, s.volRelease)
        }
        val vD = makeKnob(context, "Dec", s.volDecay) {
            s.volDecay = it; AudioEngine.nativeSetSynthParam(track.index, 16, it)
            volEnvView.setAdsr(s.volAttack, s.volDecay, s.volSustain, s.volRelease)
        }
        val vS = makeKnob(context, "Sus", s.volSustain) {
            s.volSustain = it; AudioEngine.nativeSetSynthParam(track.index, 17, it)
            volEnvView.setAdsr(s.volAttack, s.volDecay, s.volSustain, s.volRelease)
        }
        val vR = makeKnob(context, "Rel", s.volRelease) {
            s.volRelease = it; AudioEngine.nativeSetSynthParam(track.index, 18, it)
            volEnvView.setAdsr(s.volAttack, s.volDecay, s.volSustain, s.volRelease)
        }
        volEnvView.onAdsrChanged = { a, d, su, r ->
            s.volAttack = a; s.volDecay = d; s.volSustain = su; s.volRelease = r
            vA.value = a; vD.value = d; vS.value = su; vR.value = r
            AudioEngine.nativeSetSynthParam(track.index, 15, a)
            AudioEngine.nativeSetSynthParam(track.index, 16, d)
            AudioEngine.nativeSetSynthParam(track.index, 17, su)
            AudioEngine.nativeSetSynthParam(track.index, 18, r)
        }
        val volKnobs = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        volKnobs.addView(vA); volKnobs.addView(vD); volKnobs.addView(vS); volKnobs.addView(vR)
        parent.addView(splitCard(context, "VOLUME ENVELOPE (Drag nodes on visual)", volEnvView, volKnobs, 150))

        // Mod Env Card
        val modEnvView = EnvelopeView(context).apply {
            title = "Mod Env"
            strokeColor = Color.parseColor("#F59E0B")
            setAdsr(s.modAttack, s.modDecay, s.modSustain, s.modRelease)
        }
        val mA = makeKnob(context, "Atk", s.modAttack) {
            s.modAttack = it; AudioEngine.nativeSetSynthParam(track.index, 19, it)
            modEnvView.setAdsr(s.modAttack, s.modDecay, s.modSustain, s.modRelease)
        }
        val mD = makeKnob(context, "Dec", s.modDecay) {
            s.modDecay = it; AudioEngine.nativeSetSynthParam(track.index, 20, it)
            modEnvView.setAdsr(s.modAttack, s.modDecay, s.modSustain, s.modRelease)
        }
        val mS = makeKnob(context, "Sus", s.modSustain) {
            s.modSustain = it; AudioEngine.nativeSetSynthParam(track.index, 21, it)
            modEnvView.setAdsr(s.modAttack, s.modDecay, s.modSustain, s.modRelease)
        }
        val mR = makeKnob(context, "Rel", s.modRelease) {
            s.modRelease = it; AudioEngine.nativeSetSynthParam(track.index, 22, it)
            modEnvView.setAdsr(s.modAttack, s.modDecay, s.modSustain, s.modRelease)
        }
        modEnvView.onAdsrChanged = { a, d, su, r ->
            s.modAttack = a; s.modDecay = d; s.modSustain = su; s.modRelease = r
            mA.value = a; mD.value = d; mS.value = su; mR.value = r
            AudioEngine.nativeSetSynthParam(track.index, 19, a)
            AudioEngine.nativeSetSynthParam(track.index, 20, d)
            AudioEngine.nativeSetSynthParam(track.index, 21, su)
            AudioEngine.nativeSetSynthParam(track.index, 22, r)
        }
        val modKnobs = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        modKnobs.addView(mA); modKnobs.addView(mD); modKnobs.addView(mS); modKnobs.addView(mR)
        parent.addView(splitCard(context, "MOD ENVELOPE (Drag nodes on visual)", modEnvView, modKnobs, 150))
    }

    private fun buildLfoAndMod(context: Context, parent: LinearLayout, track: DawTrackState) {
        val s = track.synth
        val lfo1Vis = LfoView(context).apply { title = "LFO 1"; lfoWave = s.lfo1Wave; rate = s.lfo1Rate }
        val lfo1Right = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addSpinner(context, lfo1Right, "Wave", SynthPresets.lfoWaves, s.lfo1Wave) {
            s.lfo1Wave = it; lfo1Vis.lfoWave = it
            AudioEngine.nativeSetSynthParam(track.index, 23, it.toFloat())
        }
        lfo1Right.addView(makeKnob(context, "Rate", s.lfo1Rate) {
            s.lfo1Rate = it; lfo1Vis.rate = it
            AudioEngine.nativeSetSynthParam(track.index, 24, it)
        })
        parent.addView(splitCard(context, "LFO 1", lfo1Vis, lfo1Right, 160))

        val lfo2Vis = LfoView(context).apply { title = "LFO 2"; lfoWave = s.lfo2Wave; rate = s.lfo2Rate }
        val lfo2Right = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addSpinner(context, lfo2Right, "Wave", SynthPresets.lfoWaves, s.lfo2Wave) {
            s.lfo2Wave = it; lfo2Vis.lfoWave = it
            AudioEngine.nativeSetSynthParam(track.index, 25, it.toFloat())
        }
        lfo2Right.addView(makeKnob(context, "Rate", s.lfo2Rate) {
            s.lfo2Rate = it; lfo2Vis.rate = it
            AudioEngine.nativeSetSynthParam(track.index, 26, it)
        })
        parent.addView(splitCard(context, "LFO 2", lfo2Vis, lfo2Right, 160))

        parent.addView(sectionTitle(context, "MODULATION MATRIX (8 Slots • Or long-tap any synth knob)"))
        for (slot in 0 until 8) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(8, 8, 8, 8)
                setBackgroundColor(Color.parseColor("#171E2B"))
            }
            val spinCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            addSpinner(context, spinCol, "Source", SynthPresets.modSources, s.modSources[slot]) {
                s.modSources[slot] = it
                AudioEngine.nativeSetSynthParam(track.index, 40 + slot * 3, it.toFloat())
            }
            addSpinner(context, spinCol, "Target", SynthPresets.modTargets, s.modTargets[slot]) {
                s.modTargets[slot] = it
                AudioEngine.nativeSetSynthParam(track.index, 41 + slot * 3, it.toFloat())
            }
            row.addView(spinCol)
            row.addView(makeKnob(context, "Depth", s.modAmounts[slot]) {
                s.modAmounts[slot] = it
                AudioEngine.nativeSetSynthParam(track.index, 42 + slot * 3, it)
            })
            parent.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 6 })
        }
    }

    private fun buildArpAndFx(context: Context, parent: LinearLayout, track: DawTrackState) {
        val s = track.synth
        parent.addView(sectionTitle(context, "ARPEGGIATOR"))

        val arpCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(10, 10, 10, 10)
            setBackgroundColor(Color.parseColor("#171E2B"))
        }
        val arpLeft = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        arpLeft.addView(Button(context).apply {
            text = if (s.arpEnabled) "Arpeggiator: ON" else "Arpeggiator: OFF"
            setTextColor(Color.WHITE)
            setBackgroundColor(if (s.arpEnabled) Color.parseColor("#10B981") else Color.parseColor("#1E293B"))
            setOnClickListener {
                s.arpEnabled = !s.arpEnabled
                AudioEngine.nativeSetSynthParam(track.index, 27, if (s.arpEnabled) 1f else 0f)
                build(context, parent, track) {}
            }
        })
        addSpinner(context, arpLeft, "Mode", SynthPresets.arpModes, s.arpMode) {
            s.arpMode = it; AudioEngine.nativeSetSynthParam(track.index, 28, it.toFloat())
        }
        addSpinner(context, arpLeft, "Rate", SynthPresets.arpRates, s.arpRateIdx) {
            s.arpRateIdx = it; AudioEngine.nativeSetSynthParam(track.index, 29, it.toFloat())
        }
        addSpinner(context, arpLeft, "Octaves", listOf("1", "2", "3", "4"), (s.arpOctaves - 1).coerceIn(0, 3)) {
            s.arpOctaves = it + 1; AudioEngine.nativeSetSynthParam(track.index, 30, (it + 1).toFloat())
        }
        arpCard.addView(arpLeft)
        arpCard.addView(makeKnob(context, "Gate", s.arpGate) {
            s.arpGate = it; AudioEngine.nativeSetSynthParam(track.index, 31, it)
        })
        parent.addView(arpCard)

        parent.addView(sectionTitle(context, "SYNTH INTERNAL FX RACK"))
        val fxList = DawFx.values()
        for (slot in 0 until 3) {
            val cur = s.synthFxSlots[slot]
            val vis = FxVisualView(context).apply { fxType = cur; params = s.synthFxParams[slot] }
            val right = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addSpinner(context, right, "FX ${slot + 1}", fxList.map { it.displayName }, cur.ordinal) { pos ->
                val chosen = fxList[pos]
                if (s.synthFxSlots[slot] != chosen) {
                    s.synthFxSlots[slot] = chosen
                    AudioEngine.nativeSetSynthFxSlot(track.index, slot, chosen.id, chosen != DawFx.NONE)
                    build(context, parent, track) {}
                }
            }
            val kRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            cur.paramNames.forEachIndexed { pid, pName ->
                kRow.addView(makeKnob(context, pName.substringBefore(' '), s.synthFxParams[slot][pid]) { v ->
                    s.synthFxParams[slot][pid] = v
                    vis.invalidate()
                    AudioEngine.nativeSetSynthFxParam(track.index, slot, pid, v)
                })
            }
            right.addView(kRow)
            parent.addView(splitCard(context, "SYNTH FX SLOT ${slot + 1}", vis, right, 160))
        }
    }

    private fun splitCard(
        context: Context,
        title: String,
        leftVisual: View,
        rightControls: View,
        heightPx: Int
    ): LinearLayout {
        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(10, 8, 10, 10)
            setBackgroundColor(Color.parseColor("#171E2B"))
        }
        wrapper.addView(TextView(context).apply {
            text = title
            setTextColor(Color.parseColor("#F59E0B"))
            textSize = 11f
            setPadding(0, 0, 0, 6)
        })
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(leftVisual, LinearLayout.LayoutParams(0, heightPx, 0.44f).apply { marginEnd = 10 })
        row.addView(rightControls, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.56f))
        wrapper.addView(row)
        wrapper.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 8 }
        return wrapper
    }

    private fun makeKnob(context: Context, label: String, initVal: Float, onChange: (Float) -> Unit): RotaryKnobView {
        return RotaryKnobView(context).apply {
            this.label = label
            this.value = initVal
            this.onValueChanged = onChange
        }
    }

    private fun makeModKnob(
        context: Context,
        track: DawTrackState,
        label: String,
        initVal: Float,
        targetId: Int,
        onChange: (Float) -> Unit
    ): RotaryKnobView {
        val s = track.synth
        val activeSlot = (0 until 8).firstOrNull { s.modTargets[it] == targetId && s.modSources[it] > 0 }
        return RotaryKnobView(context).apply {
            this.label = label
            this.value = initVal
            this.modBadge = activeSlot?.let { SynthPresets.modSources[s.modSources[it]] }
            this.onValueChanged = onChange
            this.onLongTap = { anchor ->
                val popup = PopupMenu(context, anchor)
                SynthPresets.modSources.forEachIndexed { srcId, srcName ->
                    popup.menu.add(0, srcId, srcId, if (srcId == 0) "Clear Modulation" else "Assign $srcName -> $label")
                }
                popup.setOnMenuItemClickListener { item ->
                    val slot = (0 until 8).firstOrNull { s.modTargets[it] == targetId }
                        ?: (0 until 8).firstOrNull { s.modSources[it] == 0 }
                        ?: 7
                    s.modSources[slot] = item.itemId
                    s.modTargets[slot] = targetId
                    s.modAmounts[slot] = if (item.itemId == 0) 0.5f else 0.78f
                    AudioEngine.nativeSetSynthParam(track.index, 40 + slot * 3, item.itemId.toFloat())
                    AudioEngine.nativeSetSynthParam(track.index, 41 + slot * 3, targetId.toFloat())
                    AudioEngine.nativeSetSynthParam(track.index, 42 + slot * 3, s.modAmounts[slot])
                    this.modBadge = if (item.itemId == 0) null else SynthPresets.modSources[item.itemId]
                    true
                }
                popup.show()
            }
        }
    }

    private fun sectionTitle(context: Context, text: String): TextView = TextView(context).apply {
        this.text = text
        setTextColor(Color.parseColor("#F59E0B"))
        textSize = 11f
        setPadding(0, 8, 0, 4)
    }

    private fun addSpinner(
        context: Context,
        parent: LinearLayout,
        label: String,
        options: List<String>,
        selected: Int,
        onSelect: (Int) -> Unit
    ) {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(TextView(context).apply {
            text = label
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 11f
            setPadding(0, 12, 8, 0)
        })
        row.addView(Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, options)
            setSelection(selected.coerceIn(0, options.size - 1))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    onSelect(pos)
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
        parent.addView(row)
    }
}
