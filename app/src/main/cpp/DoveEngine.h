#pragma once

#include <oboe/Oboe.h>
#include <array>
#include <atomic>
#include <cstdint>
#include <memory>
#include <vector>

#include "DspEffects.h"
#include "PolySynth.h"
#include "DrumPads.h"
#include "SamplerInstrument.h"

enum class InstrumentType : int {
    Grand = 0,
    PolySynth = 1,
    Pads = 2,
    Sampler = 3
};

struct SequencerNote {
    double beat = 0.0;
    uint8_t status = 0;
    uint8_t data1 = 0;
    uint8_t data2 = 0;
};

struct AutomationPoint {
    double beat = 0.0;
    int paramId = 0; // 0=volume, 1=pan, 2=cutoff
    float value = 0.5f;
};

struct DawTrack {
    bool active = false;
    InstrumentType instrument = InstrumentType::Grand;
    float volume = 0.85f;
    float pan = 0.0f;
    bool mute = false;
    bool solo = false;
    bool armed = false;

    PolySynth synth;
    DrumPads pads;
    SamplerInstrument sampler;
    std::array<FxSlot, 8> fx;

    std::vector<SequencerNote> clipEvents;
    std::vector<AutomationPoint> automation;
};

class DoveEngine : public oboe::AudioStreamDataCallback,
                   public oboe::AudioStreamErrorCallback {
public:
    static constexpr int kMaxTracks = 64;
    static constexpr int kMaxFramesPerBlock = 2048;

    DoveEngine() = default;
    ~DoveEngine() override;

    bool start();
    void stop();

    // MIDI & Live Input
    void pushMidiEvent(int trackIdx, uint8_t status, uint8_t data1, uint8_t data2);

    // Transport
    void setPlaying(bool play);
    void setRecording(bool rec);
    void setBpm(float bpm);
    void setMetronome(bool enabled);
    void setLoop(bool enabled, double startBeat, double endBeat);
    void setPlayheadBeat(double beat);
    double getPlayheadBeat() const { return mPlayheadBeat.load(std::memory_order_relaxed); }
    bool isPlaying() const { return mPlaying.load(std::memory_order_relaxed); }

    // Track Controls
    void setTrackActive(int trackIdx, bool active);
    void setTrackInstrument(int trackIdx, InstrumentType type);
    void setTrackVolume(int trackIdx, float vol);
    void setTrackPan(int trackIdx, float pan);
    void setTrackMute(int trackIdx, bool mute);
    void setTrackSolo(int trackIdx, bool solo);
    void setTrackArmed(int trackIdx, bool armed);
    void setTrackSustainLoop(int trackIdx, bool enabled);

    // Synth & FX Params
    void setSynthParam(int trackIdx, int paramId, float value);
    void setSamplerAdsr(int trackIdx, float a, float d, float s, float r);
    void setSynthFxSlot(int trackIdx, int slotIdx, FxType type, bool enabled);
    void setSynthFxParam(int trackIdx, int slotIdx, int paramId, float value);

    void setFxSlot(int trackIdx, int slotIdx, FxType type, bool enabled);
    void setFxParam(int trackIdx, int slotIdx, int paramId, float value);
    float getFxGainReduction(int trackIdx, int slotIdx) const;

    // Master Bus Controls
    void setMasterVolume(float vol);
    void setMasterPan(float pan);
    void setMasterFxSlot(int slotIdx, FxType type, bool enabled);
    void setMasterFxParam(int slotIdx, int paramId, float value);

    // Sequencer & Automation
    void clearTrackEvents(int trackIdx);
    void addTrackEvent(int trackIdx, double beat, uint8_t status, uint8_t data1, uint8_t data2);
    void clearTrackAutomation(int trackIdx);
    void addTrackAutomation(int trackIdx, double beat, int paramId, float value);

    // Per-Track Sample Loading
    void clearTrackSamples(int trackIdx);
    void addTrackSampleRegion(int trackIdx, int rootNote, int lowNote, int highNote,
                              int lowVel, int highVel, int sampleRate,
                              int channels, const float* pcmData, size_t numFrames);
    void setPadSample(int trackIdx, int padIdx, int sampleRate, int channels,
                      const float* pcmData, size_t numFrames);

    int getSampleRate() const { return mSampleRate; }
    int getFramesPerBurst() const { return mFramesPerBurst; }
    int getExportProgress() const { return mExportProgressPct.load(std::memory_order_relaxed); }
    void renderOffline(float* outInterleaved, int32_t totalFrames, int targetSampleRate,
                       double startBeat = 0.0, int isolatedTrackIdx = -1);

    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream* audioStream,
        void* audioData,
        int32_t numFrames) override;

    void onErrorAfterClose(oboe::AudioStream* audioStream, oboe::Result error) override;

private:
    struct LiveMidiMsg {
        int trackIdx = 0;
        uint8_t status = 0;
        uint8_t data1 = 0;
        uint8_t data2 = 0;
    };

    void processLiveMidi();
    void dispatchMidiToTrack(int trackIdx, uint8_t status, uint8_t data1, uint8_t data2);
    void evaluateAutomation(int trackIdx, double beat);
    void silenceAllVoices();

    std::shared_ptr<oboe::AudioStream> mStream;
    int mSampleRate = 48000;
    int mFramesPerBurst = 192;

    std::array<DawTrack, kMaxTracks> mTracks;
    float mMasterVolume = 1.0f;
    float mMasterPan = 0.0f;
    std::array<FxSlot, 8> mMasterFx;

    // Transport state
    std::atomic<bool> mPlaying{false};
    std::atomic<bool> mRecording{false};
    std::atomic<bool> mMetronome{true};
    std::atomic<bool> mLooping{true};
    std::atomic<int> mIsolatedTrack{-1};
    std::atomic<float> mBpm{120.0f};
    std::atomic<double> mPlayheadBeat{0.0};
    std::atomic<bool> mSeekClearVoices{false};
    std::atomic<bool> mOfflineRendering{false};
    std::atomic<bool> mInLiveCallback{false};
    std::atomic<int> mExportProgressPct{0};
    double mLoopStart = 0.0;
    double mLoopEnd = 16.0;
    int mLastMetronomeBeat = -1;
    float mMetronomeEnv = 0.0f;
    double mMetronomePhase = 0.0;

    // Lock-free MIDI queue
    static constexpr int kQueueSize = 1024;
    std::array<LiveMidiMsg, kQueueSize> mMidiQueue{};
    std::atomic<size_t> mWriteIdx{0};
    std::atomic<size_t> mReadIdx{0};

    // Pre-allocated scratch buffers
    std::array<float, kMaxFramesPerBlock> mTrackL{};
    std::array<float, kMaxFramesPerBlock> mTrackR{};
    std::array<float, kMaxFramesPerBlock> mMasterL{};
    std::array<float, kMaxFramesPerBlock> mMasterR{};
};
