#include "PianoEngine.h"
#include <android/log.h>
#include <poll.h>
#include <sys/eventfd.h>
#include <unistd.h>
#include <algorithm>
#include <chrono>
#include <cmath>

#define LOG_TAG "PianoEngine"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
inline float softLimit(float x) {
    const float ax = std::abs(x);
    if (ax <= 0.78f) return x;
    const float excess = ax - 0.78f;
    const float compressed = 0.78f + (0.21f * excess) / (0.21f + excess);
    return (x >= 0.0f) ? compressed : -compressed;
}
} // namespace

PianoEngine::~PianoEngine() {
    stop();
}

bool PianoEngine::start() {
    for (auto& v : mVoices) {
        if (v.streamRing.empty()) {
            v.streamRing.resize(kStreamRingFrames * 2, 0);
        }
    }

    if (mEventFd < 0) {
        mEventFd = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
    }

    if (!mStreamerRunning.load(std::memory_order_relaxed)) {
        mStreamerRunning.store(true, std::memory_order_release);
        mStreamerThread = std::thread(&PianoEngine::streamerLoop, this);
    }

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

    int sr = mStream->getSampleRate();
    int fpb = mStream->getFramesPerBurst();
    mOutputSampleRate.store(sr, std::memory_order_relaxed);
    mFramesPerBurst.store(fpb, std::memory_order_relaxed);
    mIsAAudio.store(mStream->getAudioApi() == oboe::AudioApi::AAudio, std::memory_order_relaxed);
    mStream->setBufferSizeInFrames(fpb * 2);

    initReverb(sr);

    result = mStream->requestStart();
    if (result != oboe::Result::OK) {
        LOGE("Failed to start Oboe stream: %s", oboe::convertToText(result));
        mStream->close();
        mStream.reset();
        return false;
    }

    LOGI("Oboe started: sr=%d, burst=%d, api=%s",
         sr, fpb, mIsAAudio.load() ? "AAudio" : "OpenSLES");
    return true;
}

void PianoEngine::stop() {
    if (mStream) {
        mStream->stop();
        mStream->close();
        mStream.reset();
    }

    if (mStreamerRunning.exchange(false, std::memory_order_acq_rel)) {
        wakeStreamer();
        if (mStreamerThread.joinable()) {
            mStreamerThread.join();
        }
    }

    if (mEventFd >= 0) {
        ::close(mEventFd);
        mEventFd = -1;
    }
}

bool PianoEngine::loadInsFromFd(int fd, int64_t fileSize) {
    auto inst = std::make_shared<InsInstrument>();
    if (!inst->loadFromFd(fd, fileSize)) {
        return false;
    }
    allNotesOff();
    {
        std::lock_guard<std::mutex> lock(mInsMutex);
        mInstrumentReady.store(false, std::memory_order_release);
        mInstrument = std::move(inst);
        mInstrumentReady.store(true, std::memory_order_release);
    }
    return true;
}

bool PianoEngine::loadInsFromPath(const char* path) {
    auto inst = std::make_shared<InsInstrument>();
    if (!inst->loadFromPath(path)) {
        return false;
    }
    allNotesOff();
    {
        std::lock_guard<std::mutex> lock(mInsMutex);
        mInstrumentReady.store(false, std::memory_order_release);
        mInstrument = std::move(inst);
        mInstrumentReady.store(true, std::memory_order_release);
    }
    return true;
}

bool PianoEngine::isInsLoaded() const {
    return mInstrumentReady.load(std::memory_order_acquire);
}

int PianoEngine::getInsActiveSamples() const {
    std::lock_guard<std::mutex> lock(const_cast<std::mutex&>(mInsMutex));
    return mInstrument ? mInstrument->getActiveSampleCount() : 0;
}

int PianoEngine::getInsLayersPerKey() const {
    std::lock_guard<std::mutex> lock(const_cast<std::mutex&>(mInsMutex));
    return mInstrument ? mInstrument->getLayersPerKey() : 0;
}

void PianoEngine::pushMidiEvent(uint8_t status, uint8_t data1, uint8_t data2) {
    size_t writeIdx = mWriteIndex.load(std::memory_order_relaxed);
    size_t nextIdx = (writeIdx + 1) % kRingBufferSize;
    if (nextIdx == mReadIndex.load(std::memory_order_acquire)) {
        return; // Queue full
    }
    mMidiQueue[writeIdx] = {status, data1, data2};
    mWriteIndex.store(nextIdx, std::memory_order_release);
}

void PianoEngine::allNotesOff() {
    for (auto& v : mVoices) {
        v.active.store(false, std::memory_order_release);
        v.generation.fetch_add(1, std::memory_order_acq_rel);
        v.releasing = false;
        v.sustained = false;
        v.sostenuto = false;
    }
    mRawSustainDown.store(false, std::memory_order_relaxed);
    mSustainEffective.store(false, std::memory_order_relaxed);
}

void PianoEngine::setInvertSustain(bool invert) {
    mInvertSustain.store(invert, std::memory_order_relaxed);
    handleSustain(mRawSustainDown.load(std::memory_order_relaxed));
}

void PianoEngine::wakeStreamer() {
    if (mEventFd >= 0) {
        uint64_t one = 1;
        ssize_t r = ::write(mEventFd, &one, sizeof(one));
        (void)r;
    }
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
            } else if (ev.data1 == 66) {
                handleSostenuto(ev.data2 >= 64);
            } else if (ev.data1 == 67) {
                mSoftPedal.store(ev.data2 >= 64, std::memory_order_relaxed);
            } else if (ev.data1 == 120 || ev.data1 == 123) {
                allNotesOff();
            }
        }

        readIdx = (readIdx + 1) % kRingBufferSize;
    }
    mReadIndex.store(readIdx, std::memory_order_release);
}

void PianoEngine::handleNoteOn(int note, int velocity) {
    const int sr = mOutputSampleRate.load(std::memory_order_relaxed);
    const int transpose = mTranspose.load(std::memory_order_relaxed);
    const int soundingNote = std::clamp(note + transpose, 0, 127);

    // Gently damp any already-sustained voice on the same note so repeated notes stay clean
    for (auto& v : mVoices) {
        if (v.active.load(std::memory_order_relaxed) && v.midiNote == note && v.sustained && !v.releasing) {
            v.sustained = false;
            v.releasing = true;
            v.releaseRate = 1.0f / std::max(1.0f, 0.06f * sr);
        }
    }

    // Find free voice slot not currently being written by streamer
    Voice* target = nullptr;
    for (auto& v : mVoices) {
        if (!v.active.load(std::memory_order_relaxed) && !v.streamerBusy.load(std::memory_order_acquire)) {
            target = &v;
            break;
        }
    }

    // Smart voice stealing: prefer releasing voices with lowest envelope, then oldest/lowest env
    if (!target) {
        float bestScore = 1e9f;
        for (auto& v : mVoices) {
            if (v.streamerBusy.load(std::memory_order_acquire)) continue;
            float score = v.envLevel + (v.releasing ? 0.0f : 2.0f);
            if (score < bestScore) {
                bestScore = score;
                target = &v;
            }
        }
    }
    if (!target) return;

    // Velocity curve
    float vNorm = std::clamp(velocity / 127.0f, 0.02f, 1.0f);
    int curve = mVelocityCurve.load(std::memory_order_relaxed);
    float shapedVel = vNorm;
    switch (curve) {
        case 0: shapedVel = 0.15f + 0.85f * std::pow(vNorm, 1.8f); break; // Soft
        case 1: shapedVel = 0.25f + 0.75f * std::pow(vNorm, 1.25f); break; // Normal
        case 2: shapedVel = 0.40f + 0.60f * std::pow(vNorm, 0.85f); break; // Loud
        case 3: shapedVel = 0.75f + 0.25f * vNorm; break;                  // Max
        default: break;
    }

    // Treble presence compensation (upper register samples have lower RMS)
    float trebleBoost = 1.0f;
    if (soundingNote > 60) {
        trebleBoost = 1.0f + 0.55f * std::min(1.0f, (soundingNote - 60) / 48.0f);
    }

    target->generation.fetch_add(1, std::memory_order_acq_rel);
    target->releasing = false;
    target->sustained = false;
    target->sostenuto = false;
    target->midiNote = note;
    target->soundingNote = soundingNote;
    target->gain = shapedVel * trebleBoost;
    target->softGain = mSoftPedal.load(std::memory_order_relaxed) ? 0.76f : 1.0f;
    target->position = 0.0;
    target->envLevel = 1.0f;

    // Key-dependent natural damper release (bass ~320ms, treble ~150ms)
    float relSec = 0.32f - 0.17f * std::clamp((soundingNote - 21) / 87.0f, 0.0f, 1.0f);
    target->releaseRate = 1.0f / std::max(1.0f, relSec * sr);

    target->playFrame.store(0, std::memory_order_relaxed);
    target->bufferedEnd.store(0, std::memory_order_relaxed);
    target->recIdx = -1;

    if (mInstrumentReady.load(std::memory_order_acquire) && mInstrument) {
        int numKeys = mInstrument->getNumKeys();
        int layers = mInstrument->getLayersPerKey();
        int key = std::clamp(soundingNote - 21, 0, numKeys - 1);
        int rootMidi = 21 + key;
        int layer = std::clamp((velocity * layers) / 128, 0, layers - 1);
        int recIdx = key * layers + layer;

        const InsSampleMeta* meta = mInstrument->getSampleMeta(recIdx);
        if (meta && meta->totalFrames > 0) {
            target->recIdx = recIdx;
            target->bufferedEnd.store(meta->preloadFrames, std::memory_order_release);
            double semi = static_cast<double>(soundingNote - rootMidi);
            double rateRatio = static_cast<double>(meta->sampleRate) / sr;
            target->pitchRatio = rateRatio * std::pow(2.0, semi / 12.0);
        }
    }

    if (target->recIdx < 0) {
        double freq = 440.0 * std::pow(2.0, (soundingNote - 69) / 12.0);
        target->synthPhase = 0.0;
        target->synthInc = (2.0 * 3.14159265358979323846 * freq) / sr;
        target->synthDecay = 0.99992f;
    }

    target->active.store(true, std::memory_order_release);
    if (target->recIdx >= 0) {
        wakeStreamer();
    }
}

void PianoEngine::handleNoteOff(int note) {
    bool sustain = mSustainEffective.load(std::memory_order_relaxed);
    for (auto& v : mVoices) {
        if (v.active.load(std::memory_order_relaxed) && v.midiNote == note && !v.releasing) {
            if (sustain || v.sostenuto) {
                v.sustained = true;
            } else {
                v.releasing = true;
            }
        }
    }
}

void PianoEngine::handleSustain(bool rawDown) {
    mRawSustainDown.store(rawDown, std::memory_order_relaxed);
    bool effective = mInvertSustain.load(std::memory_order_relaxed) ? !rawDown : rawDown;
    mSustainEffective.store(effective, std::memory_order_relaxed);

    if (!effective) {
        for (auto& v : mVoices) {
            if (v.active.load(std::memory_order_relaxed) && v.sustained && !v.sostenuto) {
                v.sustained = false;
                v.releasing = true;
            }
        }
    }
}

void PianoEngine::handleSostenuto(bool down) {
    if (down) {
        for (auto& v : mVoices) {
            if (v.active.load(std::memory_order_relaxed) && !v.releasing) {
                v.sostenuto = true;
            }
        }
    } else {
        bool sustain = mSustainEffective.load(std::memory_order_relaxed);
        for (auto& v : mVoices) {
            if (v.active.load(std::memory_order_relaxed) && v.sostenuto) {
                v.sostenuto = false;
                if (v.sustained && !sustain) {
                    v.sustained = false;
                    v.releasing = true;
                }
            }
        }
    }
}

void PianoEngine::streamerLoop() {
    std::vector<int16_t> scratch(kStreamChunkFrames * 2);

    while (mStreamerRunning.load(std::memory_order_acquire)) {
        bool didWork = false;

        if (mInstrumentReady.load(std::memory_order_acquire) && mInstrument && mInstrument->isLoaded()) {
            int fd = mInstrument->getFd();

            for (auto& v : mVoices) {
                if (!v.active.load(std::memory_order_acquire)) continue;
                int recIdx = v.recIdx;
                if (recIdx < 0) continue;

                const InsSampleMeta* meta = mInstrument->getSampleMeta(recIdx);
                if (!meta) continue;

                uint32_t bufEnd = v.bufferedEnd.load(std::memory_order_acquire);
                if (bufEnd >= meta->totalFrames) continue;

                uint32_t playF = v.playFrame.load(std::memory_order_acquire);
                // Keep at least (kStreamRingFrames - kStreamChunkFrames) buffered ahead
                if (bufEnd > playF && (bufEnd - playF) >= (kStreamRingFrames - kStreamChunkFrames)) {
                    continue;
                }

                uint32_t gen = v.generation.load(std::memory_order_acquire);
                v.streamerBusy.store(true, std::memory_order_release);

                if (!v.active.load(std::memory_order_acquire) ||
                    v.generation.load(std::memory_order_acquire) != gen) {
                    v.streamerBusy.store(false, std::memory_order_release);
                    continue;
                }

                uint32_t toRead = std::min(kStreamChunkFrames, meta->totalFrames - bufEnd);
                off64_t fileOff = static_cast<off64_t>(meta->diskOffset) +
                                  static_cast<off64_t>(bufEnd - InsInstrument::kPreloadFrames) * 4;

                size_t bytesToRead = static_cast<size_t>(toRead) * 4;
                auto* dst = reinterpret_cast<uint8_t*>(scratch.data());
                size_t totalRead = 0;
                while (totalRead < bytesToRead) {
                    ssize_t n = pread64(fd, dst + totalRead, bytesToRead - totalRead,
                                        fileOff + static_cast<off64_t>(totalRead));
                    if (n <= 0) break;
                    totalRead += static_cast<size_t>(n);
                }

                uint32_t framesRead = static_cast<uint32_t>(totalRead / 4);
                if (framesRead > 0 &&
                    v.active.load(std::memory_order_acquire) &&
                    v.generation.load(std::memory_order_acquire) == gen) {
                    for (uint32_t k = 0; k < framesRead; ++k) {
                        uint32_t ringIdx = (bufEnd + k) % kStreamRingFrames;
                        v.streamRing[ringIdx * 2] = scratch[k * 2];
                        v.streamRing[ringIdx * 2 + 1] = scratch[k * 2 + 1];
                    }
                    v.bufferedEnd.store(bufEnd + framesRead, std::memory_order_release);
                    didWork = true;
                }

                v.streamerBusy.store(false, std::memory_order_release);
            }
        }

        if (!didWork && mEventFd >= 0) {
            struct pollfd pfd{mEventFd, POLLIN, 0};
            int timeoutMs = (mActiveVoices.load(std::memory_order_relaxed) > 0) ? 4 : 25;
            if (::poll(&pfd, 1, timeoutMs) > 0 && (pfd.revents & POLLIN)) {
                uint64_t val = 0;
                ssize_t r = ::read(mEventFd, &val, sizeof(val));
                (void)r;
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

    const float masterGain = mMasterGain.load(std::memory_order_relaxed);
    const bool hasIns = mInstrumentReady.load(std::memory_order_acquire) && mInstrument;
    int activeCount = 0;
    bool needStreamWake = false;

    for (auto& v : mVoices) {
        if (!v.active.load(std::memory_order_relaxed)) continue;
        activeCount++;

        const float voiceGain = v.gain * v.softGain * masterGain;

        if (hasIns && v.recIdx >= 0) {
            const InsSampleMeta* meta = mInstrument->getSampleMeta(v.recIdx);
            const int16_t* preload = mInstrument->getPreloadPtr(v.recIdx);
            if (!meta || !preload || meta->totalFrames < 2) {
                v.active.store(false, std::memory_order_release);
                continue;
            }

            const uint32_t totalFrames = meta->totalFrames;
            const uint32_t preloadFrames = meta->preloadFrames;
            const uint32_t bufEnd = v.bufferedEnd.load(std::memory_order_acquire);
            const uint32_t fadeStart = (totalFrames > 8820) ? (totalFrames - 8820) : totalFrames;

            auto readStereo = [&](uint32_t frameIdx, float& l, float& r) {
                if (frameIdx < preloadFrames) {
                    l = preload[frameIdx * 2] * (1.0f / 32768.0f);
                    r = preload[frameIdx * 2 + 1] * (1.0f / 32768.0f);
                } else if (frameIdx < bufEnd) {
                    uint32_t ri = frameIdx % kStreamRingFrames;
                    l = v.streamRing[ri * 2] * (1.0f / 32768.0f);
                    r = v.streamRing[ri * 2 + 1] * (1.0f / 32768.0f);
                } else {
                    l = 0.0f;
                    r = 0.0f;
                }
            };

            for (int32_t i = 0; i < numFrames; ++i) {
                uint32_t idx = static_cast<uint32_t>(v.position);
                if (idx >= totalFrames - 1) {
                    v.active.store(false, std::memory_order_release);
                    break;
                }

                float frac = static_cast<float>(v.position - idx);
                float l0, r0, l1, r1;
                readStereo(idx, l0, r0);
                readStereo(idx + 1, l1, r1);

                float left = l0 + frac * (l1 - l0);
                float right = r0 + frac * (r1 - r0);

                // Smooth 200ms fade-out at the very end of the sample
                float endFade = 1.0f;
                if (idx >= fadeStart) {
                    endFade = static_cast<float>(totalFrames - 1 - idx) /
                              static_cast<float>(totalFrames - 1 - fadeStart);
                }

                if (v.releasing) {
                    v.envLevel -= v.releaseRate;
                    if (v.envLevel <= 0.0f) {
                        v.active.store(false, std::memory_order_release);
                        break;
                    }
                }

                float env = v.envLevel * endFade * voiceGain;
                out[i * 2] += left * env;
                out[i * 2 + 1] += right * env;
                v.position += v.pitchRatio;
            }

            uint32_t curF = static_cast<uint32_t>(v.position);
            v.playFrame.store(curF, std::memory_order_release);
            if (bufEnd < totalFrames && (bufEnd - curF) < (kStreamRingFrames / 2)) {
                needStreamWake = true;
            }
        } else {
            // Fallback harmonic piano synth when no .ins is loaded
            for (int32_t i = 0; i < numFrames; ++i) {
                float s = static_cast<float>(
                    0.65 * std::sin(v.synthPhase) +
                    0.25 * std::sin(v.synthPhase * 2.0) +
                    0.10 * std::sin(v.synthPhase * 3.0)
                );
                v.synthPhase += v.synthInc;
                if (v.synthPhase > 6.28318530718) v.synthPhase -= 6.28318530718;

                v.envLevel *= v.synthDecay;
                if (v.releasing) v.envLevel -= v.releaseRate * 2.0f;
                if (v.envLevel <= 0.0005f) {
                    v.active.store(false, std::memory_order_release);
                    break;
                }
                float sample = s * v.envLevel * voiceGain * 0.45f;
                out[i * 2] += sample;
                out[i * 2 + 1] += sample;
            }
        }
    }

    if (needStreamWake) {
        wakeStreamer();
    }

    mActiveVoices.store(activeCount, std::memory_order_relaxed);

    float wet = mReverbWet.load(std::memory_order_relaxed);
    if (wet > 0.005f) {
        processReverb(out, numFrames, wet);
    }

    for (int32_t i = 0; i < numFrames * 2; ++i) {
        out[i] = softLimit(out[i]);
    }

    return oboe::DataCallbackResult::Continue;
}

void PianoEngine::initReverb(int sampleRate) {
    static constexpr int combTunings[kNumCombs] = {1116, 1188, 1277, 1356};
    static constexpr int apTunings[kNumAllpass] = {556, 441};
    double scale = sampleRate / 44100.0;

    for (int i = 0; i < kNumCombs; ++i) {
        int lenL = std::max(64, static_cast<int>(combTunings[i] * scale));
        int lenR = std::max(64, static_cast<int>((combTunings[i] + 23) * scale));
        mCombL[i].assign(lenL, 0.0f);
        mCombR[i].assign(lenR, 0.0f);
        mCombIdxL[i] = 0;
        mCombIdxR[i] = 0;
        mCombFilterL[i] = 0.0f;
        mCombFilterR[i] = 0.0f;
    }
    for (int i = 0; i < kNumAllpass; ++i) {
        int lenL = std::max(32, static_cast<int>(apTunings[i] * scale));
        int lenR = std::max(32, static_cast<int>((apTunings[i] + 23) * scale));
        mApL[i].assign(lenL, 0.0f);
        mApR[i].assign(lenR, 0.0f);
        mApIdxL[i] = 0;
        mApIdxR[i] = 0;
    }
}

void PianoEngine::processReverb(float* out, int numFrames, float wet) {
    const float feedback = 0.80f;
    const float damp = 0.25f;
    const float dry = 1.0f - wet * 0.25f;

    for (int32_t i = 0; i < numFrames; ++i) {
        float inL = out[i * 2];
        float inR = out[i * 2 + 1];
        float monoIn = (inL + inR) * 0.25f;

        float accL = 0.0f;
        float accR = 0.0f;

        for (int c = 0; c < kNumCombs; ++c) {
            int idxL = mCombIdxL[c];
            float yL = mCombL[c][idxL];
            mCombFilterL[c] = yL * (1.0f - damp) + mCombFilterL[c] * damp;
            mCombL[c][idxL] = monoIn + mCombFilterL[c] * feedback;
            mCombIdxL[c] = (idxL + 1) % static_cast<int>(mCombL[c].size());
            accL += yL;

            int idxR = mCombIdxR[c];
            float yR = mCombR[c][idxR];
            mCombFilterR[c] = yR * (1.0f - damp) + mCombFilterR[c] * damp;
            mCombR[c][idxR] = monoIn + mCombFilterR[c] * feedback;
            mCombIdxR[c] = (idxR + 1) % static_cast<int>(mCombR[c].size());
            accR += yR;
        }

        for (int a = 0; a < kNumAllpass; ++a) {
            int idxL = mApIdxL[a];
            float bufL = mApL[a][idxL];
            float yL = -accL + bufL;
            mApL[a][idxL] = accL + bufL * 0.5f;
            mApIdxL[a] = (idxL + 1) % static_cast<int>(mApL[a].size());
            accL = yL;

            int idxR = mApIdxR[a];
            float bufR = mApR[a][idxR];
            float yR = -accR + bufR;
            mApR[a][idxR] = accR + bufR * 0.5f;
            mApIdxR[a] = (idxR + 1) % static_cast<int>(mApR[a].size());
            accR = yR;
        }

        out[i * 2] = inL * dry + accL * wet;
        out[i * 2 + 1] = inR * dry + accR * wet;
    }
}

void PianoEngine::onErrorAfterClose(oboe::AudioStream* /*audioStream*/, oboe::Result error) {
    LOGE("Oboe stream error: %s. Restarting...", oboe::convertToText(error));
    if (error == oboe::Result::ErrorDisconnected) {
        start();
    }
}
