#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <memory>
#include <mutex>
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
    size_t loopStart = 0;
    size_t loopEnd = 0;
    size_t fadeLen = 0;
};

class SamplerInstrument {
public:
    static constexpr int kMaxVoices = 32;

    float gainScale = 1.15f;
    float attack = 0.0005f;
    float decay = 0.3f;
    float sustain = 1.0f;
    float release = 0.28f;
    bool sustainLoop = false;

    void setSustainLoop(bool enabled) { sustainLoop = enabled; }

    void setAdsr(float a, float d, float s, float r) {
        attack = 0.0005f + std::clamp(a, 0.0f, 1.0f) * 1.5f;
        decay = 0.01f + std::clamp(d, 0.0f, 1.0f) * 2.5f;
        sustain = std::clamp(s, 0.0f, 1.0f);
        release = 0.01f + std::clamp(r, 0.0f, 1.0f) * 3.0f;
    }

    void clearSamples() {
        std::lock_guard<std::mutex> lock(mZoneMutex);
        mZones.clear();
    }

    void addZone(int rootNote, int lowNote, int highNote,
                 int lowVel, int highVel, int sampleRate,
                 int channels, const float* pcmData, size_t numFrames) {
        auto z = std::make_shared<SampleZone>();
        z->rootNote = rootNote;
        z->lowNote = lowNote;
        z->highNote = highNote;
        z->lowVel = lowVel;
        z->highVel = highVel;
        z->sampleRate = sampleRate;
        z->channels = channels;
        z->numFrames = numFrames;
        z->pcm.assign(pcmData, pcmData + numFrames * channels);

        if (numFrames > 2048) {
            float peak = 0.0f;
            for (size_t i = 0; i < numFrames; ++i) {
                float a = std::fabs(z->pcm[i * channels]);
                if (a > peak) peak = a;
            }
            size_t lastActive = numFrames;
            float thresh = peak * 0.08f;
            for (size_t i = numFrames; i > 0; --i) {
                if (std::fabs(z->pcm[(i - 1) * channels]) >= thresh) {
                    lastActive = i;
                    break;
                }
            }
            size_t activeFrames = std::max(lastActive, numFrames / 2);
            size_t ls = static_cast<size_t>(activeFrames * 0.30);
            size_t le = static_cast<size_t>(activeFrames * 0.78);

            auto findZeroCross = [&](size_t approx) -> size_t {
                size_t lo = (approx > 1024) ? approx - 1024 : 1;
                size_t hi = std::min(activeFrames - 2, approx + 1024);
                for (size_t i = lo; i <= hi; ++i) {
                    float s0 = z->pcm[(i - 1) * channels];
                    float s1 = z->pcm[i * channels];
                    if (s0 <= 0.0f && s1 > 0.0f) return i;
                }
                return approx;
            };
            ls = findZeroCross(ls);
            le = findZeroCross(le);
            if (le > ls + 2048) {
                z->loopStart = ls;
                z->loopEnd = le;
                z->fadeLen = std::min<size_t>(4096, (le - ls) / 4);
            }
        }

        std::lock_guard<std::mutex> lock(mZoneMutex);
        mZones.push_back(std::move(z));
    }

    bool hasSamples() const {
        std::lock_guard<std::mutex> lock(mZoneMutex);
        return !mZones.empty();
    }

    void noteOn(int note, int velocity, int outputSampleRate) {
        auto zone = findBestZone(note, velocity);
        if (!zone || zone->numFrames < 2) return;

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
        target->zone = std::move(zone);

        double semi = static_cast<double>(note - target->zone->rootNote);
        double rateRatio = static_cast<double>(target->zone->sampleRate) / outputSampleRate;
        target->pitchRatio = rateRatio * std::pow(2.0, semi / 12.0);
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
        for (auto& v : mVoices) {
            v.active = false;
            v.zone.reset();
        }
    }

    void process(float* left, float* right, int numFrames) {
        for (auto& v : mVoices) {
            if (!v.active || !v.zone || v.zone->numFrames < 2) continue;

            const auto& pcm = v.zone->pcm;
            const size_t maxFrame = v.zone->numFrames - 1;
            const int ch = v.zone->channels;
            const float gain = v.velocity * gainScale;
            const float atkStep = 1.0f / std::max(1.0f, attack * v.sampleRate);
            const float decStep = 1.0f / std::max(1.0f, decay * v.sampleRate);
            const float relStep = 1.0f / std::max(1.0f, release * v.sampleRate);
            const bool useLoop = sustainLoop && (v.zone->loopEnd > v.zone->loopStart + 64) && (v.zone->fadeLen > 0);
            const size_t ls = v.zone->loopStart;
            const size_t le = v.zone->loopEnd;
            const size_t fl = v.zone->fadeLen;

            auto readSample = [&](double pos, float& ol, float& or_) {
                size_t pIdx = std::min(static_cast<size_t>(pos), maxFrame - 1);
                float fr = static_cast<float>(pos - pIdx);
                if (ch == 2) {
                    size_t p0 = pIdx * 2;
                    size_t p1 = (pIdx + 1) * 2;
                    ol = pcm[p0] + fr * (pcm[p1] - pcm[p0]);
                    or_ = pcm[p0 + 1] + fr * (pcm[p1 + 1] - pcm[p0 + 1]);
                } else {
                    float s = pcm[pIdx] + fr * (pcm[pIdx + 1] - pcm[pIdx]);
                    ol = s;
                    or_ = s;
                }
            };

            for (int i = 0; i < numFrames; ++i) {
                stepAdsr(v, atkStep, decStep, relStep);
                if (!v.active) break;

                size_t idx = static_cast<size_t>(v.position);
                if (idx >= maxFrame) {
                    v.active = false;
                    v.zone.reset();
                    break;
                }

                float l = 0.0f, r = 0.0f;
                readSample(v.position, l, r);

                if (useLoop && v.envStage != 3 && v.position >= static_cast<double>(le - fl)) {
                    double offset = v.position - static_cast<double>(le - fl);
                    float alpha = static_cast<float>(std::clamp(offset / static_cast<double>(fl), 0.0, 1.0));
                    float l2 = 0.0f, r2 = 0.0f;
                    readSample(static_cast<double>(ls) + offset, l2, r2);
                    l = l * (1.0f - alpha) + l2 * alpha;
                    r = r * (1.0f - alpha) + r2 * alpha;
                }

                float env = v.envLevel * gain;
                left[i] += l * env;
                right[i] += r * env;
                v.position += v.pitchRatio;

                if (useLoop && v.envStage != 3 && v.position >= static_cast<double>(le)) {
                    v.position = static_cast<double>(ls + fl) + (v.position - static_cast<double>(le));
                }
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
        std::shared_ptr<const SampleZone> zone;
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
            if (v.envLevel <= 0.0f) { v.envLevel = 0.0f; v.active = false; v.zone.reset(); }
        }
    }

    std::shared_ptr<const SampleZone> findBestZone(int note, int velocity) const {
        std::lock_guard<std::mutex> lock(mZoneMutex);
        std::shared_ptr<const SampleZone> best;
        int bestDist = 999;
        for (const auto& z : mZones) {
            if (note >= z->lowNote && note <= z->highNote &&
                velocity >= z->lowVel && velocity <= z->highVel) {
                int dist = std::abs(note - z->rootNote);
                if (dist < bestDist) {
                    bestDist = dist;
                    best = z;
                    if (dist == 0) break;
                }
            }
        }
        return best;
    }

    std::array<Voice, kMaxVoices> mVoices{};
    mutable std::mutex mZoneMutex;
    std::vector<std::shared_ptr<const SampleZone>> mZones;
    bool mSustain = false;
};
