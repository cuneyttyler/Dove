#include "PianoEngine.h"
#include <algorithm>
#include <cmath>
#include <android/log.h>

#define LOG_TAG "PianoEngine"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

PianoEngine::~PianoEngine() {
    stop();
}

bool PianoEngine::start() {
    oboe::AudioStreamBuilder builder;
    builder.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Exclusive)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(oboe::ChannelCount::Stereo)
        ->setUsage(oboe::Usage::Media)
        ->setContentType(oboe::ContentType::Music)
        ->setDataCallback(this)
        ->setErrorCallback(this);

    oboe::Result result = builder.openStream(mStream);
    if (result != oboe::Result::OK || !mStream) {
        LOGE("Failed to open Oboe stream: %s", oboe::convertToText(result));
        return false;
    }

    mOutputSampleRate = mStream->getSampleRate();
    mFramesPerBurst = mStream->getFramesPerBurst();
    mStream->setBufferSizeInFrames(mFramesPerBurst * 2);

    result = mStream->requestStart();
    if (result != oboe::Result::OK) {
        LOGE("Failed to start Oboe stream: %s", oboe::convertToText(result));
        mStream->close();
        mStream.reset();
        return false;
    }

    LOGI("Oboe stream started: sampleRate=%d, framesPerBurst=%d, api=%s",
         mOutputSampleRate, mFramesPerBurst,
         mStream->getAudioApi() == oboe::AudioApi::AAudio ? "AAudio" : "OpenSLES");
    return true;
}

void PianoEngine::stop() {
    if (mStream) {
        mStream->stop();
        mStream->close();
        mStream.reset();
    }
}

void PianoEngine::pushMidiEvent(uint8_t status, uint8_t data1, uint8_t data2) {
    size_t writeIdx = mWriteIndex.load(std::memory_order_relaxed);
    size_t nextIdx = (writeIdx + 1) % kRingBufferSize;
    if (nextIdx == mReadIndex.load(std::memory_order_acquire)) {
        return; // Queue full, drop oldest/newest safely
    }
    mMidiQueue[writeIdx] = {status, data1, data2};
    mWriteIndex.store(nextIdx, std::memory_order_release);
}

void PianoEngine::clearSamples() {
    mRegions.clear();
}

void PianoEngine::addSampleRegion(int rootNote, int lowNote, int highNote,
                                  int lowVel, int highVel, int sampleRate,
                                  int channels, const float* pcmData, size_t numFrames) {
    auto region = std::make_unique<SampleRegion>();
    region->rootNote = rootNote;
    region->lowNote = lowNote;
    region->highNote = highNote;
    region->lowVel = lowVel;
    region->highVel = highVel;
    region->sampleRate = sampleRate;
    region->channels = channels;
    region->numFrames = numFrames;
    region->pcm.assign(pcmData, pcmData + (numFrames * channels));
    mRegions.push_back(std::move(region));
}

void PianoEngine::processMidiEvents() {
    size_t readIdx = mReadIndex.load(std::memory_order_relaxed);
    size_t writeIdx = mWriteIndex.load(std::memory_order_acquire);

    while (readIdx != writeIdx) {
        const MidiEvent& ev = mMidiQueue[readIdx];
        uint8_t type = ev.status & 0xF0;

        if (type == 0x90 && ev.data2 > 0) {
            handleNoteOn(ev.data1, ev.data2);
        } else if (type == 0x80 || (type == 0x90 && ev.data2 == 0)) {
            handleNoteOff(ev.data1);
        } else if (type == 0xB0) {
            if (ev.data1 == 64) {
                handleSustain(ev.data2 >= 64);
            } else if (ev.data1 == 123) {
                for (auto& v : mVoices) {
                    v.active = false;
                }
            }
        }

        readIdx = (readIdx + 1) % kRingBufferSize;
    }
    mReadIndex.store(readIdx, std::memory_order_release);
}

const SampleRegion* PianoEngine::findBestRegion(int note, int velocity) const {
    const SampleRegion* best = nullptr;
    int bestDist = 999;
    for (const auto& r : mRegions) {
        if (note >= r->lowNote && note <= r->highNote &&
            velocity >= r->lowVel && velocity <= r->highVel) {
            int dist = std::abs(note - r->rootNote);
            if (dist < bestDist) {
                bestDist = dist;
                best = r.get();
                if (dist == 0) break;
            }
        }
    }
    return best;
}

void PianoEngine::handleNoteOn(int note, int velocity) {
    // Steal oldest or inactive voice
    Voice* target = nullptr;
    for (auto& v : mVoices) {
        if (!v.active) {
            target = &v;
            break;
        }
    }
    if (!target) {
        target = &mVoices[0];
        for (auto& v : mVoices) {
            if (v.releasing && v.envLevel < target->envLevel) {
                target = &v;
            }
        }
    }

    target->active = true;
    target->releasing = false;
    target->sustained = false;
    target->midiNote = note;
    target->velocity = (velocity / 127.0f);
    target->position = 0.0;
    target->envLevel = 1.0f;
    target->releaseRate = 1.0f / (0.25f * mOutputSampleRate);

    target->region = findBestRegion(note, velocity);
    if (target->region) {
        double semitoneDiff = static_cast<double>(note - target->region->rootNote);
        double rateRatio = static_cast<double>(target->region->sampleRate) / mOutputSampleRate;
        target->pitchRatio = rateRatio * std::pow(2.0, semitoneDiff / 12.0);
    } else {
        double freq = 440.0 * std::pow(2.0, (note - 69) / 12.0);
        target->synthPhase = 0.0;
        target->synthPhaseInc = (2.0 * M_PI * freq) / mOutputSampleRate;
        target->synthDecay = 0.99985f;
    }
}

void PianoEngine::handleNoteOff(int note) {
    bool sustain = mSustainPedal.load(std::memory_order_relaxed);
    for (auto& v : mVoices) {
        if (v.active && v.midiNote == note && !v.releasing) {
            if (sustain) {
                v.sustained = true;
            } else {
                v.releasing = true;
            }
        }
    }
}

void PianoEngine::handleSustain(bool down) {
    mSustainPedal.store(down, std::memory_order_relaxed);
    if (!down) {
        for (auto& v : mVoices) {
            if (v.active && v.sustained) {
                v.sustained = false;
                v.releasing = true;
            }
        }
    }
}

oboe::DataCallbackResult PianoEngine::onAudioReady(
    oboe::AudioStream* /*audioStream*/,
    void* audioData,
    int32_t numFrames) {

    processMidiEvents();

    auto* out = static_cast<float*>(audioData);
    std::fill(out, out + numFrames * 2, 0.0f);

    int activeCount = 0;

    for (auto& v : mVoices) {
        if (!v.active) continue;
        activeCount++;

        const float gain = v.velocity * 1.4f;

        if (v.region && v.region->numFrames > 1) {
            const auto& pcm = v.region->pcm;
            const size_t maxFrame = v.region->numFrames - 1;
            const int ch = v.region->channels;

            for (int32_t i = 0; i < numFrames; ++i) {
                size_t idx = static_cast<size_t>(v.position);
                if (idx >= maxFrame) {
                    v.active = false;
                    break;
                }

                float frac = static_cast<float>(v.position - idx);
                float left = 0.0f;
                float right = 0.0f;

                if (ch == 2) {
                    size_t p0 = idx * 2;
                    size_t p1 = (idx + 1) * 2;
                    left = pcm[p0] + frac * (pcm[p1] - pcm[p0]);
                    right = pcm[p0 + 1] + frac * (pcm[p1 + 1] - pcm[p0 + 1]);
                } else {
                    float s = pcm[idx] + frac * (pcm[idx + 1] - pcm[idx]);
                    left = s;
                    right = s;
                }

                if (v.releasing) {
                    v.envLevel -= v.releaseRate;
                    if (v.envLevel <= 0.0f) {
                        v.active = false;
                        break;
                    }
                }

                float env = v.envLevel * gain;
                out[i * 2] += left * env;
                out[i * 2 + 1] += right * env;
                v.position += v.pitchRatio;
            }
        } else {
            // Built-in fallback piano-like harmonic synth
            for (int32_t i = 0; i < numFrames; ++i) {
                float s = static_cast<float>(
                    0.65 * std::sin(v.synthPhase) +
                    0.25 * std::sin(v.synthPhase * 2.0) +
                    0.10 * std::sin(v.synthPhase * 3.0)
                );
                v.synthPhase += v.synthPhaseInc;
                if (v.synthPhase > 2.0 * M_PI) {
                    v.synthPhase -= 2.0 * M_PI;
                }

                v.envLevel *= v.synthDecay;
                if (v.releasing) {
                    v.envLevel -= v.releaseRate * 2.0f;
                }
                if (v.envLevel <= 0.0005f) {
                    v.active = false;
                    break;
                }

                float sample = s * v.envLevel * gain;
                out[i * 2] += sample;
                out[i * 2 + 1] += sample;
            }
        }
    }

    mActiveVoices.store(activeCount, std::memory_order_relaxed);

    // Soft-clipping limiter
    for (int32_t i = 0; i < numFrames * 2; ++i) {
        out[i] = std::tanh(out[i]);
    }

    return oboe::DataCallbackResult::Continue;
}

void PianoEngine::onErrorAfterClose(oboe::AudioStream* /*audioStream*/, oboe::Result error) {
    LOGE("Oboe stream closed with error: %s. Restarting...", oboe::convertToText(error));
    if (error == oboe::Result::ErrorDisconnected) {
        start();
    }
}
