#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <vector>

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

class DrumPads {
public:
    static constexpr int kNumPads = 16;

    struct Pad {
        float level = 0.9f;
        float pan = 0.0f; // -1..1
        float pitch = 1.0f;
        int chokeGroup = 0; // 0 = none
        std::vector<float> pcm;
        int sampleRate = 44100;
        int channels = 1;

        // Playback state
        bool active = false;
        double position = 0.0;
        float velocity = 1.0f;
        float synthTime = 0.0f;
        uint32_t rng = 123456789u;
    };

    std::array<Pad, kNumPads> pads;
    float attack = 0.002f;
    float decay = 0.4f;
    float sustain = 1.0f;
    float release = 0.3f;

    void setAdsr(float a, float d, float s, float r) {
        attack = 0.001f + std::clamp(a, 0.0f, 1.0f) * 1.0f;
        decay = 0.02f + std::clamp(d, 0.0f, 1.0f) * 2.0f;
        sustain = std::clamp(s, 0.0f, 1.0f);
        release = 0.02f + std::clamp(r, 0.0f, 1.0f) * 2.0f;
    }

    DrumPads() {
        // Default choke group 1 for Closed Hat (pad 2) and Open Hat (pad 3)
        pads[2].chokeGroup = 1;
        pads[3].chokeGroup = 1;
    }

    void triggerPad(int padIndex, int velocity) {
        if (padIndex < 0 || padIndex >= kNumPads) return;
        auto& p = pads[padIndex];

        if (p.chokeGroup > 0) {
            for (int i = 0; i < kNumPads; ++i) {
                if (i != padIndex && pads[i].chokeGroup == p.chokeGroup) {
                    pads[i].active = false;
                }
            }
        }

        p.active = true;
        p.position = 0.0;
        p.synthTime = 0.0f;
        p.velocity = velocity / 127.0f;
    }

    void allNotesOff() {
        for (auto& p : pads) {
            p.active = false;
        }
    }

    void setPadSample(int padIndex, int sampleRate, int channels, const float* data, size_t numFrames) {
        if (padIndex < 0 || padIndex >= kNumPads) return;
        auto& p = pads[padIndex];
        p.active = false;
        p.sampleRate = sampleRate;
        p.channels = channels;
        p.pcm.assign(data, data + numFrames * channels);
    }

    void process(float* left, float* right, int numFrames, int sr) {
        float dt = 1.0f / sr;
        for (int idx = 0; idx < kNumPads; ++idx) {
            auto& p = pads[idx];
            if (!p.active) continue;

            float gainL = p.level * p.velocity * (1.0f - std::max(0.0f, p.pan)) * 0.7f;
            float gainR = p.level * p.velocity * (1.0f + std::min(0.0f, p.pan)) * 0.7f;

            if (!p.pcm.empty()) {
                size_t totalFrames = p.pcm.size() / p.channels;
                double step = (static_cast<double>(p.sampleRate) / sr) * p.pitch;
                for (int i = 0; i < numFrames; ++i) {
                    size_t pos = static_cast<size_t>(p.position);
                    if (pos + 1 >= totalFrames) { p.active = false; break; }
                    float frac = static_cast<float>(p.position - pos);
                    float sL = 0.0f, sR = 0.0f;
                    if (p.channels == 2) {
                        sL = p.pcm[pos * 2] + frac * (p.pcm[(pos + 1) * 2] - p.pcm[pos * 2]);
                        sR = p.pcm[pos * 2 + 1] + frac * (p.pcm[(pos + 1) * 2 + 1] - p.pcm[pos * 2 + 1]);
                    } else {
                        sL = p.pcm[pos] + frac * (p.pcm[pos + 1] - p.pcm[pos]);
                        sR = sL;
                    }
                    float padEnv = 1.0f;
                    float tSec = static_cast<float>(pos) / std::max(1, p.sampleRate);
                    if (tSec < attack) padEnv = tSec / attack;
                    else if (tSec < attack + decay) padEnv = 1.0f - (1.0f - sustain) * ((tSec - attack) / decay);
                    else padEnv = sustain;
                    left[i] += sL * gainL * padEnv;
                    right[i] += sR * gainR * padEnv;
                    p.position += step;
                }
            } else {
                // Built-in synthesized 808/909-style drum kit
                for (int i = 0; i < numFrames; ++i) {
                    float t = p.synthTime;
                    float s = synthDrum(idx, t, p.rng);
                    left[i] += s * gainL;
                    right[i] += s * gainR;
                    p.synthTime += dt;
                    if (t > 0.6f) { p.active = false; break; }
                }
            }
        }
    }

private:
    static float nextNoise(uint32_t& rng) {
        rng = rng * 1664525u + 1013904223u;
        return (static_cast<int32_t>(rng) / 2147483648.0f);
    }

    static float synthDrum(int pad, float t, uint32_t& rng) {
        switch (pad % 8) {
            case 0: { // Kick
                float freq = 50.0f + 130.0f * std::exp(-t * 35.0f);
                return std::sin(2.0f * static_cast<float>(M_PI) * freq * t) * std::exp(-t * 8.0f);
            }
            case 1: { // Snare
                float body = std::sin(2.0f * static_cast<float>(M_PI) * 180.0f * t) * std::exp(-t * 16.0f);
                float noise = nextNoise(rng) * std::exp(-t * 14.0f);
                return body * 0.5f + noise * 0.6f;
            }
            case 2: { // Closed Hat
                return nextNoise(rng) * std::exp(-t * 45.0f) * 0.5f;
            }
            case 3: { // Open Hat
                return nextNoise(rng) * std::exp(-t * 7.0f) * 0.5f;
            }
            case 4: { // Clap
                float burst = (t < 0.03f) ? std::abs(std::sin(t * 250.0f)) : 1.0f;
                return nextNoise(rng) * burst * std::exp(-t * 12.0f) * 0.7f;
            }
            case 5: { // Low Tom
                float freq = 85.0f + 55.0f * std::exp(-t * 18.0f);
                return std::sin(2.0f * static_cast<float>(M_PI) * freq * t) * std::exp(-t * 7.0f);
            }
            case 6: { // Mid Tom
                float freq = 130.0f + 70.0f * std::exp(-t * 20.0f);
                return std::sin(2.0f * static_cast<float>(M_PI) * freq * t) * std::exp(-t * 8.0f);
            }
            default: { // Rim / Perc
                return std::sin(2.0f * static_cast<float>(M_PI) * 520.0f * t) * std::exp(-t * 28.0f);
            }
        }
    }
};
