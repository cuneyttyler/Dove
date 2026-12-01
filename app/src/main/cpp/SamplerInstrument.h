#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <memory>
#include <vector>

struct SampleZone {
    int rootNote = 60;
    int lowNote = 0;
    int highNote = 127;
    int lowVel = 0;
    int highVel = 127;
    int sampleRate = 44100;
    int channels = 1;
    std::vector<float> pcm;
    size_t numFrames = 0;
};

class SamplerInstrument {
public:
    static constexpr int kMaxVoices = 32;

    float gainScale = 1.1f;
    float attack = 0.005f;
    float decay = 0.3f;
    float sustain = 1.0f;
    float release = 0.28f;

    void setAdsr(float a, float d, float s, float r) {
        attack = 0.002f + std::clamp(a, 0.0f, 1.0f) * 2.0f;
        decay = 0.01f + std::clamp(d, 0.0f, 1.0f) * 2.5f;
        sustain = std::clamp(s, 0.0f, 1.0f);
        release = 0.01f + std::clamp(r, 0.0f, 1.0f) * 3.0f;
    }

    void clearSamples() {
        for (auto& v : mVoices) v.active = false;
        mZones.clear();
    }

    void addZone(int rootNote, int lowNote, int highNote,
                 int lowVel, int highVel, int sampleRate,
                 int channels, const float* pcmData, size_t numFrames) {
        auto z = std::make_unique<SampleZone>();
        z->rootNote = rootNote;
        z->lowNote = lowNote;
        z->highNote = highNote;
        z->lowVel = lowVel;
        z->highVel = highVel;
        z->sampleRate = sampleRate;
        z->channels = channels;
        z->numFrames = numFrames;
        z->pcm.assign(pcmData, pcmData + numFrames * channels);
        mZones.push_back(std::move(z));
    }

    bool hasSamples() const { return !mZones.empty(); }

    void noteOn(int note, int velocity, int outputSampleRate) {
        Voice* target = nullptr;
        for (auto& v : mVoices) {
            if (!v.active) { target = &v; break; }
        }
        if (!target) {
            target = &mVoices[0];
            for (auto& v : mVoices) {
                if (v.envStage == 3 && v.envLevel < target->envLevel) target = &v;
            }
        }

        target->active = true;
        target->sustained = false;
        target->note = note;
        target->velocity = velocity / 127.0f;
        target->position = 0.0;
        target->envLevel = 0.0f;
        target->envStage = 0; // 0=A, 1=D, 2=S, 3=R
        target->sampleRate = outputSampleRate;
        target->zone = findBestZone(note, velocity);

        if (target->zone) {
            double semi = static_cast<double>(note - target->zone->rootNote);
            double rateRatio = static_cast<double>(target->zone->sampleRate) / outputSampleRate;
            target->pitchRatio = rateRatio * std::pow(2.0, semi / 12.0);
        } else {
            double freq = 440.0 * std::pow(2.0, (note - 69) / 12.0);
            target->synthPhase = 0.0;
            target->synthInc = (2.0 * 3.14159265358979323846 * freq) / outputSampleRate;
        }
    }

    void noteOff(int note) {
        for (auto& v : mVoices) {
            if (v.active && v.note == note && v.envStage != 3) {
                if (mSustain) v.sustained = true;
                else v.envStage = 3;
            }
        }
    }

    void setSustain(bool down) {
        mSustain = down;
        if (!down) {
            for (auto& v : mVoices) {
                if (v.active && v.sustained) {
                    v.sustained = false;
                    v.envStage = 3;
                }
            }
        }
    }

    void allNotesOff() {
        mSustain = false;
        for (auto& v : mVoices) v.active = false;
    }

    void process(float* left, float* right, int numFrames) {
        for (auto& v : mVoices) {
            if (!v.active) continue;

            const float gain = v.velocity * gainScale;
            const float atkStep = 1.0f / std::max(1.0f, attack * v.sampleRate);
            const float decStep = 1.0f / std::max(1.0f, decay * v.sampleRate);
            const float relStep = 1.0f / std::max(1.0f, release * v.sampleRate);

            if (!v.zone || v.zone->numFrames < 2) {
                for (int i = 0; i < numFrames; ++i) {
                    stepAdsr(v, atkStep, decStep, relStep);
                    if (!v.active) break;
                    float s = static_cast<float>(
                        0.65 * std::sin(v.synthPhase) +
                        0.25 * std::sin(v.synthPhase * 2.0) +
                        0.10 * std::sin(v.synthPhase * 3.0)
                    );
                    v.synthPhase += v.synthInc;
                    if (v.synthPhase > 6.28318530718) v.synthPhase -= 6.28318530718;
                    float outS = s * v.envLevel * gain * 0.4f;
                    left[i] += outS;
                    right[i] += outS;
                }
                continue;
            }

            const auto& pcm = v.zone->pcm;
            const size_t maxFrame = v.zone->numFrames - 1;
            const int ch = v.zone->channels;

            for (int i = 0; i < numFrames; ++i) {
                stepAdsr(v, atkStep, decStep, relStep);
                if (!v.active) break;

                size_t idx = static_cast<size_t>(v.position);
                if (idx >= maxFrame) {
                    v.active = false;
                    break;
                }

                float frac = static_cast<float>(v.position - idx);
                float l = 0.0f, r = 0.0f;
                if (ch == 2) {
                    size_t p0 = idx * 2;
                    size_t p1 = (idx + 1) * 2;
                    l = pcm[p0] + frac * (pcm[p1] - pcm[p0]);
                    r = pcm[p0 + 1] + frac * (pcm[p1 + 1] - pcm[p0 + 1]);
                } else {
                    float s = pcm[idx] + frac * (pcm[idx + 1] - pcm[idx]);
                    l = s;
                    r = s;
                }

                float env = v.envLevel * gain;
                left[i] += l * env;
                right[i] += r * env;
                v.position += v.pitchRatio;
            }
        }
    }

private:
    struct Voice {
        bool active = false;
        bool sustained = false;
        int note = 60;
        float velocity = 1.0f;
        double position = 0.0;
        double pitchRatio = 1.0;
        float envLevel = 0.0f;
        int envStage = 0;
        int sampleRate = 48000;
        double synthPhase = 0.0;
        double synthInc = 0.0;
        const SampleZone* zone = nullptr;
    };

    void stepAdsr(Voice& v, float atkStep, float decStep, float relStep) {
        if (v.envStage == 0) {
            v.envLevel += atkStep;
            if (v.envLevel >= 1.0f) { v.envLevel = 1.0f; v.envStage = 1; }
        } else if (v.envStage == 1) {
            v.envLevel -= decStep;
            if (v.envLevel <= sustain) { v.envLevel = sustain; v.envStage = 2; }
        } else if (v.envStage == 3) {
            v.envLevel -= relStep;
            if (v.envLevel <= 0.0f) { v.envLevel = 0.0f; v.active = false; }
        }
    }

    const SampleZone* findBestZone(int note, int velocity) const {
        const SampleZone* best = nullptr;
        int bestDist = 999;
        for (const auto& z : mZones) {
            if (note >= z->lowNote && note <= z->highNote &&
                velocity >= z->lowVel && velocity <= z->highVel) {
                int dist = std::abs(note - z->rootNote);
                if (dist < bestDist) {
                    bestDist = dist;
                    best = z.get();
                    if (dist == 0) break;
                }
            }
        }
        return best;
    }

    std::array<Voice, kMaxVoices> mVoices{};
    std::vector<std::unique_ptr<SampleZone>> mZones;
    bool mSustain = false;
};
