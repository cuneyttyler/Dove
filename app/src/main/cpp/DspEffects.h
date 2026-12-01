#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <vector>

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

enum class FxType : int {
    None = 0,
    Verb = 1,
    Echo = 2,
    Comp = 3,
    EQ = 4,
    Chorus = 5,
    Flanger = 6,
    Drive = 7
};

struct FxSlot {
    FxType type = FxType::None;
    bool enabled = true;
    std::array<float, 8> params{0.45f, 0.45f, 0.45f, 0.45f, 0.45f, 0.45f, 0.0f, 4.0f / 7.0f};
    int cachedSampleRate = 48000;

    // Delay / Reverb buffers
    std::vector<float> bufL;
    std::vector<float> bufR;
    size_t writePos = 0;

    // Reverb comb/allpass state
    std::array<float, 4> lpStateL{};
    std::array<float, 4> lpStateR{};

    // Compressor state
    float envDb = -60.0f;
    float gainReductionDb = 0.0f;

    // EQ biquad state (4 bands x 2 channels x 4 state vars)
    std::array<std::array<float, 4>, 4> eqStateL{};
    std::array<std::array<float, 4>, 4> eqStateR{};

    // LFO phase for Chorus / Flanger
    double lfoPhase = 0.0;

    void init(int sampleRate) {
        if (sampleRate > 0) cachedSampleRate = sampleRate;
        if (type != FxType::None && cachedSampleRate > 0) {
            size_t maxDelay = static_cast<size_t>(cachedSampleRate * 8); // 8 seconds max for BPM-synced echoes
            if (bufL.size() != maxDelay) {
                bufL.assign(maxDelay, 0.0f);
                bufR.assign(maxDelay, 0.0f);
            }
        }
        writePos = 0;
        envDb = -60.0f;
        gainReductionDb = 0.0f;
        lfoPhase = 0.0;
        for (auto& s : lpStateL) s = 0.0f;
        for (auto& s : lpStateR) s = 0.0f;
        for (auto& b : eqStateL) b.fill(0.0f);
        for (auto& b : eqStateR) b.fill(0.0f);
    }

    void configure(FxType newType, bool newEnabled, int sr) {
        if (sr > 0) cachedSampleRate = sr;
        if (newType != FxType::None && bufL.empty() && cachedSampleRate > 0) {
            enabled = false;
            std::atomic_thread_fence(std::memory_order_release);
            size_t maxDelay = static_cast<size_t>(cachedSampleRate * 8);
            bufL.assign(maxDelay, 0.0f);
            bufR.assign(maxDelay, 0.0f);
            writePos = 0;
        }
        type = newType;
        std::atomic_thread_fence(std::memory_order_release);
        enabled = newEnabled;
    }

    static float syncBeatsFromParam(float p) {
        static constexpr float beats[8] = {16.0f, 8.0f, 4.0f, 2.0f, 1.0f, 0.5f, 0.25f, 0.125f};
        int idx = std::clamp(static_cast<int>(std::lround(p * 7.0f)), 0, 7);
        return beats[idx];
    }

    void process(float* left, float* right, int numFrames, int sampleRate, float bpm = 120.0f) {
        if (!enabled || type == FxType::None || bufL.empty()) return;

        switch (type) {
            case FxType::Verb:    processVerb(left, right, numFrames, sampleRate); break;
            case FxType::Echo:    processEcho(left, right, numFrames, sampleRate, bpm); break;
            case FxType::Comp:    processComp(left, right, numFrames, sampleRate); break;
            case FxType::EQ:      processEQ(left, right, numFrames, sampleRate); break;
            case FxType::Chorus:  processChorus(left, right, numFrames, sampleRate, bpm); break;
            case FxType::Flanger: processFlanger(left, right, numFrames, sampleRate, bpm); break;
            case FxType::Drive:   processDrive(left, right, numFrames, sampleRate); break;
            default: break;
        }
    }

private:
    void processVerb(float* left, float* right, int numFrames, int sr) {
        // params: 0=roomSize, 1=damping, 2=preDelay, 3=mix
        float room = 0.5f + params[0] * 0.45f;
        float damp = params[1] * 0.7f;
        float mix = params[3];
        size_t bufSize = bufL.size();
        size_t d1 = static_cast<size_t>(0.0297f * sr);
        size_t d2 = static_cast<size_t>(0.0371f * sr);
        size_t d3 = static_cast<size_t>(0.0411f * sr);
        size_t d4 = static_cast<size_t>(0.0437f * sr);

        for (int i = 0; i < numFrames; ++i) {
            float inL = left[i];
            float inR = right[i];
            float mono = (inL + inR) * 0.5f;

            auto tap = [&](const std::vector<float>& b, size_t d) {
                return b[(writePos + bufSize - d) % bufSize];
            };

            float cL = (tap(bufL, d1) + tap(bufL, d2) + tap(bufL, d3) + tap(bufL, d4)) * 0.25f;
            float cR = (tap(bufR, d1 + 23) + tap(bufR, d2 + 31) + tap(bufR, d3 + 19) + tap(bufR, d4 + 29)) * 0.25f;

            lpStateL[0] = cL * (1.0f - damp) + lpStateL[0] * damp;
            lpStateR[0] = cR * (1.0f - damp) + lpStateR[0] * damp;

            bufL[writePos] = mono + lpStateL[0] * room;
            bufR[writePos] = mono + lpStateR[0] * room;

            left[i] = inL * (1.0f - mix) + lpStateL[0] * mix;
            right[i] = inR * (1.0f - mix) + lpStateR[0] * mix;

            writePos = (writePos + 1) % bufSize;
        }
    }

    void processEcho(float* left, float* right, int numFrames, int sr, float bpm) {
        // params: 0=time(0.05..1.0s), 1=feedback, 2=highCut, 3=pingPong(>0.5), 4=mix, 6=sync(>=0.75), 7=syncRateIdx/7
        bool sync = params[6] >= 0.75f;
        float delaySec = sync
            ? (syncBeatsFromParam(params[7]) * (60.0f / std::max(40.0f, bpm)))
            : (0.05f + params[0] * 0.95f);
        size_t delaySamples = std::clamp(static_cast<size_t>(delaySec * sr), size_t(1), bufL.size() - 1);
        float fb = params[1] * 0.85f;
        float lp = 0.2f + params[2] * 0.75f;
        bool pingPong = params[3] >= 0.5f;
        float mix = params[4];
        size_t bufSize = bufL.size();

        for (int i = 0; i < numFrames; ++i) {
            size_t readIdx = (writePos + bufSize - delaySamples) % bufSize;
            float dL = bufL[readIdx];
            float dR = bufR[readIdx];

            lpStateL[0] = lpStateL[0] + lp * (dL - lpStateL[0]);
            lpStateR[0] = lpStateR[0] + lp * (dR - lpStateR[0]);

            if (pingPong) {
                bufL[writePos] = left[i] + lpStateR[0] * fb;
                bufR[writePos] = right[i] + lpStateL[0] * fb;
            } else {
                bufL[writePos] = left[i] + lpStateL[0] * fb;
                bufR[writePos] = right[i] + lpStateR[0] * fb;
            }

            left[i] = left[i] * (1.0f - mix) + lpStateL[0] * mix;
            right[i] = right[i] * (1.0f - mix) + lpStateR[0] * mix;
            writePos = (writePos + 1) % bufSize;
        }
    }

    void processComp(float* left, float* right, int numFrames, int sr) {
        // params: 0=threshold(-40..0dB), 1=ratio(1..12), 2=attack, 3=release, 4=makeup(0..18dB)
        float threshDb = -40.0f + params[0] * 40.0f;
        float ratio = 1.0f + params[1] * 11.0f;
        float attackCoeff = std::exp(-1.0f / ((0.001f + params[2] * 0.05f) * sr));
        float releaseCoeff = std::exp(-1.0f / ((0.02f + params[3] * 0.4f) * sr));
        float makeup = std::pow(10.0f, (params[4] * 18.0f) / 20.0f);

        for (int i = 0; i < numFrames; ++i) {
            float peak = std::max(std::abs(left[i]), std::abs(right[i]));
            float inDb = 20.0f * std::log10(peak + 1e-6f);

            if (inDb > envDb) {
                envDb = attackCoeff * envDb + (1.0f - attackCoeff) * inDb;
            } else {
                envDb = releaseCoeff * envDb + (1.0f - releaseCoeff) * inDb;
            }

            float grDb = 0.0f;
            if (envDb > threshDb) {
                grDb = (threshDb - envDb) * (1.0f - 1.0f / ratio);
            }
            gainReductionDb = -grDb;
            float gain = std::pow(10.0f, grDb / 20.0f) * makeup;

            left[i] *= gain;
            right[i] *= gain;
        }
    }

    void processEQ(float* left, float* right, int numFrames, int sr) {
        // 4-band simple biquad: params[0..3] = Low, LowMid, HighMid, High gain (-12..+12 dB)
        static constexpr float freqs[4] = {100.0f, 500.0f, 2500.0f, 8000.0f};
        for (int b = 0; b < 4; ++b) {
            float gainDb = (params[b] - 0.5f) * 24.0f;
            if (std::abs(gainDb) < 0.1f) continue;

            float A = std::pow(10.0f, gainDb / 40.0f);
            float w0 = 2.0f * static_cast<float>(M_PI) * freqs[b] / sr;
            float alpha = std::sin(w0) / (2.0f * 1.0f);
            float cosW0 = std::cos(w0);

            float b0 = 1.0f + alpha * A;
            float b1 = -2.0f * cosW0;
            float b2 = 1.0f - alpha * A;
            float a0 = 1.0f + alpha / A;
            float a1 = -2.0f * cosW0;
            float a2 = 1.0f - alpha / A;

            b0 /= a0; b1 /= a0; b2 /= a0; a1 /= a0; a2 /= a0;

            auto& sL = eqStateL[b];
            auto& sR = eqStateR[b];
            for (int i = 0; i < numFrames; ++i) {
                float xL = left[i];
                float yL = b0 * xL + b1 * sL[0] + b2 * sL[1] - a1 * sL[2] - a2 * sL[3];
                sL[1] = sL[0]; sL[0] = xL; sL[3] = sL[2]; sL[2] = yL;
                left[i] = yL;

                float xR = right[i];
                float yR = b0 * xR + b1 * sR[0] + b2 * sR[1] - a1 * sR[2] - a2 * sR[3];
                sR[1] = sR[0]; sR[0] = xR; sR[3] = sR[2]; sR[2] = yR;
                right[i] = yR;
            }
        }
    }

    void processChorus(float* left, float* right, int numFrames, int sr, float bpm) {
        // params: 0=rate(0.1..5Hz), 1=depth, 2=mix, 6=sync(>=0.75), 7=syncRateIdx/7
        bool sync = params[6] >= 0.75f;
        float rate = sync
            ? ((std::max(40.0f, bpm) / 60.0f) / syncBeatsFromParam(params[7]))
            : (0.1f + params[0] * 4.9f);
        float depth = params[1] * 0.012f * sr;
        float baseDelay = 0.015f * sr;
        float mix = params[2];
        double lfoInc = (2.0 * M_PI * rate) / sr;
        size_t bufSize = bufL.size();

        for (int i = 0; i < numFrames; ++i) {
            bufL[writePos] = left[i];
            bufR[writePos] = right[i];

            float modL = static_cast<float>(std::sin(lfoPhase));
            float modR = static_cast<float>(std::cos(lfoPhase));
            size_t dL = static_cast<size_t>(std::max(1.0f, baseDelay + modL * depth));
            size_t dR = static_cast<size_t>(std::max(1.0f, baseDelay + modR * depth));

            float wetL = bufL[(writePos + bufSize - dL) % bufSize];
            float wetR = bufR[(writePos + bufSize - dR) % bufSize];

            left[i] = left[i] * (1.0f - mix) + wetL * mix;
            right[i] = right[i] * (1.0f - mix) + wetR * mix;

            lfoPhase += lfoInc;
            if (lfoPhase > 2.0 * M_PI) lfoPhase -= 2.0 * M_PI;
            writePos = (writePos + 1) % bufSize;
        }
    }

    void processFlanger(float* left, float* right, int numFrames, int sr, float bpm) {
        // params: 0=rate, 1=depth, 2=feedback, 3=mix, 6=sync(>=0.75), 7=syncRateIdx/7
        bool sync = params[6] >= 0.75f;
        float rate = sync
            ? ((std::max(40.0f, bpm) / 60.0f) / syncBeatsFromParam(params[7]))
            : (0.05f + params[0] * 2.5f);
        float depth = params[1] * 0.004f * sr;
        float baseDelay = 0.001f * sr;
        float fb = params[2] * 0.7f;
        float mix = params[3];
        double lfoInc = (2.0 * M_PI * rate) / sr;
        size_t bufSize = bufL.size();

        for (int i = 0; i < numFrames; ++i) {
            float mod = 0.5f * (1.0f + static_cast<float>(std::sin(lfoPhase)));
            size_t d = static_cast<size_t>(std::max(1.0f, baseDelay + mod * depth));

            float wetL = bufL[(writePos + bufSize - d) % bufSize];
            float wetR = bufR[(writePos + bufSize - d) % bufSize];

            bufL[writePos] = left[i] + wetL * fb;
            bufR[writePos] = right[i] + wetR * fb;

            left[i] = left[i] * (1.0f - mix) + wetL * mix;
            right[i] = right[i] * (1.0f - mix) + wetR * mix;

            lfoPhase += lfoInc;
            if (lfoPhase > 2.0 * M_PI) lfoPhase -= 2.0 * M_PI;
            writePos = (writePos + 1) % bufSize;
        }
    }

    void processDrive(float* left, float* right, int numFrames, int /*sr*/) {
        // params: 0=drive(1..12), 1=tone, 2=mix
        float drive = 1.0f + params[0] * 11.0f;
        float tone = 0.2f + params[1] * 0.75f;
        float mix = params[2];
        for (int i = 0; i < numFrames; ++i) {
            float dL = std::tanh(left[i] * drive);
            float dR = std::tanh(right[i] * drive);
            lpStateL[1] = lpStateL[1] + tone * (dL - lpStateL[1]);
            lpStateR[1] = lpStateR[1] + tone * (dR - lpStateR[1]);
            left[i] = left[i] * (1.0f - mix) + lpStateL[1] * mix;
            right[i] = right[i] * (1.0f - mix) + lpStateR[1] * mix;
        }
    }
};
