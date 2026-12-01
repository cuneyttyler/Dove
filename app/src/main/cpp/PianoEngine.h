#pragma once

#include <oboe/Oboe.h>
#include <array>
#include <atomic>
#include <cstdint>
#include <memory>
#include <vector>

struct SampleRegion {
    int rootNote = 60;
    int lowNote = 0;
    int highNote = 127;
    int lowVel = 0;
    int highVel = 127;
    int sampleRate = 44100;
    int channels = 2;
    std::vector<float> pcm; // interleaved stereo (or mono)
    size_t numFrames = 0;
};

struct MidiEvent {
    uint8_t status = 0;
    uint8_t data1 = 0;
    uint8_t data2 = 0;
};

class PianoEngine : public oboe::AudioStreamDataCallback,
                    public oboe::AudioStreamErrorCallback {
public:
    static constexpr int kMaxVoices = 64;
    static constexpr int kRingBufferSize = 1024;

    PianoEngine() = default;
    ~PianoEngine() override;

    bool start();
    void stop();

    void pushMidiEvent(uint8_t status, uint8_t data1, uint8_t data2);
    void clearSamples();
    void addSampleRegion(int rootNote, int lowNote, int highNote,
                         int lowVel, int highVel, int sampleRate,
                         int channels, const float* pcmData, size_t numFrames);

    int getSampleRate() const { return mOutputSampleRate; }
    void setSampleRate(int sr) { mOutputSampleRate = sr; }
    int getFramesPerBurst() const { return mFramesPerBurst; }
    int getActiveVoiceCount() const { return mActiveVoices.load(std::memory_order_relaxed); }

    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream* audioStream,
        void* audioData,
        int32_t numFrames) override;

    void onErrorAfterClose(
        oboe::AudioStream* audioStream,
        oboe::Result error) override;

private:
    struct Voice {
        bool active = false;
        bool releasing = false;
        bool sustained = false;
        int midiNote = 60;
        float velocity = 1.0f;
        double position = 0.0;
        double pitchRatio = 1.0;
        float envLevel = 1.0f;
        float releaseRate = 0.0005f;
        const SampleRegion* region = nullptr;

        // Fallback synth state when no sample is loaded
        double synthPhase = 0.0;
        double synthPhaseInc = 0.0;
        float synthDecay = 0.9997f;
    };

    void processMidiEvents();
    void handleNoteOn(int note, int velocity);
    void handleNoteOff(int note);
    void handleSustain(bool down);
    const SampleRegion* findBestRegion(int note, int velocity) const;

    std::shared_ptr<oboe::AudioStream> mStream;
    int mOutputSampleRate = 48000;
    int mFramesPerBurst = 192;

    std::array<Voice, kMaxVoices> mVoices{};
    std::vector<std::unique_ptr<SampleRegion>> mRegions;
    std::atomic<bool> mSustainPedal{false};
    std::atomic<int> mActiveVoices{0};

    // Lock-free SPSC ring buffer for MIDI events
    std::array<MidiEvent, kRingBufferSize> mMidiQueue{};
    std::atomic<size_t> mWriteIndex{0};
    std::atomic<size_t> mReadIndex{0};
};
