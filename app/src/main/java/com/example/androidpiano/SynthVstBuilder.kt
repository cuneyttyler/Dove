package com.example.androidpiano

import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

object SynthVstBuilder {

    private var activeTab = 0 // 0=Presets&Osc, 1=Filter&Env, 2=LFO&Mod, 3=Arp&FX
    private var selectedCategory = "Pad"
    private var openAutomationCb: ((Int) -> Unit)? = null
    private var beforeEditCb: (() -> Unit)? = null
    private var afterEditCb: (() -> Unit)? = null

    fun build(
        context: Context,
        parent: LinearLayout,
        track: DawTrackState,
        onOpenAutomation: ((Int) -> Unit)? = null,
        onBeforeEdit: (() -> Unit)? = null,
        onAfterEdit: (() -> Unit)? = null,
        onPresetApplied: () -> Unit
    ) {
        openAutomationCb = onOpenAutomation ?: openAutomationCb
        beforeEditCb = onBeforeEdit ?: beforeEditCb
        afterEditCb = onAfterEdit ?: afterEditCb
        parent.removeAllViews()
        val s = track.synth

        // Synth VST Header Banner
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(16, 10, 16, 10)
            background = cardDrawable("#181C2A", "#8B5CF6", 14f)
        }
        header.addView(TextView(context).apply {
            text = "DOVE POLYSYNTH"
            setTextColor(Color.parseColor("#A78BFA"))
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(context).apply {
            text = s.presetName
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 13f
            setPadding(12, 4, 12, 4)
            background = cardDrawable("#0D131F", "#38BDF8", 10f)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = 8
        })
        header.addView(Button(context).apply {
            text = "+ Save Preset"
            textSize = 11f
            setTextColor(Color.WHITE)
            setPadding(14, 0, 14, 0)
            background = cardDrawable("#0E7490", "#38BDF8", 10f)
            setOnClickListener {
                showSavePresetDialog(context, parent, track, onPresetApplied)
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 56))
        parent.addView(header)

        // Sub-tab bar with vector icons
        val tabBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 10, 0, 10)
        }
        val tabSpecs = listOf(
            Triple("Presets & Osc", R.drawable.ic_osc, 0),
            Triple("Filter & Env", R.drawable.ic_filter, 1),
            Triple("LFO & Mod", R.drawable.ic_lfo, 2),
            Triple("Arp & FX", R.drawable.ic_arp, 3)
        )
        for ((title, iconRes, idx) in tabSpecs) {
            val isSel = activeTab == idx
            val btn = Button(context).apply {
                text = " $title"
                textSize = 11f
                setTextColor(Color.WHITE)
                setPadding(16, 0, 16, 0)
                setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0)
                background = cardDrawable(
                    if (isSel) "#6D28D9" else "#161B26",
                    if (isSel) "#A78BFA" else "#2B3248",
                    12f
                )
                setOnClickListener {
                    activeTab = idx
                    build(context, parent, track, openAutomationCb, beforeEditCb, afterEditCb, onPresetApplied)
                }
            }
            tabBar.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 72).apply { marginEnd = 8 })
        }
        parent.addView(tabBar)

        when (activeTab) {
            0 -> buildPresetsAndOsc(context, parent, track, onPresetApplied)
            1 -> buildFilterAndEnv(context, parent, track)
            2 -> buildLfoAndMod(context, parent, track)
            3 -> buildArpAndFx(context, parent, track)
        }
    }

    private var cachedDefaultPresetName: String? = null
    private var cachedDefaultSynth: SynthState = SynthState()

    private fun defaultSynthFor(track: DawTrackState, context: Context? = null): SynthState {
        val name = track.synth.presetName
        if (cachedDefaultPresetName != name) {
            cachedDefaultPresetName = name
            val d = SynthState(presetName = name)
            val builtIn = SynthPresets.all.firstOrNull { it.name == name }
            if (builtIn != null) {
                builtIn.configure(d)
            } else if (context != null) {
                SynthPresets.loadUserPresets(context).firstOrNull { it.name == name }?.let { up ->
                    SynthPresets.copySynthState(up.state, d)
                }
            }
            cachedDefaultSynth = d
        }
        return cachedDefaultSynth
    }

    private fun showSavePresetDialog(
        context: Context,
        parent: LinearLayout,
        track: DawTrackState,
        onPresetApplied: () -> Unit,
        initialName: String? = null,
        initialCategory: String? = null
    ) {
        val s = track.synth
        val existingUser = SynthPresets.loadUserPresets(context)
        val matchedUser = existingUser.firstOrNull { it.name.equals(s.presetName, ignoreCase = true) }
        val suggestedName = initialName ?: matchedUser?.name ?: "${s.presetName} Custom"
        val defaultCat = initialCategory ?: matchedUser?.category ?: "User"

        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 16)
        }
        box.addView(TextView(context).apply {
            text = "Preset Name"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 12f
        })
        val nameInput = EditText(context).apply {
            setText(suggestedName)
            selectAll()
            hint = "Enter preset name"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
        }
        box.addView(nameInput)

        box.addView(TextView(context).apply {
            text = "Category"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 12f
            setPadding(0, 14, 0, 4)
        })
        val catSpin = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, SynthPresets.saveCategories)
            setSelection(SynthPresets.saveCategories.indexOf(defaultCat).coerceAtLeast(0))
        }
        box.addView(catSpin)

        val dlg = AlertDialog.Builder(context)
            .setTitle("Save Synth Preset")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val rawName = nameInput.text.toString().trim()
                val chosenCat = SynthPresets.saveCategories.getOrElse(catSpin.selectedItemPosition) { "User" }
                if (rawName.isBlank()) {
                    Toast.makeText(context, "Please enter a preset name", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                beforeEditCb?.invoke()
                val saved = SynthPresets.saveUserPreset(context, rawName, chosenCat, s)
                track.synth.presetName = saved.name
                cachedDefaultPresetName = null
                selectedCategory = saved.category
                onPresetApplied()
                afterEditCb?.invoke()
                build(context, parent, track, openAutomationCb, beforeEditCb, afterEditCb, onPresetApplied)
                Toast.makeText(context, "Saved preset: ${saved.name}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .create()
        dlg.show()
        dlg.window?.setBackgroundDrawable(cardDrawable("#131822", "#334155", 16f))
        dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(Color.parseColor("#38BDF8"))
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(Color.parseColor("#94A3B8"))
    }

    private fun buildPresetsAndOsc(
        context: Context,
        parent: LinearLayout,
        track: DawTrackState,
        onPresetApplied: () -> Unit
    ) {
        val s = track.synth
        val def = defaultSynthFor(track, context)

        // Preset Browser Card
        val presetBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 10, 12, 10)
            background = cardDrawable("#141824", "#2B3248", 14f)
        }
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(sectionTitle(context, "PRESET BANK"), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(TextView(context).apply {
            text = "Hold/right-click user preset to edit"
            setTextColor(Color.parseColor("#64748B"))
            textSize = 10f
        })
        presetBox.addView(titleRow)

        val userPresets = SynthPresets.loadUserPresets(context)
        val catScroll = HorizontalScrollView(context)
        val catRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        for (cat in SynthPresets.categories) {
            val isCat = selectedCategory == cat
            val catCount = if (cat == "User") userPresets.count { it.category == "User" } else 0
            catRow.addView(Button(context).apply {
                text = if (cat == "User" && catCount > 0) "User ($catCount)" else cat
                textSize = 11f
                setTextColor(if (isCat) Color.BLACK else Color.WHITE)
                background = cardDrawable(
                    if (isCat) "#F59E0B" else "#1E2334",
                    if (isCat) "#FBBF24" else "#334155",
                    10f
                )
                setOnClickListener {
                    selectedCategory = cat
                    build(context, parent, track, openAutomationCb, beforeEditCb, afterEditCb, onPresetApplied)
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 64).apply { marginEnd = 6 })
        }
        catScroll.addView(catRow)
        presetBox.addView(catScroll)

        val presetGrid = GridLayout(context).apply {
            columnCount = 3
            setPadding(0, 8, 0, 2)
        }
        val builtInInCat = SynthPresets.all.filter { it.category == selectedCategory }
        val userInCat = userPresets.filter { it.category == selectedCategory }
        for (p in builtInInCat) {
            val isCur = s.presetName == p.name
            val b = Button(context).apply {
                text = p.name
                textSize = 11f
                setTextColor(Color.WHITE)
                background = cardDrawable(
                    if (isCur) "#5B21B6" else "#1A2030",
                    if (isCur) "#A78BFA" else "#2D364D",
                    10f
                )
                setOnClickListener {
                    beforeEditCb?.invoke()
                    SynthPresets.applyPreset(track, p)
                    cachedDefaultPresetName = null
                    onPresetApplied()
                    afterEditCb?.invoke()
                    build(context, parent, track, openAutomationCb, beforeEditCb, afterEditCb, onPresetApplied)
                }
            }
            presetGrid.addView(b, GridLayout.LayoutParams().apply {
                width = 210
                height = 70
                setMargins(4, 4, 4, 4)
            })
        }
        for (up in userInCat) {
            val isCur = s.presetName == up.name
            fun showUserPresetMenu(anchor: View) {
                val popup = PopupMenu(context, anchor)
                popup.menu.add(0, 1, 1, "Load Preset")
                popup.menu.add(0, 2, 2, "Overwrite with Current Sound")
                popup.menu.add(0, 3, 3, "Save Copy As...")
                popup.menu.add(0, 4, 4, "Delete Preset")
                popup.setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> {
                            beforeEditCb?.invoke()
                            SynthPresets.applyUserPreset(track, up)
                            cachedDefaultPresetName = null
                            onPresetApplied()
                            afterEditCb?.invoke()
                            build(context, parent, track, openAutomationCb, beforeEditCb, afterEditCb, onPresetApplied)
                        }
                        2 -> {
                            beforeEditCb?.invoke()
                            SynthPresets.saveUserPreset(context, up.name, up.category, s)
                            track.synth.presetName = up.name
                            cachedDefaultPresetName = null
                            onPresetApplied()
                            afterEditCb?.invoke()
                            build(context, parent, track, openAutomationCb, beforeEditCb, afterEditCb, onPresetApplied)
                            Toast.makeText(context, "Updated preset: ${up.name}", Toast.LENGTH_SHORT).show()
                        }
                        3 -> showSavePresetDialog(context, parent, track, onPresetApplied, "${up.name} Copy", up.category)
                        4 -> {
                            SynthPresets.deleteUserPreset(context, up.name)
                            if (cachedDefaultPresetName == up.name) cachedDefaultPresetName = null
                            build(context, parent, track, openAutomationCb, beforeEditCb, afterEditCb, onPresetApplied)
                            Toast.makeText(context, "Deleted preset: ${up.name}", Toast.LENGTH_SHORT).show()
                        }
                    }
                    true
                }
                popup.show()
            }
            val b = Button(context).apply {
                text = "★ ${up.name}"
                textSize = 11f
                setTextColor(Color.WHITE)
                background = cardDrawable(
                    if (isCur) "#5B21B6" else "#12263A",
                    if (isCur) "#A78BFA" else "#38BDF8",
                    10f
                )
                setOnClickListener {
                    beforeEditCb?.invoke()
                    SynthPresets.applyUserPreset(track, up)
                    cachedDefaultPresetName = null
                    onPresetApplied()
                    afterEditCb?.invoke()
                    build(context, parent, track, openAutomationCb, beforeEditCb, afterEditCb, onPresetApplied)
                }
                setOnLongClickListener { v ->
                    showUserPresetMenu(v)
                    true
                }
                setOnTouchListener { v, ev ->
                    if (ev.actionMasked == MotionEvent.ACTION_DOWN && (ev.buttonState and MotionEvent.BUTTON_SECONDARY) != 0) {
                        showUserPresetMenu(v)
                        true
                    } else false
                }
            }
            presetGrid.addView(b, GridLayout.LayoutParams().apply {
                width = 210
                height = 70
                setMargins(4, 4, 4, 4)
            })
        }
        presetBox.addView(presetGrid)
        if (builtInInCat.isEmpty() && userInCat.isEmpty()) {
            presetBox.addView(TextView(context).apply {
                text = "No saved user presets yet. Tap '+ Save Preset' above to save your current synth patch."
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 11f
                setPadding(4, 6, 4, 4)
            })
        }
        parent.addView(presetBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 10 })

        // Oscillator 1
        val wf1 = WaveformView(context).apply {
            waveType = s.osc1Wave
            fmAmount = s.fmAmount
            strokeColor = Color.parseColor("#A78BFA")
            alpha = if (s.osc1Enabled) 1f else 0.4f
        }
        val osc1Right = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        osc1Right.addView(Button(context).apply {
            text = if (s.osc1Enabled) "Osc 1: ON" else "Osc 1: OFF"
            textSize = 10f
            setTextColor(Color.WHITE)
            background = cardDrawable(if (s.osc1Enabled) "#6D28D9" else "#1E2334", if (s.osc1Enabled) "#A78BFA" else "#475569", 8f)
            setOnClickListener {
                beforeEditCb?.invoke()
                s.osc1Enabled = !s.osc1Enabled
                AudioEngine.nativeSetSynthParam(track.index, 64, if (s.osc1Enabled) 1f else 0f)
                afterEditCb?.invoke()
                build(context, parent, track, openAutomationCb, beforeEditCb, afterEditCb, onPresetApplied)
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 56).apply { bottomMargin = 4 })
        addSpinner(context, osc1Right, "Wave 1", SynthPresets.waveNames, s.osc1Wave) {
            s.osc1Wave = it
            wf1.waveType = it
            AudioEngine.nativeSetSynthParam(track.index, 0, it.toFloat())
        }
        val osc1Knobs = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        osc1Knobs.addView(makeModKnob(context, track, "Level", s.osc1Level, 6, "#8B5CF6", def.osc1Level) {
            s.osc1Level = it; AudioEngine.nativeSetSynthParam(track.index, 1, it)
        })
        osc1Knobs.addView(makeModKnob(context, track, "Coarse", s.osc1Coarse, 2, "#8B5CF6", def.osc1Coarse) {
            s.osc1Coarse = it; AudioEngine.nativeSetSynthParam(track.index, 2, it)
        })
        osc1Knobs.addView(makeModKnob(context, track, "Detune", s.osc1Detune, 3, "#8B5CF6", def.osc1Detune) {
            s.osc1Detune = it; AudioEngine.nativeSetSynthParam(track.index, 3, it)
        })
        osc1Knobs.addView(makeKnob(context, "Noise", s.osc1Noise, "#8B5CF6", def.osc1Noise) {
            s.osc1Noise = it; AudioEngine.nativeSetSynthParam(track.index, 68, it)
        })
        osc1Right.addView(osc1Knobs)
        parent.addView(splitCard(context, "OSCILLATOR 1 (Long-tap knob to Modulate)", wf1, osc1Right, 185))

        // Oscillator 2 + Sub/FM
        val wf2 = WaveformView(context).apply {
            waveType = s.osc2Wave
            fmAmount = s.fmAmount
            strokeColor = Color.parseColor("#38BDF8")
            alpha = if (s.osc2Enabled || s.subEnabled || s.noiseEnabled) 1f else 0.4f
        }
        val osc2Right = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val osc2ToggleRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        fun addOscToggleBtn(label: String, enabled: Boolean, colorHex: String, onToggle: () -> Unit) {
            osc2ToggleRow.addView(Button(context).apply {
                text = if (enabled) "$label: ON" else "$label: OFF"
                textSize = 10f
                setTextColor(Color.WHITE)
                background = cardDrawable(if (enabled) colorHex else "#1E2334", if (enabled) "#94A3B8" else "#475569", 8f)
                setOnClickListener {
                    beforeEditCb?.invoke()
                    onToggle()
                    afterEditCb?.invoke()
                    build(context, parent, track, openAutomationCb, beforeEditCb, afterEditCb, onPresetApplied)
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 56).apply { marginEnd = 6; bottomMargin = 4 })
        }
        addOscToggleBtn("Osc 2", s.osc2Enabled, "#0284C7") {
            s.osc2Enabled = !s.osc2Enabled
            AudioEngine.nativeSetSynthParam(track.index, 65, if (s.osc2Enabled) 1f else 0f)
        }
        addOscToggleBtn("Sub", s.subEnabled, "#D97706") {
            s.subEnabled = !s.subEnabled
            AudioEngine.nativeSetSynthParam(track.index, 66, if (s.subEnabled) 1f else 0f)
        }
        addOscToggleBtn("Noise", s.noiseEnabled, "#D97706") {
            s.noiseEnabled = !s.noiseEnabled
            AudioEngine.nativeSetSynthParam(track.index, 67, if (s.noiseEnabled) 1f else 0f)
        }
        osc2Right.addView(osc2ToggleRow)
        addSpinner(context, osc2Right, "Wave 2", SynthPresets.waveNames, s.osc2Wave) {
            s.osc2Wave = it
            wf2.waveType = it
            AudioEngine.nativeSetSynthParam(track.index, 4, it.toFloat())
        }
        val osc2KnobsA = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        osc2KnobsA.addView(makeModKnob(context, track, "Level", s.osc2Level, 7, "#38BDF8", def.osc2Level) {
            s.osc2Level = it; AudioEngine.nativeSetSynthParam(track.index, 5, it)
        })
        osc2KnobsA.addView(makeModKnob(context, track, "Coarse", s.osc2Coarse, 2, "#38BDF8", def.osc2Coarse) {
            s.osc2Coarse = it; AudioEngine.nativeSetSynthParam(track.index, 6, it)
        })
        osc2KnobsA.addView(makeModKnob(context, track, "Detune", s.osc2Detune, 3, "#38BDF8", def.osc2Detune) {
            s.osc2Detune = it; AudioEngine.nativeSetSynthParam(track.index, 7, it)
        })
        osc2KnobsA.addView(makeKnob(context, "Noise", s.osc2Noise, "#38BDF8", def.osc2Noise) {
            s.osc2Noise = it; AudioEngine.nativeSetSynthParam(track.index, 69, it)
        })
        val osc2KnobsB = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        osc2KnobsB.addView(makeModKnob(context, track, "Sub", s.subLevel, 8, "#F59E0B", def.subLevel) {
            s.subLevel = it; AudioEngine.nativeSetSynthParam(track.index, 8, it)
        })
        osc2KnobsB.addView(makeModKnob(context, track, "Noise", s.noiseLevel, 9, "#F59E0B", def.noiseLevel) {
            s.noiseLevel = it; AudioEngine.nativeSetSynthParam(track.index, 9, it)
        })
        osc2KnobsB.addView(makeModKnob(context, track, "FM/Fold", s.fmAmount, 4, "#F59E0B", def.fmAmount) {
            s.fmAmount = it; wf1.fmAmount = it; wf2.fmAmount = it
            AudioEngine.nativeSetSynthParam(track.index, 10, it)
        })
        osc2Right.addView(osc2KnobsA)
        osc2Right.addView(osc2KnobsB)
        parent.addView(splitCard(context, "OSCILLATOR 2 • SUB • FM", wf2, osc2Right, 295))
    }

    private fun buildFilterAndEnv(context: Context, parent: LinearLayout, track: DawTrackState) {
        val s = track.synth
        val def = defaultSynthFor(track, context)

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
        val cutoffKnob = makeModKnob(context, track, "Cutoff", s.cutoff, 0, "#8B5CF6", def.cutoff) {
            s.cutoff = it; filterCurve.cutoff = it
            AudioEngine.nativeSetSynthParam(track.index, 12, it)
        }
        val resKnob = makeModKnob(context, track, "Res", s.resonance, 1, "#8B5CF6", def.resonance) {
            s.resonance = it; filterCurve.resonance = it
            AudioEngine.nativeSetSynthParam(track.index, 13, it)
        }
        val drvKnob = makeModKnob(context, track, "Drive", s.filterDrive, 10, "#F59E0B", def.filterDrive) {
            s.filterDrive = it; AudioEngine.nativeSetSynthParam(track.index, 14, it)
        }
        filterCurve.onFilterChanged = { c, r ->
            s.cutoff = c; s.resonance = r
            cutoffKnob.value = c; resKnob.value = r
            AudioEngine.nativeSetSynthParam(track.index, 12, c)
            AudioEngine.nativeSetSynthParam(track.index, 13, r)
            afterEditCb?.invoke()
        }
        val fKnobs = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        fKnobs.addView(cutoffKnob); fKnobs.addView(resKnob); fKnobs.addView(drvKnob)
        filterRight.addView(fKnobs)
        parent.addView(splitCard(context, "FILTER (Drag graph • Long-tap knobs to Modulate)", filterCurve, filterRight, 195))

        val volEnvView = EnvelopeView(context).apply {
            title = "Volume Env"
            strokeColor = Color.parseColor("#38BDF8")
            setAdsr(s.volAttack, s.volDecay, s.volSustain, s.volRelease)
            onDragStart = { beforeEditCb?.invoke() }
        }
        val vA = makeKnob(context, "Atk", s.volAttack, "#38BDF8", def.volAttack) {
            s.volAttack = it; AudioEngine.nativeSetSynthParam(track.index, 15, it)
            volEnvView.setAdsr(s.volAttack, s.volDecay, s.volSustain, s.volRelease)
        }
        val vD = makeKnob(context, "Dec", s.volDecay, "#38BDF8", def.volDecay) {
            s.volDecay = it; AudioEngine.nativeSetSynthParam(track.index, 16, it)
            volEnvView.setAdsr(s.volAttack, s.volDecay, s.volSustain, s.volRelease)
        }
        val vS = makeKnob(context, "Sus", s.volSustain, "#38BDF8", def.volSustain) {
            s.volSustain = it; AudioEngine.nativeSetSynthParam(track.index, 17, it)
            volEnvView.setAdsr(s.volAttack, s.volDecay, s.volSustain, s.volRelease)
        }
        val vR = makeKnob(context, "Rel", s.volRelease, "#38BDF8", def.volRelease) {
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
            afterEditCb?.invoke()
        }
        val volKnobs = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        volKnobs.addView(vA); volKnobs.addView(vD); volKnobs.addView(vS); volKnobs.addView(vR)
        parent.addView(splitCard(context, "VOLUME ENVELOPE (Drag nodes on visual)", volEnvView, volKnobs, 150))

        val modEnvView = EnvelopeView(context).apply {
            title = "Mod Env"
            strokeColor = Color.parseColor("#F59E0B")
            setAdsr(s.modAttack, s.modDecay, s.modSustain, s.modRelease)
            onDragStart = { beforeEditCb?.invoke() }
        }
        val mA = makeKnob(context, "Atk", s.modAttack, "#F59E0B", def.modAttack) {
            s.modAttack = it; AudioEngine.nativeSetSynthParam(track.index, 19, it)
            modEnvView.setAdsr(s.modAttack, s.modDecay, s.modSustain, s.modRelease)
        }
        val mD = makeKnob(context, "Dec", s.modDecay, "#F59E0B", def.modDecay) {
            s.modDecay = it; AudioEngine.nativeSetSynthParam(track.index, 20, it)
            modEnvView.setAdsr(s.modAttack, s.modDecay, s.modSustain, s.modRelease)
        }
        val mS = makeKnob(context, "Sus", s.modSustain, "#F59E0B", def.modSustain) {
            s.modSustain = it; AudioEngine.nativeSetSynthParam(track.index, 21, it)
            modEnvView.setAdsr(s.modAttack, s.modDecay, s.modSustain, s.modRelease)
        }
        val mR = makeKnob(context, "Rel", s.modRelease, "#F59E0B", def.modRelease) {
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
            afterEditCb?.invoke()
        }
        val modKnobs = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        modKnobs.addView(mA); modKnobs.addView(mD); modKnobs.addView(mS); modKnobs.addView(mR)
        parent.addView(splitCard(context, "MOD ENVELOPE (Drag nodes on visual)", modEnvView, modKnobs, 150))
    }

    private fun buildLfoAndMod(context: Context, parent: LinearLayout, track: DawTrackState) {
        val s = track.synth
        val def = defaultSynthFor(track, context)

        buildLfoCard(
            context = context,
            parent = parent,
            track = track,
            title = "LFO 1",
            enabled = s.lfo1Enabled,
            wave = s.lfo1Wave,
            rate = s.lfo1Rate,
            defaultRate = def.lfo1Rate,
            amount = s.lfo1Amount,
            defaultAmount = def.lfo1Amount,
            sync = s.lfo1Sync,
            syncRateIdx = s.lfo1SyncRateIdx,
            waveParamId = 23,
            rateParamId = 24,
            enableParamId = 32,
            amountParamId = 34,
            syncParamId = 36,
            syncRateParamId = 37,
            rateAutoParamId = 8,
            onToggleEnable = { s.lfo1Enabled = !s.lfo1Enabled; s.lfo1Enabled },
            onWave = { s.lfo1Wave = it },
            onRate = { s.lfo1Rate = it },
            onAmount = { s.lfo1Amount = it },
            onToggleSync = { s.lfo1Sync = !s.lfo1Sync; s.lfo1Sync },
            onSyncRate = { s.lfo1SyncRateIdx = it }
        )

        buildLfoCard(
            context = context,
            parent = parent,
            track = track,
            title = "LFO 2",
            enabled = s.lfo2Enabled,
            wave = s.lfo2Wave,
            rate = s.lfo2Rate,
            defaultRate = def.lfo2Rate,
            amount = s.lfo2Amount,
            defaultAmount = def.lfo2Amount,
            sync = s.lfo2Sync,
            syncRateIdx = s.lfo2SyncRateIdx,
            waveParamId = 25,
            rateParamId = 26,
            enableParamId = 33,
            amountParamId = 35,
            syncParamId = 38,
            syncRateParamId = 39,
            rateAutoParamId = null,
            onToggleEnable = { s.lfo2Enabled = !s.lfo2Enabled; s.lfo2Enabled },
            onWave = { s.lfo2Wave = it },
            onRate = { s.lfo2Rate = it },
            onAmount = { s.lfo2Amount = it },
            onToggleSync = { s.lfo2Sync = !s.lfo2Sync; s.lfo2Sync },
            onSyncRate = { s.lfo2SyncRateIdx = it }
        )

        parent.addView(sectionTitle(context, "MODULATION MATRIX (8 Slots • Or long-tap any synth knob)"))
        for (slot in 0 until 8) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(10, 8, 10, 8)
                background = cardDrawable("#141824", "#2B3248", 12f)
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
            row.addView(makeKnob(context, "Depth", s.modAmounts[slot], "#8B5CF6", def.modAmounts[slot]) {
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
        val def = defaultSynthFor(track, context)
        parent.addView(sectionTitle(context, "ARPEGGIATOR"))

        val arpCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(12, 10, 12, 10)
            background = cardDrawable("#141824", "#2B3248", 14f)
        }
        val arpLeft = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        arpLeft.addView(Button(context).apply {
            text = if (s.arpEnabled) "Arpeggiator: ON" else "Arpeggiator: OFF"
            setTextColor(Color.WHITE)
            background = cardDrawable(if (s.arpEnabled) "#6D28D9" else "#1E2334", if (s.arpEnabled) "#A78BFA" else "#334155", 10f)
            setOnClickListener {
                beforeEditCb?.invoke()
                s.arpEnabled = !s.arpEnabled
                AudioEngine.nativeSetSynthParam(track.index, 27, if (s.arpEnabled) 1f else 0f)
                afterEditCb?.invoke()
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
        arpCard.addView(makeKnob(context, "Gate", s.arpGate, "#8B5CF6", def.arpGate) {
            s.arpGate = it; AudioEngine.nativeSetSynthParam(track.index, 31, it)
        })
        parent.addView(arpCard)

        parent.addView(sectionTitle(context, "SYNTH INTERNAL FX RACK (Drag ☰ or tap ↑/↓ to reorder)"))
        val fxList = DawFx.values()
        fun reorderSynthFx(fromSlot: Int, toSlot: Int) {
            if (fromSlot == toSlot || fromSlot !in 0 until 3 || toSlot !in 0 until 3) return
            beforeEditCb?.invoke()
            val movedFx = s.synthFxSlots[fromSlot]
            val movedEn = s.synthFxEnabled[fromSlot]
            val movedParams = s.synthFxParams[fromSlot].copyOf()
            if (fromSlot < toSlot) {
                for (i in fromSlot until toSlot) {
                    s.synthFxSlots[i] = s.synthFxSlots[i + 1]
                    s.synthFxEnabled[i] = s.synthFxEnabled[i + 1]
                    s.synthFxParams[i] = s.synthFxParams[i + 1]
                }
            } else {
                for (i in fromSlot downTo toSlot + 1) {
                    s.synthFxSlots[i] = s.synthFxSlots[i - 1]
                    s.synthFxEnabled[i] = s.synthFxEnabled[i - 1]
                    s.synthFxParams[i] = s.synthFxParams[i - 1]
                }
            }
            s.synthFxSlots[toSlot] = movedFx
            s.synthFxEnabled[toSlot] = movedEn
            s.synthFxParams[toSlot] = movedParams
            for (sl in 0 until 3) {
                val fx = s.synthFxSlots[sl]
                AudioEngine.nativeSetSynthFxSlot(track.index, sl, fx.id, fx != DawFx.NONE && s.synthFxEnabled[sl])
                for (p in 0 until 8) {
                    AudioEngine.nativeSetSynthFxParam(track.index, sl, p, s.synthFxParams[sl][p])
                }
            }
            afterEditCb?.invoke()
            build(context, parent, track) {}
        }
        for (slot in 0 until 3) {
            val cur = s.synthFxSlots[slot]
            val fxOn = s.synthFxEnabled[slot]
            val vis = FxVisualView(context).apply {
                fxType = cur
                params = s.synthFxParams[slot]
                alpha = if (fxOn) 1f else 0.4f
            }
            val right = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val topFxRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            val handle = TextView(context).apply {
                text = "☰"
                setTextColor(Color.parseColor("#64748B"))
                textSize = 14f
                setPadding(4, 4, 10, 4)
            }
            topFxRow.addView(handle)
            val spinWrap = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            addSpinner(context, spinWrap, "FX ${slot + 1}", fxList.map { it.displayName }, cur.ordinal) { pos ->
                val chosen = fxList[pos]
                if (s.synthFxSlots[slot] != chosen) {
                    beforeEditCb?.invoke()
                    s.synthFxSlots[slot] = chosen
                    AudioEngine.nativeSetSynthFxSlot(track.index, slot, chosen.id, chosen != DawFx.NONE && s.synthFxEnabled[slot])
                    for (p in 0 until 8) {
                        AudioEngine.nativeSetSynthFxParam(track.index, slot, p, s.synthFxParams[slot][p])
                    }
                    afterEditCb?.invoke()
                    build(context, parent, track) {}
                }
            }
            topFxRow.addView(spinWrap)
            topFxRow.addView(Button(context).apply {
                text = "↑"
                textSize = 11f
                setPadding(0, 0, 0, 0)
                setTextColor(if (slot > 0) Color.WHITE else Color.parseColor("#475569"))
                isEnabled = slot > 0
                background = cardDrawable("#1E2334", "#334155", 8f)
                setOnClickListener { reorderSynthFx(slot, slot - 1) }
            }, LinearLayout.LayoutParams(54, 54).apply { marginEnd = 4 })
            topFxRow.addView(Button(context).apply {
                text = "↓"
                textSize = 11f
                setPadding(0, 0, 0, 0)
                setTextColor(if (slot < 2) Color.WHITE else Color.parseColor("#475569"))
                isEnabled = slot < 2
                background = cardDrawable("#1E2334", "#334155", 8f)
                setOnClickListener { reorderSynthFx(slot, slot + 1) }
            }, LinearLayout.LayoutParams(54, 54).apply { marginEnd = 6 })
            if (cur != DawFx.NONE) {
                topFxRow.addView(Button(context).apply {
                    text = if (fxOn) "ON" else "OFF"
                    textSize = 10f
                    setTextColor(Color.WHITE)
                    background = cardDrawable(if (fxOn) "#6D28D9" else "#475569", if (fxOn) "#A78BFA" else "#334155", 8f)
                    setOnClickListener {
                        beforeEditCb?.invoke()
                        s.synthFxEnabled[slot] = !s.synthFxEnabled[slot]
                        AudioEngine.nativeSetSynthFxSlot(track.index, slot, cur.id, s.synthFxEnabled[slot])
                        afterEditCb?.invoke()
                        build(context, parent, track) {}
                    }
                }, LinearLayout.LayoutParams(86, 56))
            }
            right.addView(topFxRow)
            val synced = cur.supportsSync && s.synthFxParams[slot][6] >= 0.75f
            if (cur.supportsSync) {
                val syncRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                syncRow.addView(Button(context).apply {
                    text = if (synced) "Sync: ON" else "Sync: OFF"
                    textSize = 10f
                    setTextColor(Color.WHITE)
                    background = cardDrawable(if (synced) "#0284C7" else "#1E2334", if (synced) "#38BDF8" else "#475569", 8f)
                    setOnClickListener {
                        beforeEditCb?.invoke()
                        val next = if (synced) 0f else 1f
                        s.synthFxParams[slot][6] = next
                        AudioEngine.nativeSetSynthFxParam(track.index, slot, 6, next)
                        AudioEngine.nativeSetSynthFxParam(track.index, slot, 7, s.synthFxParams[slot][7])
                        afterEditCb?.invoke()
                        build(context, parent, track) {}
                    }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 56).apply { marginEnd = 8 })
                if (synced) {
                    val curIdx = (s.synthFxParams[slot][7] * 7f).roundToInt().coerceIn(0, 7)
                    addSpinner(context, syncRow, "Rate", SynthPresets.syncRateNames, curIdx) { sel ->
                        val norm = sel / 7f
                        s.synthFxParams[slot][7] = norm
                        vis.invalidate()
                        AudioEngine.nativeSetSynthFxParam(track.index, slot, 7, norm)
                    }
                }
                right.addView(syncRow)
            }
            val kRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            cur.paramNames.forEachIndexed { pid, pName ->
                if (synced && pid == 0) return@forEachIndexed
                val defFxVal = if (def.synthFxSlots[slot] == cur) def.synthFxParams[slot][pid] else DawFx.defaultParamArray()[pid]
                kRow.addView(makeKnob(context, pName.substringBefore(' '), s.synthFxParams[slot][pid], "#8B5CF6", defFxVal) { v ->
                    s.synthFxParams[slot][pid] = v
                    vis.invalidate()
                    AudioEngine.nativeSetSynthFxParam(track.index, slot, pid, v)
                })
            }
            right.addView(kRow)
            val card = splitCard(context, "SYNTH FX SLOT ${slot + 1}", vis, right, if (cur.supportsSync) 195 else 160)
            handle.setOnTouchListener { _, ev ->
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                    val clip = ClipData.newPlainText("SYNTH_FX_REORDER", "SYNTH_FX_REORDER:$slot")
                    card.startDragAndDrop(clip, View.DragShadowBuilder(card), null, 0)
                    true
                } else false
            }
            card.setOnDragListener { _, event ->
                when (event.action) {
                    DragEvent.ACTION_DRAG_STARTED -> {
                        event.clipDescription?.label?.toString() == "SYNTH_FX_REORDER"
                    }
                    DragEvent.ACTION_DRAG_ENTERED -> {
                        card.background = cardDrawable("#1E293B", "#38BDF8", 14f)
                        true
                    }
                    DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                        card.background = cardDrawable("#141824", "#2B3248", 14f)
                        true
                    }
                    DragEvent.ACTION_DROP -> {
                        card.background = cardDrawable("#141824", "#2B3248", 14f)
                        val payload = event.clipData?.getItemAt(0)?.text?.toString() ?: return@setOnDragListener false
                        if (payload.startsWith("SYNTH_FX_REORDER:")) {
                            val fromSlot = payload.removePrefix("SYNTH_FX_REORDER:").toIntOrNull() ?: return@setOnDragListener false
                            reorderSynthFx(fromSlot, slot)
                            true
                        } else false
                    }
                    else -> true
                }
            }
            parent.addView(card)
        }
    }

    private fun buildLfoCard(
        context: Context,
        parent: LinearLayout,
        track: DawTrackState,
        title: String,
        enabled: Boolean,
        wave: Int,
        rate: Float,
        defaultRate: Float,
        amount: Float,
        defaultAmount: Float,
        sync: Boolean,
        syncRateIdx: Int,
        waveParamId: Int,
        rateParamId: Int,
        enableParamId: Int,
        amountParamId: Int,
        syncParamId: Int,
        syncRateParamId: Int,
        rateAutoParamId: Int?,
        onToggleEnable: () -> Boolean,
        onWave: (Int) -> Unit,
        onRate: (Float) -> Unit,
        onAmount: (Float) -> Unit,
        onToggleSync: () -> Boolean,
        onSyncRate: (Int) -> Unit
    ) {
        val vis = LfoView(context).apply {
            this.title = title
            this.lfoWave = wave
            this.rate = rate
            this.amount = amount
            this.syncEnabled = sync
            this.syncRateIdx = syncRateIdx
            alpha = if (enabled) 1f else 0.4f
        }
        val right = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val topRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        topRow.addView(Button(context).apply {
            text = if (enabled) "$title: ON" else "$title: OFF"
            textSize = 11f
            setTextColor(Color.WHITE)
            background = cardDrawable(if (enabled) "#6D28D9" else "#1E2334", if (enabled) "#A78BFA" else "#475569", 10f)
            setOnClickListener {
                beforeEditCb?.invoke()
                val next = onToggleEnable()
                AudioEngine.nativeSetSynthParam(track.index, enableParamId, if (next) 1f else 0f)
                afterEditCb?.invoke()
                build(context, parent, track) {}
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 60).apply { marginEnd = 8 })
        topRow.addView(Button(context).apply {
            text = if (sync) "Sync: ON" else "Sync: OFF"
            textSize = 11f
            setTextColor(Color.WHITE)
            background = cardDrawable(if (sync) "#0284C7" else "#1E2334", if (sync) "#38BDF8" else "#475569", 10f)
            setOnClickListener {
                beforeEditCb?.invoke()
                val next = onToggleSync()
                AudioEngine.nativeSetSynthParam(track.index, syncParamId, if (next) 1f else 0f)
                afterEditCb?.invoke()
                build(context, parent, track) {}
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 60))
        right.addView(topRow)

        addSpinner(context, right, "Wave", SynthPresets.lfoWaves, wave) {
            onWave(it)
            vis.lfoWave = it
            AudioEngine.nativeSetSynthParam(track.index, waveParamId, it.toFloat())
        }
        if (sync) {
            addSpinner(context, right, "Rate", SynthPresets.syncRateNames, syncRateIdx) {
                onSyncRate(it)
                vis.syncRateIdx = it
                AudioEngine.nativeSetSynthParam(track.index, syncRateParamId, it.toFloat())
            }
        }
        val knobsRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        if (!sync) {
            val rateKnob = if (rateAutoParamId != null) {
                makeAutoKnob(context, "Rate", rate, "#A78BFA", rateAutoParamId, defaultRate) {
                    onRate(it)
                    vis.rate = it
                    AudioEngine.nativeSetSynthParam(track.index, rateParamId, it)
                }
            } else {
                makeKnob(context, "Rate", rate, "#A78BFA", defaultRate) {
                    onRate(it)
                    vis.rate = it
                    AudioEngine.nativeSetSynthParam(track.index, rateParamId, it)
                }
            }
            knobsRow.addView(rateKnob)
        }
        knobsRow.addView(makeKnob(context, "Amount", amount, "#38BDF8", defaultAmount) {
            onAmount(it)
            vis.amount = it
            AudioEngine.nativeSetSynthParam(track.index, amountParamId, it)
        })
        right.addView(knobsRow)
        parent.addView(splitCard(context, title, vis, right, 210))
    }

    private fun cardDrawable(fillHex: String, strokeHex: String, radius: Float): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            setStroke(2, Color.parseColor(strokeHex))
            cornerRadius = radius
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
            setPadding(12, 10, 12, 12)
            background = cardDrawable("#141824", "#2B3248", 14f)
        }
        wrapper.addView(TextView(context).apply {
            text = title
            setTextColor(Color.parseColor("#A78BFA"))
            textSize = 11f
            setPadding(0, 0, 0, 8)
        })
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(leftVisual, LinearLayout.LayoutParams(0, heightPx, 0.44f).apply { marginEnd = 10 })
        row.addView(rightControls, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.56f))
        wrapper.addView(row)
        wrapper.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 10 }
        return wrapper
    }

    private fun makeKnob(
        context: Context,
        label: String,
        initVal: Float,
        colorHex: String,
        defVal: Float = 0.5f,
        onChange: (Float) -> Unit
    ): RotaryKnobView {
        return RotaryKnobView(context).apply {
            this.label = label
            this.defaultValue = defVal
            this.value = initVal
            this.accentColor = Color.parseColor(colorHex)
            this.onDragStart = { beforeEditCb?.invoke() }
            this.onValueChanged = { v ->
                onChange(v)
                afterEditCb?.invoke()
            }
        }
    }

    private fun makeAutoKnob(
        context: Context,
        label: String,
        initVal: Float,
        colorHex: String,
        autoParamId: Int,
        defVal: Float = 0.5f,
        onChange: (Float) -> Unit
    ): RotaryKnobView {
        return RotaryKnobView(context).apply {
            this.label = label
            this.defaultValue = defVal
            this.value = initVal
            this.accentColor = Color.parseColor(colorHex)
            this.onDragStart = { beforeEditCb?.invoke() }
            this.onValueChanged = { v ->
                onChange(v)
                afterEditCb?.invoke()
            }
            this.onLongTap = { anchor ->
                val popup = PopupMenu(context, anchor)
                popup.menu.add(0, 99, 0, "Set Automation: ${AutomationParams.names.getOrElse(autoParamId) { label }}")
                popup.setOnMenuItemClickListener {
                    openAutomationCb?.invoke(autoParamId)
                    true
                }
                popup.show()
            }
        }
    }

    private fun makeModKnob(
        context: Context,
        track: DawTrackState,
        label: String,
        initVal: Float,
        targetId: Int,
        colorHex: String,
        defVal: Float = 0.5f,
        onChange: (Float) -> Unit
    ): RotaryKnobView {
        val s = track.synth
        val activeSlot = (0 until 8).firstOrNull { s.modTargets[it] == targetId && s.modSources[it] > 0 }
        val autoParamId = when (targetId) {
            0 -> 2; 1 -> 3; 10 -> 4; 4 -> 5; 6 -> 6; 7 -> 7; else -> -1
        }
        return RotaryKnobView(context).apply {
            this.label = label
            this.defaultValue = defVal
            this.value = initVal
            this.accentColor = Color.parseColor(colorHex)
            this.modBadge = activeSlot?.let { SynthPresets.modSources[s.modSources[it]] }
            this.onDragStart = { beforeEditCb?.invoke() }
            this.onValueChanged = { v ->
                onChange(v)
                afterEditCb?.invoke()
            }
            this.onLongTap = { anchor ->
                val popup = PopupMenu(context, anchor)
                if (autoParamId >= 0) {
                    popup.menu.add(0, 99, 0, "Set Automation: ${AutomationParams.names[autoParamId]}")
                }
                SynthPresets.modSources.forEachIndexed { srcId, srcName ->
                    popup.menu.add(0, srcId, srcId + 1, if (srcId == 0) "Clear Modulation" else "Assign $srcName -> $label")
                }
                popup.setOnMenuItemClickListener { item ->
                    if (item.itemId == 99 && autoParamId >= 0) {
                        openAutomationCb?.invoke(autoParamId)
                        return@setOnMenuItemClickListener true
                    }
                    beforeEditCb?.invoke()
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
                    afterEditCb?.invoke()
                    true
                }
                popup.show()
            }
        }
    }

    private fun sectionTitle(context: Context, text: String): TextView = TextView(context).apply {
        this.text = text
        setTextColor(Color.parseColor("#A78BFA"))
        textSize = 11f
        setPadding(0, 6, 0, 6)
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
            var lastSel = selected.coerceIn(0, options.size - 1)
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, options)
            setSelection(lastSel)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    if (pos != lastSel) {
                        lastSel = pos
                        beforeEditCb?.invoke()
                        onSelect(pos)
                        afterEditCb?.invoke()
                    }
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
        parent.addView(row)
    }
}
