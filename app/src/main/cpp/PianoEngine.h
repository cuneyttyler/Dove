#pragma once

#include "InsLoader.h"
#include <oboe/Oboe.h>
#include <array>
#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>
#include <thread>
#include <vector>

struct MidiEvent {
    uint8_t status = 0;
    uint8_t data1 = 0;
    uint8_t data2 = 0;
};

class PianoEngine : public oboe::AudioStreamDataCallback,
                    public oboe::AudioStreamErrorCallback {
public:
    static constexpr int kMaxVoices = 128;
    static constexpr int kRingBufferSize = 2048;
    static constexpr uint32_t kStreamRingFrames = 32768; // ~0.74s @ 44.1kHz
    static constexpr uint32_t kStreamChunkFrames = 8192; // 32 KB per pread

    PianoEngine() = default;
    ~PianoEngine() override;

    bool start();
    void stop();

    bool loadInsFromFd(int fd, int64_t fileSize);
    bool loadInsFromPath(const char* path);
    bool isInsLoaded() const;
    int getInsActiveSamples() const;
    int getInsLayersPerKey() const;

    void pushMidiEvent(uint8_t status, uint8_t data1, uint8_t data2);
    void allNotesOff();

    void setMasterGain(float gain) { mMasterGain.store(gain, std::memory_order_relaxed); }
    void setVelocityCurve(int curve) { mVelocityCurve.store(curve, std::memory_order_relaxed); }
    void setTranspose(int semitones) { mTranspose.store(semitones, std::memory_order_relaxed); }
    void setInvertSustain(bool invert);
    void setReverbWet(float wet) { mReverbWet.store(wet, std::memory_order_relaxed); }

    int getSampleRate() const { return mOutputSampleRate.load(std::memory_order_relaxed); }
    int getFramesPerBurst() const { return mFramesPerBurst.load(std::memory_order_relaxed); }
    int getActiveVoiceCount() const { return mActiveVoices.load(std::memory_order_relaxed); }
    bool isAAudio() const { return mIsAAudio.load(std::memory_order_relaxed); }
    bool isSustainDown() const { return mSustainEffective.load(std::memory_order_relaxed); }

    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream* audioStream,
        void* audioData,
        int32_t numFrames) override;

    void onErrorAfterClose(
        oboe::AudioStream* audioStream,
        oboe::Result error) override;

private:
    struct Voice {
        std::atomic<bool> active{false};
        std::atomic<bool> streamerBusy{false};
        std::atomic<uint32_t> generation{0};

        bool releasing = false;
        bool sustained = false;
        bool sostenuto = false;
        int midiNote = 60;
        int soundingNote = 60;
        int recIdx = -1;
        float gain = 1.0f;
        float softGain = 1.0f;
        double position = 0.0;
        double pitchRatio = 1.0;
        float envLevel = 1.0f;
        float releaseRate = 0.0001f;

        std::atomic<uint32_t> playFrame{0};
        std::atomic<uint32_t> bufferedEnd{0};
        std::vector<int16_t> streamRing; // kStreamRingFrames * 2

        // Fallback synth when no .ins is loaded
        double synthPhase = 0.0;
        double synthInc = 0.0;
        float synthDecay = 0.9999f;
    };

    void processMidiEvents();
    void handleNoteOn(int note, int velocity);
    void handleNoteOff(int note);
    void handleSustain(bool rawDown);
    void handleSostenuto(bool down);
    void wakeStreamer();
    void streamerLoop();

    std::shared_ptr<oboe::AudioStream> mStream;
    std::atomic<int> mOutputSampleRate{48000};
    std::atomic<int> mFramesPerBurst{192};
    std::atomic<bool> mIsAAudio{false};

    std::array<Voice, kMaxVoices> mVoices{};
    std::atomic<int> mActiveVoices{0};

    // Instrument protected by atomic swap pointer for safe reload
    std::mutex mInsMutex;
    std::shared_ptr<InsInstrument> mInstrument;
    std::atomic<bool> mInstrumentReady{false};

    // Background disk streamer
    int mEventFd = -1;
    std::atomic<bool> mStreamerRunning{false};
    std::thread mStreamerThread;

    // Parameters
    std::atomic<float> mMasterGain{2.8f};
    std::atomic<int> mVelocityCurve{1}; // 0=Soft, 1=Normal, 2=Loud, 3=Max
    std::atomic<int> mTranspose{0};
    std::atomic<bool> mInvertSustain{false};
    std::atomic<bool> mRawSustainDown{false};
    std::atomic<bool> mSustainEffective{false};
    std::atomic<bool> mSoftPedal{false};
    std::atomic<float> mReverbWet{0.12f};

    // Lock-free SPSC MIDI ring buffer
    std::array<MidiEvent, kRingBufferSize> mMidiQueue{};
    std::atomic<size_t> mWriteIndex{0};
    std::atomic<size_t> mReadIndex{0};

    // Lightweight stereo Schroeder reverb buffers
    static constexpr int kNumCombs = 4;
    static constexpr int kNumAllpass = 2;
    std::array<std::vector<float>, kNumCombs> mCombL, mCombR;
    std::array<int, kNumCombs> mCombIdxL{}, mCombIdxR{};
    std::array<float, kNumCombs> mCombFilterL{}, mCombFilterR{};
    std::array<std::vector<float>, kNumAllpass> mApL, mApR;
    std::array<int, kNumAllpass> mApIdxL{}, mApIdxR{};
    void initReverb(int sampleRate);
    void processReverb(float* out, int numFrames, float wet);
};
