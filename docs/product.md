# Dove — Lightweight Android Tablet DAW

## 1. Overview & Vision
**Dove** is a minimalistic, ultra-low-latency Digital Audio Workstation (DAW) built specifically for Android tablets and USB MIDI controllers. It combines a real-time C++20/Oboe audio engine with a clean, tap-friendly touch interface, tactile instrument/effect UIs, and zero-compromise performance.

---

## 2. Core DAW Features
- **Transport & Clock:** Play, Pause, Stop, Record, Loop toggle, BPM (40–240), Time Signature (4/4, 3/4, 6/8), Metronome (click track + count-in).
- **Track View (Timeline):**
  - Multi-track horizontal arrangement view designed for finger tapping.
  - Tap empty space to create a MIDI region; tap a region to open the Piano Roll or Drum Grid.
  - Per-track controls: Instrument selector, Volume fader, Pan knob, Mute (`M`), Solo (`S`), Record Arm (`R`), and FX Rack button.
- **Track Automation:**
  - Expandable automation lanes per track for **Volume**, **Pan**, **Mute**, and any **Instrument / FX parameter** (e.g., Filter Cutoff, Reverb Mix, Delay Feedback).
  - Tap on an automation lane to add/drag breakpoints with smooth linear interpolation.
  - Real-time automation recording (Write/Latch) from knob/fader movements or MIDI CC.
- **MIDI & Recording:**
  - Plug-and-play USB MIDI keyboard/controller support (`android.media.midi.MidiManager`).
  - Real-time MIDI recording into track clips with optional grid quantization (1/4, 1/8, 1/16, Off).
  - On-screen multi-touch piano keyboard and 4×4 drum pad controller.
- **Project Management:** Save/load projects (JSON/binary), export mixdown to stereo WAV.

---

## 3. C++20 Real-Time Audio Engine (`libdove_engine`)
- **Audio I/O:** Google **Oboe** (`AAudio` exclusive low-latency mode, float32 stereo, `OpenSL ES` fallback).
- **Lock-Free Architecture:**
  - Lock-free SPSC ring buffers for UI/MIDI → Audio thread communication.
  - Pre-allocated voice pools and audio buffers (zero heap allocations in `onAudioReady`).
- **Audio Graph:**
  - Per-track Instrument → Per-track Insert FX Chain (up to 4 slots) → Track Gain/Pan → Master Bus → Master FX (EQ / Compressor / Limiter).

---

## 4. Virtual Instruments (VST-Style)

### 4.1 Dove Grand (Piano)
- **Source:** Pre-configured to use the `Piano1.ins` sample set (`/sdcard/Music/PianoOne_SampleSet/Piano1.ins`).
- **Features:** 88-key mapping (A0–C8), sustain pedal (CC 64), velocity response, stereo width, and sympathetic resonance/brightness tone control.

### 4.2 Dove PolySynth (Unified Multi-Engine Synthesizer)
A single powerhouse synthesizer with 4 selectable synthesis architectures:
- **Analog (VA):** Dual detuned oscillators (Saw, Square, Triangle, Sine), sub-oscillator, analog-modeled ladder low-pass filter with resonance & drive.
- **Digital (FM / Wavetable):** 2-operator / 4-operator FM routing + morphable wavetable oscillator for crystalline bells, pads, and leads.
- **Subtractive:** Rich harmonic source → multi-mode filter (LP/HP/BP) → dual ADSR envelopes (Amp + Filter) + LFO modulation matrix.
- **Additive:** 16-harmonic drawbar/partial editor for organ, chime, and evolving spectral timbres.

### 4.3 Dove Sampler (Multi-Instrument Sample Player)
- Plays high-quality **SFZ / WAV** sample sets for:
  - **Strings** (Violin, Cello, Ensemble)
  - **Brass** (Trumpet, French Horn, Brass Section)
  - **Percussion** (Marimba, Timpani, Congas, Shakers)
  - **Drums** (Acoustic Kit)
  - **Guitars** (Acoustic Nylon/Steel, Clean Electric)
  - **Ethnic Instruments** (Oud, Sitar,Ney/Flute, Koto)
- Includes a built-in **Sample Pack Manager** to browse/import CC0/open-source sample packs.

### 4.4 Dove Pads (16-Pad Drum & One-Shot Instrument)
- 4×4 velocity-sensitive pad grid.
- Users can assign any WAV sample to any pad.
- Per-pad controls: Level, Pan, Pitch/Tune, Decay, and Choke Group (e.g., closed hi-hat cuts open hi-hat).

---

## 5. Audio Effects Suite (Insert & Master FX)
Each effect has a dedicated, minimalistic, hardware-inspired UI:
1. **Dove Verb (Reverb):** Room Size, Damping, Pre-Delay, Stereo Width, Wet/Dry Mix.
2. **Dove Echo (Delay):** Delay Time (ms or BPM-synced 1/4, 1/8, dotted 1/8), Feedback, High-Cut Filter, Ping-Pong toggle, Mix.
3. **Dove Comp (Compressor):** Threshold, Ratio, Attack, Release, Makeup Gain, live Gain Reduction (GR) meter.
4. **Dove EQ (4-Band Parametric EQ):** Interactive frequency response curve with Low Shelf, 2× Parametric Peak bands, and High Shelf.
5. **Dove Chorus:** Rate, Depth, Feedback, Stereo Spread, Mix.
6. **Dove Flanger:** Rate, Depth, Feedback, Manual Delay, Mix.

---

## 6. Development Roadmap
1. **Phase 1 — Core DAW Foundation:** Rebrand to **Dove**, multi-track C++ mixer & transport/sequencer, Track View UI, Piano Roll editor.
2. **Phase 2 — Instruments:** Integrate **Dove Grand** (`Piano1.ins`), build **Dove PolySynth** (Analog/Digital/Subtractive/Additive), and **Dove Pads**.
3. **Phase 3 — Effects Suite:** Implement C++ DSP effects (**Dove Verb**, **Dove Echo**, **Dove Comp**, **Dove EQ**, **Dove Chorus**, **Dove Flanger**) and their custom UIs.
4. **Phase 4 — Dove Sampler & Sample Packs:** Add multi-instrument SFZ/WAV support and source/bundle high-quality CC0 sample sets for Strings, Brass, Percussion, Drums, Guitars, and Ethnic instruments.
