#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include "DspEffects.h"

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

enum class OscWave : int {
    Sine = 0,
    Triangle = 1,
    Saw = 2,
    Square = 3,
    SuperSaw = 4,
    PWM = 5,
    Formant = 6,
    BellFM = 7,
    Organ = 8,
    Wavefold = 9
};

enum class FilterModel : int {
    LP12 = 0,
    LP24 = 1,
    HP12 = 2,
    HP24 = 3,
    BandPass = 4,
    Notch = 5,
    Acid303 = 6,
    WarmVintage = 7,
    Formant = 8,
    AiryShelf = 9
};

enum class ModSource : int {
    None = 0,
    LFO1 = 1,
    LFO2 = 2,
    ModEnv = 3,
    Velocity = 4
};

enum class ModTarget : int {
    Cutoff = 0,
    Resonance = 1,
    Pitch = 2,
    Detune = 3,
    FM = 4,
    Amp = 5,
    Osc1Level = 6,
    Osc2Level = 7,
    SubLevel = 8,
    NoiseLevel = 9,
    Drive = 10,
    Pan = 11
};

struct ModSlot {
    ModSource source = ModSource::None;
    ModTarget target = ModTarget::Cutoff;
    float amount = 0.0f; // -1..1
};

class PolySynth {
public:
    static constexpr int kMaxVoices = 16;

    // Oscillators
    bool osc1Enabled = true;
    OscWave osc1Wave = OscWave::SuperSaw;
    float osc1Level = 0.85f;
    float osc1Coarse = 0.0f; // semitones -24..+24
    float osc1Detune = 0.15f;
    float osc1Noise = 0.0f;

    bool osc2Enabled = true;
    OscWave osc2Wave = OscWave::Saw;
    float osc2Level = 0.6f;
    float osc2Coarse = 0.0f;
    float osc2Detune = 0.25f;
    float osc2Noise = 0.0f;

    bool subEnabled = true;
    float subLevel = 0.25f;
    bool noiseEnabled = true;
    float noiseLevel = 0.05f;
    float fmAmount = 0.2f;
    float pulseWidth = 0.5f;

    // Filter
    FilterModel filterModel = FilterModel::LP24;
    float cutoff = 0.72f;
    float resonance = 0.28f;
    float filterDrive = 0.15f;

    // Volume ADSR
    float volAttack = 0.01f;
    float volDecay = 0.35f;
    float volSustain = 0.72f;
    float volRelease = 0.4f;

    // Mod ADSR
    float modAttack = 0.01f;
    float modDecay = 0.45f;
    float modSustain = 0.2f;
    float modRelease = 0.3f;

    // 2x LFO
    bool lfo1Enabled = true;
    int lfo1Wave = 0; // 0=Sin,1=Tri,2=Saw,3=Sqr,4=S&H
    float lfo1Rate = 2.5f; // Hz
    float lfo1Amount = 1.0f;
    bool lfo1Sync = false;
    int lfo1SyncRateIdx = 4; // 0=4, 1=2, 2=1, 3=1/2, 4=1/4, 5=1/8, 6=1/16, 7=1/32
    bool lfo2Enabled = true;
    int lfo2Wave = 1;
    float lfo2Rate = 0.8f;
    float lfo2Amount = 1.0f;
    bool lfo2Sync = false;
    int lfo2SyncRateIdx = 3; // 1/2

    // 8 Mod Matrix Slots
    std::array<ModSlot, 8> modMatrix{{
        {ModSource::ModEnv, ModTarget::Cutoff, 0.35f},
        {ModSource::LFO1, ModTarget::Cutoff, 0.0f},
        {ModSource::LFO2, ModTarget::Pitch, 0.0f},
        {ModSource::Velocity, ModTarget::Cutoff, 0.25f},
        {ModSource::None, ModTarget::Osc1Level, 0.0f},
        {ModSource::None, ModTarget::Osc2Level, 0.0f},
        {ModSource::None, ModTarget::SubLevel, 0.0f},
        {ModSource::None, ModTarget::Drive, 0.0f}
    }};

    // Arpeggiator
    bool arpEnabled = false;
    int arpMode = 0;     // 0=Up, 1=Down, 2=UpDown, 3=Random, 4=Chord
    int arpRateIdx = 6;  // 0=4, 1=2, 2=1, 3=1/2, 4=1/4, 5=1/8, 6=1/16, 7=1/32
    int arpOctaves = 2;  // 1..4
    float arpGate = 0.65f;

    // Built-in Synth FX Chain (3 slots)
    std::array<FxSlot, 3> synthFx;

    void init(int sampleRate) {
        for (auto& slot : synthFx) slot.init(sampleRate);
    }

    void setParam(int id, float value) {
        switch (id) {
            case 0: osc1Wave = static_cast<OscWave>(std::clamp(static_cast<int>(value), 0, 9)); break;
            case 1: osc1Level = std::clamp(value, 0.0f, 1.0f); break;
            case 2: osc1Coarse = std::round((value - 0.5f) * 48.0f); break;
            case 3: osc1Detune = std::clamp(value, 0.0f, 1.0f); break;
            case 4: osc2Wave = static_cast<OscWave>(std::clamp(static_cast<int>(value), 0, 9)); break;
            case 5: osc2Level = std::clamp(value, 0.0f, 1.0f); break;
            case 6: osc2Coarse = std::round((value - 0.5f) * 48.0f); break;
            case 7: osc2Detune = std::clamp(value, 0.0f, 1.0f); break;
            case 8: subLevel = std::clamp(value, 0.0f, 1.0f); break;
            case 9: noiseLevel = std::clamp(value, 0.0f, 1.0f); break;
            case 10: fmAmount = std::clamp(value, 0.0f, 1.0f); break;
            case 11: filterModel = static_cast<FilterModel>(std::clamp(static_cast<int>(value), 0, 9)); break;
            case 12: cutoff = std::clamp(value, 0.0f, 1.0f); break;
            case 13: resonance = std::clamp(value, 0.0f, 1.0f); break;
            case 14: filterDrive = std::clamp(value, 0.0f, 1.0f); break;
            case 15: volAttack = 0.002f + value * 2.0f; break;
            case 16: volDecay = 0.01f + value * 2.5f; break;
            case 17: volSustain = std::clamp(value, 0.0f, 1.0f); break;
            case 18: volRelease = 0.01f + value * 3.0f; break;
            case 19: modAttack = 0.002f + value * 2.0f; break;
            case 20: modDecay = 0.01f + value * 2.5f; break;
            case 21: modSustain = std::clamp(value, 0.0f, 1.0f); break;
            case 22: modRelease = 0.01f + value * 3.0f; break;
            case 23: lfo1Wave = std::clamp(static_cast<int>(value), 0, 4); break;
            case 24: lfo1Rate = 0.1f + value * 18.0f; break;
            case 25: lfo2Wave = std::clamp(static_cast<int>(value), 0, 4); break;
            case 26: lfo2Rate = 0.1f + value * 18.0f; break;
            case 27: arpEnabled = value >= 0.5f; if (!arpEnabled) releaseArpNotes(); break;
            case 28: arpMode = std::clamp(static_cast<int>(value), 0, 4); break;
            case 29: arpRateIdx = std::clamp(static_cast<int>(value), 0, 7); break;
            case 30: arpOctaves = std::clamp(static_cast<int>(value), 1, 4); break;
            case 31: arpGate = std::clamp(value, 0.1f, 0.95f); break;
            case 32: lfo1Enabled = value >= 0.5f; break;
            case 33: lfo2Enabled = value >= 0.5f; break;
            case 34: lfo1Amount = std::clamp(value, 0.0f, 1.0f); break;
            case 35: lfo2Amount = std::clamp(value, 0.0f, 1.0f); break;
            case 36: lfo1Sync = value >= 0.5f; break;
            case 37: lfo1SyncRateIdx = std::clamp(static_cast<int>(value), 0, 7); break;
            case 38: lfo2Sync = value >= 0.5f; break;
            case 39: lfo2SyncRateIdx = std::clamp(static_cast<int>(value), 0, 7); break;
            case 64: osc1Enabled = value >= 0.5f; break;
            case 65: osc2Enabled = value >= 0.5f; break;
            case 66: subEnabled = value >= 0.5f; break;
            case 67: noiseEnabled = value >= 0.5f; break;
            case 68: osc1Noise = std::clamp(value, 0.0f, 1.0f); break;
            case 69: osc2Noise = std::clamp(value, 0.0f, 1.0f); break;
            default: {
                if (id >= 40 && id < 64) {
                    int slot = (id - 40) / 3;
                    int field = (id - 40) % 3;
                    if (field == 0) modMatrix[slot].source = static_cast<ModSource>(std::clamp(static_cast<int>(value), 0, 4));
                    else if (field == 1) modMatrix[slot].target = static_cast<ModTarget>(std::clamp(static_cast<int>(value), 0, 11));
                    else modMatrix[slot].amount = std::clamp(value * 2.0f - 1.0f, -1.0f, 1.0f);
                }
                break;
            }
        }
    }

    void noteOn(int note, int velocity, int sampleRate) {
        if (arpEnabled) {
            if (std::find(mHeldNotes.begin(), mHeldNotes.end(), note) == mHeldNotes.end()) {
                mHeldNotes.push_back(note);
                std::sort(mHeldNotes.begin(), mHeldNotes.end());
            }
            mLastArpVel = velocity;
            return;
        }
        triggerVoice(note, velocity, sampleRate);
    }

    void noteOff(int note) {
        if (arpEnabled) {
            mHeldNotes.erase(std::remove(mHeldNotes.begin(), mHeldNotes.end(), note), mHeldNotes.end());
            if (mHeldNotes.empty()) releaseArpNotes();
            return;
        }
        releaseVoice(note);
    }

    void allNotesOff() {
        mHeldNotes.clear();
        mLastArpNote = -1;
        for (auto& v : mVoices) v.active = false;
    }

    void process(float* left, float* right, int numFrames, int sr, float bpm = 120.0f) {
        if (arpEnabled && !mHeldNotes.empty()) {
            stepArp(numFrames, sr, bpm);
        }

        // Step global LFOs
        static constexpr double kSyncBeats[8] = {16.0, 8.0, 4.0, 2.0, 1.0, 0.5, 0.25, 0.125};
        double effBpm = std::max(40.0f, bpm);
        double lfo1Hz = lfo1Sync ? ((effBpm / 60.0) / kSyncBeats[std::clamp(lfo1SyncRateIdx, 0, 7)]) : lfo1Rate;
        double lfo2Hz = lfo2Sync ? ((effBpm / 60.0) / kSyncBeats[std::clamp(lfo2SyncRateIdx, 0, 7)]) : lfo2Rate;
        double lfo1Inc = lfo1Hz / sr;
        double lfo2Inc = lfo2Hz / sr;
        float lfo1Val = lfo1Enabled ? evalLfo(mLfo1Phase, lfo1Wave, mRng) * lfo1Amount : 0.0f;
        float lfo2Val = lfo2Enabled ? evalLfo(mLfo2Phase, lfo2Wave, mRng) * lfo2Amount : 0.0f;
        mLfo1Phase += lfo1Inc * numFrames;
        if (mLfo1Phase >= 1.0) mLfo1Phase -= std::floor(mLfo1Phase);
        mLfo2Phase += lfo2Inc * numFrames;
        if (mLfo2Phase >= 1.0) mLfo2Phase -= std::floor(mLfo2Phase);

        float vAtk = 1.0f / std::max(1.0f, volAttack * sr);
        float vDec = 1.0f / std::max(1.0f, volDecay * sr);
        float vRel = 1.0f / std::max(1.0f, volRelease * sr);
        float mAtk = 1.0f / std::max(1.0f, modAttack * sr);
        float mDec = 1.0f / std::max(1.0f, modDecay * sr);
        float mRel = 1.0f / std::max(1.0f, modRelease * sr);

        std::array<float, 2048> synthL{};
        std::array<float, 2048> synthR{};
        int frames = std::min(numFrames, 2048);

        for (auto& v : mVoices) {
            if (!v.active) continue;

            for (int i = 0; i < frames; ++i) {
                // Volume Env
                stepEnv(v.volEnv, v.volStage, vAtk, vDec, volSustain, vRel);
                if (v.volStage == 4) { v.active = false; break; }
                // Mod Env
                stepEnv(v.modEnv, v.modStage, mAtk, mDec, modSustain, mRel);

                // Mod matrix evaluation
                float modCut = 0.0f, modRes = 0.0f, modPitch = 0.0f, modDet = 0.0f, modFm = 0.0f, modAmp = 0.0f;
                float modOsc1 = 0.0f, modOsc2 = 0.0f, modSub = 0.0f, modNse = 0.0f, modDrv = 0.0f, modPan = 0.0f;
                for (const auto& m : modMatrix) {
                    if (m.source == ModSource::None || std::abs(m.amount) < 0.001f) continue;
                    float src = 0.0f;
                    switch (m.source) {
                        case ModSource::LFO1: src = lfo1Val; break;
                        case ModSource::LFO2: src = lfo2Val; break;
                        case ModSource::ModEnv: src = v.modEnv; break;
                        case ModSource::Velocity: src = v.velocity; break;
                        default: break;
                    }
                    float val = src * m.amount;
                    switch (m.target) {
                        case ModTarget::Cutoff: modCut += val * 0.5f; break;
                        case ModTarget::Resonance: modRes += val * 0.4f; break;
                        case ModTarget::Pitch: modPitch += val * 2.0f; break;
                        case ModTarget::Detune: modDet += val * 0.5f; break;
                        case ModTarget::FM: modFm += val * 0.6f; break;
                        case ModTarget::Amp: modAmp += val * 0.5f; break;
                        case ModTarget::Osc1Level: modOsc1 += val * 0.7f; break;
                        case ModTarget::Osc2Level: modOsc2 += val * 0.7f; break;
                        case ModTarget::SubLevel: modSub += val * 0.7f; break;
                        case ModTarget::NoiseLevel: modNse += val * 0.5f; break;
                        case ModTarget::Drive: modDrv += val * 0.6f; break;
                        case ModTarget::Pan: modPan += val * 0.8f; break;
                    }
                }

                float fm = std::clamp(fmAmount + modFm, 0.0f, 1.5f);
                double pitchMult = std::pow(2.0, modPitch / 12.0);
                double f1 = v.freq * std::pow(2.0, osc1Coarse / 12.0) * pitchMult;
                double f2 = v.freq * std::pow(2.0, osc2Coarse / 12.0) * pitchMult;
                double det = std::clamp(osc2Detune + modDet, 0.0f, 1.0f);

                double inc1 = f1 / sr;
                double inc1b = (f1 * (1.0 + osc1Detune * 0.012)) / sr;
                double inc2 = (f2 * (1.0 + det * 0.018)) / sr;
                double incSub = (v.freq * 0.5 * pitchMult) / sr;

                float s1 = osc1Enabled ? (renderWave(v.p1, v.p1b, osc1Wave, fm, pulseWidth) + nextNoise(mRng) * osc1Noise) : 0.0f;
                float s2 = osc2Enabled ? (renderWave(v.p2, v.p1b, osc2Wave, fm, pulseWidth) + nextNoise(mRng) * osc2Noise) : 0.0f;
                float sub = subEnabled ? static_cast<float>(std::sin(2.0 * M_PI * v.pSub)) : 0.0f;
                float nse = noiseEnabled ? nextNoise(mRng) : 0.0f;

                float l1 = osc1Enabled ? std::clamp(osc1Level + modOsc1, 0.0f, 1.2f) : 0.0f;
                float l2 = osc2Enabled ? std::clamp(osc2Level + modOsc2, 0.0f, 1.2f) : 0.0f;
                float lSub = subEnabled ? std::clamp(subLevel + modSub, 0.0f, 1.2f) : 0.0f;
                float lNse = noiseEnabled ? std::clamp(noiseLevel + modNse, 0.0f, 1.0f) : 0.0f;
                float raw = s1 * l1 + s2 * l2 + sub * lSub + nse * lNse;
                float effDrv = std::clamp(filterDrive + modDrv, 0.0f, 1.2f);
                if (effDrv > 0.02f) {
                    raw = std::tanh(raw * (1.0f + effDrv * 4.0f));
                }

                float effCut = std::clamp(cutoff + modCut, 0.02f, 0.99f);
                float effRes = std::clamp(resonance + modRes, 0.0f, 0.96f);
                float fc = 60.0f + std::pow(effCut, 2.6f) * 16500.0f;
                float f = std::min(0.88f, 2.0f * std::sin(static_cast<float>(M_PI) * fc / sr));
                float q = std::max(0.08f, 1.0f - effRes * 0.9f);

                float filtered = applyFilter(v, raw, f, q);

                float amp = std::max(0.0f, 1.0f + modAmp);
                float effPan = std::clamp(v.pan + modPan, -1.0f, 1.0f);
                float outS = filtered * v.volEnv * v.velocity * amp * 0.28f;
                synthL[i] += outS * (1.0f - effPan * 0.35f);
                synthR[i] += outS * (1.0f + effPan * 0.35f);

                v.p1 += inc1;   if (v.p1 >= 1.0) v.p1 -= 1.0;
                v.p1b += inc1b; if (v.p1b >= 1.0) v.p1b -= 1.0;
                v.p2 += inc2;   if (v.p2 >= 1.0) v.p2 -= 1.0;
                v.pSub += incSub; if (v.pSub >= 1.0) v.pSub -= 1.0;
            }
        }

        for (auto& slot : synthFx) {
            slot.process(synthL.data(), synthR.data(), frames, sr, bpm);
        }

        for (int i = 0; i < frames; ++i) {
            left[i] += synthL[i];
            right[i] += synthR[i];
        }
    }

private:
    struct Voice {
        bool active = false;
        int note = 60;
        float velocity = 1.0f;
        float pan = 0.0f;
        double freq = 440.0;
        double p1 = 0.0, p1b = 0.0, p2 = 0.0, pSub = 0.0;
        float volEnv = 0.0f; int volStage = 0; // 0=A,1=D,2=S,3=R,4=Done
        float modEnv = 0.0f; int modStage = 0;
        float lp1 = 0.0f, bp1 = 0.0f, lp2 = 0.0f, bp2 = 0.0f;
    };

    std::array<Voice, kMaxVoices> mVoices{};
    double mLfo1Phase = 0.0;
    double mLfo2Phase = 0.0;
    uint32_t mRng = 987654321u;

    // Arp state
    std::vector<int> mHeldNotes;
    double mArpTimer = 0.0;
    int mArpStepIdx = 0;
    int mArpDir = 1;
    int mLastArpNote = -1;
    int mLastArpVel = 100;
    bool mArpGateOpen = false;

    void triggerVoice(int note, int velocity, int /*sr*/) {
        Voice* v = nullptr;
        for (auto& vc : mVoices) {
            if (!vc.active) { v = &vc; break; }
        }
        if (!v) v = &mVoices[0];

        v->active = true;
        v->note = note;
        v->velocity = velocity / 127.0f;
        v->pan = ((note - 60) / 48.0f) * 0.25f;
        v->freq = 440.0 * std::pow(2.0, (note - 69) / 12.0);
        v->p1 = 0.0; v->p1b = 0.15; v->p2 = 0.3; v->pSub = 0.0;
        v->volEnv = 0.0f; v->volStage = 0;
        v->modEnv = 0.0f; v->modStage = 0;
        v->lp1 = v->bp1 = v->lp2 = v->bp2 = 0.0f;
    }

    void releaseVoice(int note) {
        for (auto& v : mVoices) {
            if (v.active && v.note == note && v.volStage != 3) {
                v.volStage = 3;
                v.modStage = 3;
            }
        }
    }

    void releaseArpNotes() {
        if (mLastArpNote >= 0) {
            releaseVoice(mLastArpNote);
            mLastArpNote = -1;
        }
        for (auto& v : mVoices) {
            if (v.active && v.volStage != 3) { v.volStage = 3; v.modStage = 3; }
        }
    }

    void stepArp(int numFrames, int sr, float bpm) {
        static constexpr double divTable[8] = {16.0, 8.0, 4.0, 2.0, 1.0, 0.5, 0.25, 0.125};
        double stepSec = (60.0 / std::max(40.0f, bpm)) * divTable[std::clamp(arpRateIdx, 0, 7)];
        double dt = static_cast<double>(numFrames) / sr;
        mArpTimer += dt;

        if (mArpGateOpen && mArpTimer >= stepSec * arpGate) {
            mArpGateOpen = false;
            if (mLastArpNote >= 0) {
                releaseVoice(mLastArpNote);
                mLastArpNote = -1;
            }
        }

        if (mArpTimer >= stepSec) {
            mArpTimer -= stepSec;
            if (mLastArpNote >= 0) releaseVoice(mLastArpNote);

            if (arpMode == 4) { // Chord
                for (int n : mHeldNotes) triggerVoice(n, mLastArpVel, sr);
                mArpGateOpen = true;
                return;
            }

            int totalSteps = static_cast<int>(mHeldNotes.size()) * arpOctaves;
            if (totalSteps <= 0) return;

            int idx = 0;
            if (arpMode == 0) { // Up
                idx = mArpStepIdx % totalSteps;
                mArpStepIdx = (mArpStepIdx + 1) % totalSteps;
            } else if (arpMode == 1) { // Down
                idx = (totalSteps - 1) - (mArpStepIdx % totalSteps);
                mArpStepIdx = (mArpStepIdx + 1) % totalSteps;
            } else if (arpMode == 2) { // UpDown
                idx = std::clamp(mArpStepIdx, 0, totalSteps - 1);
                mArpStepIdx += mArpDir;
                if (mArpStepIdx >= totalSteps - 1) { mArpStepIdx = totalSteps - 1; mArpDir = -1; }
                if (mArpStepIdx <= 0) { mArpStepIdx = 0; mArpDir = 1; }
            } else { // Random
                mRng = mRng * 1664525u + 1013904223u;
                idx = static_cast<int>((mRng >> 16) % totalSteps);
            }

            int nBase = mHeldNotes[idx % mHeldNotes.size()];
            int oct = idx / static_cast<int>(mHeldNotes.size());
            int note = std::clamp(nBase + oct * 12, 12, 120);
            triggerVoice(note, mLastArpVel, sr);
            mLastArpNote = note;
            mArpGateOpen = true;
        }
    }

    static void stepEnv(float& env, int& stage, float atk, float dec, float sus, float rel) {
        if (stage == 0) {
            env += atk;
            if (env >= 1.0f) { env = 1.0f; stage = 1; }
        } else if (stage == 1) {
            env -= dec;
            if (env <= sus) { env = sus; stage = 2; }
        } else if (stage == 3) {
            env -= rel;
            if (env <= 0.0f) { env = 0.0f; stage = 4; }
        }
    }

    static float nextNoise(uint32_t& rng) {
        rng = rng * 1664525u + 1013904223u;
        return static_cast<int32_t>(rng) / 2147483648.0f;
    }

    static float evalLfo(double phase, int wave, uint32_t& rng) {
        switch (wave) {
            case 0: return static_cast<float>(std::sin(2.0 * M_PI * phase));
            case 1: return static_cast<float>(1.0 - 4.0 * std::abs(phase - 0.5));
            case 2: return static_cast<float>(2.0 * phase - 1.0);
            case 3: return (phase < 0.5) ? 1.0f : -1.0f;
            default: return nextNoise(rng);
        }
    }

    static float renderWave(double p, double pb, OscWave w, float fm, float pw) {
        double a = 2.0 * M_PI * p;
        switch (w) {
            case OscWave::Sine: return static_cast<float>(std::sin(a));
            case OscWave::Triangle: return static_cast<float>(1.0 - 4.0 * std::abs(p - 0.5));
            case OscWave::Saw: return static_cast<float>(2.0 * p - 1.0);
            case OscWave::Square: return (p < 0.5) ? 0.9f : -0.9f;
            case OscWave::SuperSaw: {
                double p3 = std::fmod(p * 1.007 + 0.3, 1.0);
                double p4 = std::fmod(pb * 0.993 + 0.6, 1.0);
                return static_cast<float>((2.0 * p - 1.0 + 2.0 * pb - 1.0 + 2.0 * p3 - 1.0 + 2.0 * p4 - 1.0) * 0.25);
            }
            case OscWave::PWM: return (p < pw) ? 0.9f : -0.9f;
            case OscWave::Formant:
                return static_cast<float>(std::sin(a) * 0.5 + std::sin(a * 3.0) * 0.35 + std::sin(a * 5.0) * 0.2);
            case OscWave::BellFM: {
                double mod = std::sin(a * 3.5) * (1.5 + fm * 4.0);
                return static_cast<float>(std::sin(a + mod));
            }
            case OscWave::Organ:
                return static_cast<float>(
                    0.45 * std::sin(a) + 0.25 * std::sin(a * 2.0) +
                    0.15 * std::sin(a * 3.0) + 0.10 * std::sin(a * 4.0) + 0.05 * std::sin(a * 8.0)
                );
            case OscWave::Wavefold: {
                float s = static_cast<float>(std::sin(a) * (1.5 + fm * 4.5));
                return std::sin(s * 1.57f);
            }
        }
        return 0.0f;
    }

    float applyFilter(Voice& v, float x, float f, float q) {
        float hp1 = x - v.lp1 - q * v.bp1;
        v.bp1 += f * hp1;
        v.lp1 += f * v.bp1;

        float hp2 = v.lp1 - v.lp2 - q * v.bp2;
        v.bp2 += f * hp2;
        v.lp2 += f * v.bp2;

        switch (filterModel) {
            case FilterModel::LP12: return v.lp1;
            case FilterModel::LP24: return v.lp2;
            case FilterModel::HP12: return hp1;
            case FilterModel::HP24: return x - v.lp2;
            case FilterModel::BandPass: return v.bp1;
            case FilterModel::Notch: return hp1 + v.lp1;
            case FilterModel::Acid303: return std::tanh(v.lp2 * 1.8f);
            case FilterModel::WarmVintage: return std::tanh(v.lp1 * 1.35f);
            case FilterModel::Formant: return (v.bp1 + v.bp2) * 0.8f;
            case FilterModel::AiryShelf: return x * 0.55f + hp1 * 0.45f;
        }
        return v.lp2;
    }
};
