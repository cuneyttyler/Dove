#include "DoveEngine.h"
#include <algorithm>
#include <cmath>
#include <thread>
#include <android/log.h>

#define LOG_TAG "DoveEngine"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

DoveEngine::~DoveEngine() {
    stop();
}

bool DoveEngine::start() {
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

    mSampleRate = mStream->getSampleRate();
    mFramesPerBurst = mStream->getFramesPerBurst();
    mStream->setBufferSizeInFrames(mFramesPerBurst * 2);

    for (auto& track : mTracks) {
        track.synth.init(mSampleRate);
        for (auto& slot : track.fx) {
            slot.init(mSampleRate);
        }
    }
    for (auto& slot : mMasterFx) {
        slot.init(mSampleRate);
    }

    result = mStream->requestStart();
    if (result != oboe::Result::OK) {
        LOGE("Failed to start Oboe stream: %s", oboe::convertToText(result));
        mStream->close();
        mStream.reset();
        return false;
    }

    LOGI("DoveEngine started: %d Hz, %d frames/burst", mSampleRate, mFramesPerBurst);
    return true;
}

void DoveEngine::stop() {
    if (mStream) {
        mStream->stop();
        mStream->close();
        mStream.reset();
    }
}

void DoveEngine::pushMidiEvent(int trackIdx, uint8_t status, uint8_t data1, uint8_t data2) {
    size_t w = mWriteIdx.load(std::memory_order_relaxed);
    size_t next = (w + 1) % kQueueSize;
    if (next == mReadIdx.load(std::memory_order_acquire)) return;
    mMidiQueue[w] = {trackIdx, status, data1, data2};
    mWriteIdx.store(next, std::memory_order_release);
}

void DoveEngine::silenceAllVoices() {
    for (auto& t : mTracks) {
        t.synth.allNotesOff();
        t.sampler.allNotesOff();
        t.pads.allNotesOff();
    }
    mMetronomeEnv = 0.0f;
}

void DoveEngine::setPlaying(bool play) {
    mPlaying.store(play, std::memory_order_relaxed);
    if (!play) {
        mLastMetronomeBeat = -1;
        mSeekClearVoices.store(true, std::memory_order_release);
        if (!mStream) silenceAllVoices();
    }
}

void DoveEngine::setRecording(bool rec) { mRecording.store(rec, std::memory_order_relaxed); }
void DoveEngine::setBpm(float bpm) { mBpm.store(std::clamp(bpm, 40.0f, 240.0f), std::memory_order_relaxed); }
void DoveEngine::setMetronome(bool enabled) { mMetronome.store(enabled, std::memory_order_relaxed); }
void DoveEngine::setLoop(bool enabled, double startBeat, double endBeat) {
    mLooping.store(enabled, std::memory_order_relaxed);
    mLoopStart = startBeat;
    mLoopEnd = std::max(startBeat + 1.0, endBeat);
}
void DoveEngine::setPlayheadBeat(double beat) {
    mPlayheadBeat.store(std::max(0.0, beat), std::memory_order_relaxed);
    mSeekClearVoices.store(true, std::memory_order_release);
    if (!mStream) silenceAllVoices();
}

void DoveEngine::setTrackActive(int trackIdx, bool active) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) mTracks[trackIdx].active = active;
}
void DoveEngine::setTrackInstrument(int trackIdx, InstrumentType type) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) mTracks[trackIdx].instrument = type;
}
void DoveEngine::setTrackVolume(int trackIdx, float vol) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) mTracks[trackIdx].volume = std::clamp(vol, 0.0f, 4.0f);
}
void DoveEngine::setTrackPan(int trackIdx, float pan) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) mTracks[trackIdx].pan = std::clamp(pan, -1.0f, 1.0f);
}
void DoveEngine::setTrackMute(int trackIdx, bool mute) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) mTracks[trackIdx].mute = mute;
}
void DoveEngine::setTrackSolo(int trackIdx, bool solo) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) mTracks[trackIdx].solo = solo;
}
void DoveEngine::setTrackArmed(int trackIdx, bool armed) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) mTracks[trackIdx].armed = armed;
}
void DoveEngine::setTrackSustainLoop(int trackIdx, bool enabled) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) mTracks[trackIdx].sampler.setSustainLoop(enabled);
}

void DoveEngine::setSynthParam(int trackIdx, int paramId, float value) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) {
        mTracks[trackIdx].synth.setParam(paramId, value);
    }
}

void DoveEngine::setSamplerAdsr(int trackIdx, float a, float d, float s, float r) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) {
        mTracks[trackIdx].sampler.setAdsr(a, d, s, r);
        mTracks[trackIdx].pads.setAdsr(a, d, s, r);
    }
}

void DoveEngine::setSynthFxSlot(int trackIdx, int slotIdx, FxType type, bool enabled) {
    if (trackIdx < 0 || trackIdx >= kMaxTracks || slotIdx < 0 || slotIdx >= 3) return;
    mTracks[trackIdx].synth.synthFx[slotIdx].configure(type, enabled, mSampleRate);
}

void DoveEngine::setSynthFxParam(int trackIdx, int slotIdx, int paramId, float value) {
    if (trackIdx < 0 || trackIdx >= kMaxTracks || slotIdx < 0 || slotIdx >= 3) return;
    if (paramId >= 0 && paramId < 8) {
        mTracks[trackIdx].synth.synthFx[slotIdx].params[paramId] = std::clamp(value, 0.0f, 1.0f);
    }
}

void DoveEngine::setFxSlot(int trackIdx, int slotIdx, FxType type, bool enabled) {
    if (trackIdx < 0 || trackIdx >= kMaxTracks || slotIdx < 0 || slotIdx >= 8) return;
    mTracks[trackIdx].fx[slotIdx].configure(type, enabled, mSampleRate);
}

void DoveEngine::setFxParam(int trackIdx, int slotIdx, int paramId, float value) {
    if (trackIdx < 0 || trackIdx >= kMaxTracks || slotIdx < 0 || slotIdx >= 8) return;
    if (paramId >= 0 && paramId < 8) {
        mTracks[trackIdx].fx[slotIdx].params[paramId] = std::clamp(value, 0.0f, 1.0f);
    }
}

float DoveEngine::getFxGainReduction(int trackIdx, int slotIdx) const {
    if (trackIdx < 0 || trackIdx >= kMaxTracks || slotIdx < 0 || slotIdx >= 8) return 0.0f;
    return mTracks[trackIdx].fx[slotIdx].gainReductionDb;
}

void DoveEngine::setMasterVolume(float vol) { mMasterVolume = std::clamp(vol, 0.0f, 4.0f); }
void DoveEngine::setMasterPan(float pan) { mMasterPan = std::clamp(pan, -1.0f, 1.0f); }
void DoveEngine::setMasterFxSlot(int slotIdx, FxType type, bool enabled) {
    if (slotIdx < 0 || slotIdx >= 8) return;
    mMasterFx[slotIdx].configure(type, enabled, mSampleRate);
}
void DoveEngine::setMasterFxParam(int slotIdx, int paramId, float value) {
    if (slotIdx < 0 || slotIdx >= 8 || paramId < 0 || paramId >= 8) return;
    mMasterFx[slotIdx].params[paramId] = std::clamp(value, 0.0f, 1.0f);
}

void DoveEngine::clearTrackEvents(int trackIdx) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) mTracks[trackIdx].clipEvents.clear();
}

void DoveEngine::addTrackEvent(int trackIdx, double beat, uint8_t status, uint8_t data1, uint8_t data2) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) {
        mTracks[trackIdx].clipEvents.push_back({beat, status, data1, data2});
    }
}

void DoveEngine::clearTrackAutomation(int trackIdx) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) mTracks[trackIdx].automation.clear();
}

void DoveEngine::addTrackAutomation(int trackIdx, double beat, int paramId, float value) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) {
        mTracks[trackIdx].automation.push_back({beat, paramId, value});
    }
}

void DoveEngine::clearTrackSamples(int trackIdx) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) mTracks[trackIdx].sampler.clearSamples();
}

void DoveEngine::addTrackSampleRegion(int trackIdx, int rootNote, int lowNote, int highNote,
                                      int lowVel, int highVel, int sampleRate,
                                      int channels, const float* pcmData, size_t numFrames) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) {
        mTracks[trackIdx].sampler.addZone(rootNote, lowNote, highNote, lowVel, highVel,
                                          sampleRate, channels, pcmData, numFrames);
    }
}

void DoveEngine::setPadSample(int trackIdx, int padIdx, int sampleRate, int channels,
                              const float* pcmData, size_t numFrames) {
    if (trackIdx >= 0 && trackIdx < kMaxTracks) {
        mTracks[trackIdx].pads.setPadSample(padIdx, sampleRate, channels, pcmData, numFrames);
    }
}

void DoveEngine::processLiveMidi() {
    size_t r = mReadIdx.load(std::memory_order_relaxed);
    size_t w = mWriteIdx.load(std::memory_order_acquire);
    while (r != w) {
        const auto& msg = mMidiQueue[r];
        dispatchMidiToTrack(msg.trackIdx, msg.status, msg.data1, msg.data2);
        r = (r + 1) % kQueueSize;
    }
    mReadIdx.store(r, std::memory_order_release);
}

void DoveEngine::dispatchMidiToTrack(int trackIdx, uint8_t status, uint8_t data1, uint8_t data2) {
    if (trackIdx < 0 || trackIdx >= kMaxTracks) return;
    auto& track = mTracks[trackIdx];
    uint8_t type = status & 0xF0;

    if (track.instrument == InstrumentType::Grand || track.instrument == InstrumentType::Sampler) {
        if (type == 0x90 && data2 > 0) {
            track.sampler.noteOn(data1, data2, mSampleRate);
        } else if (type == 0x80 || (type == 0x90 && data2 == 0)) {
            track.sampler.noteOff(data1);
        } else if (type == 0xB0) {
            if (data1 == 64) track.sampler.setSustain(data2 >= 64);
            else if (data1 == 123) track.sampler.allNotesOff();
        }
    } else if (track.instrument == InstrumentType::PolySynth) {
        if (type == 0x90 && data2 > 0) track.synth.noteOn(data1, data2, mSampleRate);
        else if (type == 0x80 || (type == 0x90 && data2 == 0)) track.synth.noteOff(data1);
        else if (type == 0xB0 && data1 == 123) track.synth.allNotesOff();
    } else if (track.instrument == InstrumentType::Pads) {
        if (type == 0x90 && data2 > 0) {
            int padIdx = (data1 >= 36) ? (data1 - 36) % 16 : (data1 % 16);
            track.pads.triggerPad(padIdx, data2);
        }
    }
}

void DoveEngine::evaluateAutomation(int trackIdx, double beat) {
    auto& track = mTracks[trackIdx];
    if (track.automation.empty()) return;

    // Group latest/interpolated value per paramId (0..8)
    for (int pid = 0; pid <= 8; ++pid) {
        const AutomationPoint* prev = nullptr;
        const AutomationPoint* next = nullptr;
        for (const auto& pt : track.automation) {
            if (pt.paramId != pid) continue;
            if (pt.beat <= beat && (!prev || pt.beat > prev->beat)) prev = &pt;
            if (pt.beat >= beat && (!next || pt.beat < next->beat)) next = &pt;
        }
        if (!prev && !next) continue;
        float val = 0.0f;
        if (prev && next && next->beat > prev->beat) {
            float t = static_cast<float>((beat - prev->beat) / (next->beat - prev->beat));
            float smoothT = 0.5f - 0.5f * std::cos(t * 3.14159265358979323846f);
            val = prev->value + smoothT * (next->value - prev->value);
        } else if (prev) {
            val = prev->value;
        } else {
            val = next->value;
        }
        switch (pid) {
            case 0: track.volume = val * 3.0f; break;
            case 1: track.pan = val * 2.0f - 1.0f; break;
            case 2: track.synth.cutoff = val; break;
            case 3: track.synth.resonance = val; break;
            case 4: track.synth.filterDrive = val; break;
            case 5: track.synth.fmAmount = val; break;
            case 6: track.synth.osc1Level = val; break;
            case 7: track.synth.osc2Level = val; break;
            case 8: track.synth.lfo1Rate = 0.1f + val * 18.0f; break;
        }
    }
}

oboe::DataCallbackResult DoveEngine::onAudioReady(
    oboe::AudioStream* audioStream,
    void* audioData,
    int32_t numFrames) {

    const bool isLiveStream = (audioStream != nullptr);
    if (isLiveStream) {
        mInLiveCallback.store(true, std::memory_order_release);
        if (mOfflineRendering.load(std::memory_order_acquire)) {
            auto* out = static_cast<float*>(audioData);
            std::fill(out, out + static_cast<size_t>(numFrames) * 2, 0.0f);
            mInLiveCallback.store(false, std::memory_order_release);
            return oboe::DataCallbackResult::Continue;
        }
    }

    int32_t frames = std::min(numFrames, static_cast<int32_t>(kMaxFramesPerBlock));
    if (mSeekClearVoices.exchange(false, std::memory_order_acquire)) {
        silenceAllVoices();
    }
    if (!isLiveStream) {
        // Skip live MIDI input injection during offline export
    } else {
        processLiveMidi();
    }

    std::fill(mMasterL.begin(), mMasterL.begin() + frames, 0.0f);
    std::fill(mMasterR.begin(), mMasterR.begin() + frames, 0.0f);

    bool playing = mPlaying.load(std::memory_order_relaxed);
    float bpm = mBpm.load(std::memory_order_relaxed);
    double beatStart = mPlayheadBeat.load(std::memory_order_relaxed);
    double beatsPerSample = (bpm / 60.0) / mSampleRate;
    double beatEnd = beatStart + frames * beatsPerSample;

    if (playing) {
        for (int t = 0; t < kMaxTracks; ++t) {
            if (!mTracks[t].active) continue;
            for (const auto& ev : mTracks[t].clipEvents) {
                if (ev.beat >= beatStart && ev.beat < beatEnd) {
                    dispatchMidiToTrack(t, ev.status, ev.data1, ev.data2);
                }
            }
            evaluateAutomation(t, beatStart);
        }

        if (mMetronome.load(std::memory_order_relaxed)) {
            int curBeat = static_cast<int>(std::floor(beatStart));
            if (curBeat != mLastMetronomeBeat) {
                mLastMetronomeBeat = curBeat;
                mMetronomeEnv = 1.0f;
                mMetronomePhase = 0.0;
            }
        }
    }

    int iso = mIsolatedTrack.load(std::memory_order_relaxed);
    bool anySolo = false;
    if (iso < 0) {
        for (const auto& t : mTracks) {
            if (t.active && t.solo) { anySolo = true; break; }
        }
    }

    for (int t = 0; t < kMaxTracks; ++t) {
        auto& track = mTracks[t];
        if (!track.active) continue;
        if (iso >= 0) {
            if (t != iso) continue;
        } else {
            if (track.mute || (anySolo && !track.solo)) continue;
        }

        std::fill(mTrackL.begin(), mTrackL.begin() + frames, 0.0f);
        std::fill(mTrackR.begin(), mTrackR.begin() + frames, 0.0f);

        if (track.instrument == InstrumentType::Grand || track.instrument == InstrumentType::Sampler) {
            track.sampler.process(mTrackL.data(), mTrackR.data(), frames);
        } else if (track.instrument == InstrumentType::PolySynth) {
            track.synth.process(mTrackL.data(), mTrackR.data(), frames, mSampleRate, bpm);
        } else if (track.instrument == InstrumentType::Pads) {
            track.pads.process(mTrackL.data(), mTrackR.data(), frames, mSampleRate);
        }

        for (auto& slot : track.fx) {
            slot.process(mTrackL.data(), mTrackR.data(), frames, mSampleRate, bpm);
        }

        float gainL = track.volume * (1.0f - std::max(0.0f, track.pan));
        float gainR = track.volume * (1.0f + std::min(0.0f, track.pan));
        for (int i = 0; i < frames; ++i) {
            mMasterL[i] += mTrackL[i] * gainL;
            mMasterR[i] += mTrackR[i] * gainR;
        }
    }

    // Metronome click
    if (playing && mMetronomeEnv > 0.001f) {
        double freq = (mLastMetronomeBeat % 4 == 0) ? 1200.0 : 800.0;
        double inc = (2.0 * M_PI * freq) / mSampleRate;
        for (int i = 0; i < frames; ++i) {
            float click = static_cast<float>(std::sin(mMetronomePhase)) * mMetronomeEnv * 0.25f;
            mMasterL[i] += click;
            mMasterR[i] += click;
            mMetronomePhase += inc;
            mMetronomeEnv *= 0.9985f;
        }
    }

    if (playing) {
        if (mLooping.load(std::memory_order_relaxed) && beatEnd >= mLoopEnd) {
            silenceAllVoices();
            beatEnd = mLoopStart;
        }
        mPlayheadBeat.store(beatEnd, std::memory_order_relaxed);
    }

    for (auto& slot : mMasterFx) {
        slot.process(mMasterL.data(), mMasterR.data(), frames, mSampleRate, bpm);
    }

    float mGainL = mMasterVolume * 1.45f * (1.0f - std::max(0.0f, mMasterPan));
    float mGainR = mMasterVolume * 1.45f * (1.0f + std::min(0.0f, mMasterPan));

    auto softLimit = [](float x) -> float {
        float ax = std::fabs(x);
        if (ax <= 0.78f) return x;
        float over = 0.78f + 0.215f * std::tanh((ax - 0.78f) * 4.0f);
        return (x >= 0.0f) ? over : -over;
    };

    auto* out = static_cast<float*>(audioData);
    for (int i = 0; i < frames; ++i) {
        out[i * 2] = softLimit(mMasterL[i] * mGainL);
        out[i * 2 + 1] = softLimit(mMasterR[i] * mGainR);
    }

    if (isLiveStream) {
        mInLiveCallback.store(false, std::memory_order_release);
    }
    return oboe::DataCallbackResult::Continue;
}

void DoveEngine::onErrorAfterClose(oboe::AudioStream* /*audioStream*/, oboe::Result error) {
    LOGE("Oboe stream closed: %s", oboe::convertToText(error));
    if (error == oboe::Result::ErrorDisconnected) start();
}

void DoveEngine::renderOffline(float* outInterleaved, int32_t totalFrames, int targetSampleRate,
                               double startBeat, int isolatedTrackIdx) {
    mExportProgressPct.store(0, std::memory_order_relaxed);
    // Silence live Oboe audio output and wait for any in-flight live callback to finish.
    mOfflineRendering.store(true, std::memory_order_release);
    while (mInLiveCallback.load(std::memory_order_acquire)) {
        std::this_thread::yield();
    }

    int savedSr = mSampleRate;
    bool savedPlaying = mPlaying.load(std::memory_order_relaxed);
    bool savedLoop = mLooping.load(std::memory_order_relaxed);
    bool savedMetro = mMetronome.load(std::memory_order_relaxed);
    double savedBeat = mPlayheadBeat.load(std::memory_order_relaxed);

    mSampleRate = targetSampleRate;
    silenceAllVoices();
    mSeekClearVoices.store(false, std::memory_order_release);
    for (auto& track : mTracks) {
        if (!track.active) continue;
        track.synth.init(targetSampleRate);
        for (auto& slot : track.fx) {
            slot.init(targetSampleRate);
        }
    }
    for (auto& slot : mMasterFx) {
        slot.init(targetSampleRate);
    }
    mIsolatedTrack.store(isolatedTrackIdx, std::memory_order_relaxed);
    mMetronome.store(false, std::memory_order_relaxed);
    mMetronomeEnv = 0.0f;
    mLastMetronomeBeat = -1;
    mPlayheadBeat.store(startBeat, std::memory_order_relaxed);
    mLooping.store(false, std::memory_order_relaxed);
    mPlaying.store(true, std::memory_order_relaxed);

    int32_t pos = 0;
    const int32_t block = 512;
    while (pos < totalFrames) {
        int32_t chunk = std::min(block, totalFrames - pos);
        onAudioReady(nullptr, outInterleaved + (pos * 2), chunk);
        pos += chunk;
        int pct = static_cast<int>((static_cast<int64_t>(pos) * 70LL) / std::max<int32_t>(1, totalFrames));
        mExportProgressPct.store(pct, std::memory_order_relaxed);
    }

    silenceAllVoices();
    mSeekClearVoices.store(false, std::memory_order_release);
    mIsolatedTrack.store(-1, std::memory_order_relaxed);
    mMetronome.store(savedMetro, std::memory_order_relaxed);
    mPlaying.store(savedPlaying, std::memory_order_relaxed);
    mLooping.store(savedLoop, std::memory_order_relaxed);
    mPlayheadBeat.store(savedBeat, std::memory_order_relaxed);
    mSampleRate = savedSr;
    for (auto& track : mTracks) {
        if (!track.active) continue;
        track.synth.init(savedSr);
        for (auto& slot : track.fx) {
            slot.init(savedSr);
        }
    }
    for (auto& slot : mMasterFx) {
        slot.init(savedSr);
    }
    mExportProgressPct.store(70, std::memory_order_relaxed);
    mOfflineRendering.store(false, std::memory_order_release);
}
