#pragma once

#include <cstdint>
#include <vector>

struct InsSampleMeta {
    uint64_t diskOffset = 0;   // Byte offset of frames [16384 .. totalFrames-1]
    uint32_t totalFrames = 0;  // Total stereo frames in sample
    uint32_t preloadFrames = 0; // min(totalFrames, 16384)
    uint32_t sampleRate = 44100;
    uint16_t channels = 2;
};

class InsInstrument {
public:
    static constexpr uint32_t kPreloadFrames = 16384;
    static constexpr uint32_t kPreloadSlotBytes = 65536; // 16384 * 2ch * 2bytes

    InsInstrument() = default;
    ~InsInstrument();

    InsInstrument(const InsInstrument&) = delete;
    InsInstrument& operator=(const InsInstrument&) = delete;

    bool loadFromFd(int fd, int64_t fileSize);
    bool loadFromPath(const char* path);
    void close();

    bool isLoaded() const { return mFd >= 0 && !mSamples.empty(); }
    int getFd() const { return mFd; }
    int getActiveSampleCount() const { return static_cast<int>(mSamples.size()); }
    int getNumKeys() const { return mNumKeys; }
    int getLayersPerKey() const { return mLayersPerKey; }

    const InsSampleMeta* getSampleMeta(int recIdx) const {
        if (recIdx < 0 || recIdx >= static_cast<int>(mSamples.size())) return nullptr;
        return &mSamples[recIdx];
    }

    // Pointer to interleaved stereo int16_t preload frames [0 .. preloadFrames-1]
    const int16_t* getPreloadPtr(int recIdx) const {
        if (recIdx < 0 || recIdx >= static_cast<int>(mSamples.size())) return nullptr;
        return mPreloadPcm.data() + static_cast<size_t>(recIdx) * kPreloadFrames * 2;
    }

private:
    int mFd = -1;
    int mNumKeys = 88;
    int mLayersPerKey = 4;
    std::vector<InsSampleMeta> mSamples;
    std::vector<int16_t> mPreloadPcm;
};
