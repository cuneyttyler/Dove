#include "InsLoader.h"
#include <android/log.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>
#include <algorithm>
#include <cstring>

#define LOG_TAG "InsLoader"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
#pragma pack(push, 1)
struct RawInsRecord {
    uint32_t diskOffset;
    uint32_t totalFrames;
    uint32_t sampleRate;
    uint16_t channels;
    int16_t reserved;
};
#pragma pack(pop)

bool preadExact(int fd, void* buf, size_t bytes, off64_t offset) {
    auto* dst = static_cast<uint8_t*>(buf);
    size_t remaining = bytes;
    while (remaining > 0) {
        ssize_t n = pread64(fd, dst, remaining, offset);
        if (n <= 0) return false;
        dst += n;
        offset += n;
        remaining -= static_cast<size_t>(n);
    }
    return true;
}
} // namespace

InsInstrument::~InsInstrument() {
    close();
}

void InsInstrument::close() {
    if (mFd >= 0) {
        ::close(mFd);
        mFd = -1;
    }
    mSamples.clear();
    mPreloadPcm.clear();
}

bool InsInstrument::loadFromPath(const char* path) {
    int fd = ::open(path, O_RDONLY);
    if (fd < 0) {
        LOGE("Failed to open .ins path: %s", path);
        return false;
    }
    struct stat64 st{};
    if (fstat64(fd, &st) != 0) {
        ::close(fd);
        return false;
    }
    bool ok = loadFromFd(fd, st.st_size);
    ::close(fd);
    return ok;
}

bool InsInstrument::loadFromFd(int fd, int64_t fileSize) {
    close();

    if (fd < 0 || fileSize <= 0) return false;

    int dupFd = ::dup(fd);
    if (dupFd < 0) {
        LOGE("dup(fd) failed");
        return false;
    }

    uint8_t hdr[4]{};
    if (!preadExact(dupFd, hdr, 4, 0)) {
        ::close(dupFd);
        return false;
    }

    uint16_t totalRecords = static_cast<uint16_t>(hdr[0]) | (static_cast<uint16_t>(hdr[1]) << 8);
    if (totalRecords == 0 || totalRecords > 4096) {
        LOGE("Invalid .ins record count: %u", totalRecords);
        ::close(dupFd);
        return false;
    }

    std::vector<RawInsRecord> raw(totalRecords);
    if (!preadExact(dupFd, raw.data(), totalRecords * sizeof(RawInsRecord), 4)) {
        LOGE("Failed to read .ins record table");
        ::close(dupFd);
        return false;
    }

    // Determine active playable samples (leading records with real audio)
    int activeCount = 0;
    for (int i = 0; i < totalRecords; ++i) {
        const auto& r = raw[i];
        if (r.totalFrames >= 1024 && r.sampleRate >= 8000 && r.sampleRate <= 192000 &&
            (r.channels == 1 || r.channels == 2) &&
            static_cast<int64_t>(r.diskOffset) <= fileSize) {
            activeCount++;
        } else {
            break;
        }
    }

    if (activeCount <= 0) {
        LOGE("No active samples found in .ins");
        ::close(dupFd);
        return false;
    }

    mNumKeys = 88;
    mLayersPerKey = std::max(1, activeCount / mNumKeys);
    if (activeCount % mNumKeys != 0) {
        // Fallback if non-88-key .ins
        mNumKeys = activeCount;
        mLayersPerKey = 1;
    }

    mSamples.resize(activeCount);
    mPreloadPcm.assign(static_cast<size_t>(activeCount) * kPreloadFrames * 2, 0);

    const off64_t preloadBase = 4 + static_cast<off64_t>(totalRecords) * sizeof(RawInsRecord);
    std::vector<int16_t> tempMono;

    for (int i = 0; i < activeCount; ++i) {
        const auto& r = raw[i];
        InsSampleMeta& meta = mSamples[i];
        meta.diskOffset = r.diskOffset;
        meta.totalFrames = r.totalFrames;
        meta.preloadFrames = std::min(r.totalFrames, kPreloadFrames);
        meta.sampleRate = r.sampleRate;
        meta.channels = r.channels;

        const off64_t slotOff = preloadBase + static_cast<off64_t>(i) * kPreloadSlotBytes;
        int16_t* dst = mPreloadPcm.data() + static_cast<size_t>(i) * kPreloadFrames * 2;

        if (r.channels == 2) {
            size_t bytes = static_cast<size_t>(meta.preloadFrames) * 4;
            if (!preadExact(dupFd, dst, bytes, slotOff)) {
                LOGE("Failed reading preload for sample %d", i);
                ::close(dupFd);
                close();
                return false;
            }
        } else {
            // Mono -> duplicate to stereo
            tempMono.resize(meta.preloadFrames);
            size_t bytes = static_cast<size_t>(meta.preloadFrames) * 2;
            if (!preadExact(dupFd, tempMono.data(), bytes, slotOff)) {
                ::close(dupFd);
                close();
                return false;
            }
            for (uint32_t f = 0; f < meta.preloadFrames; ++f) {
                dst[f * 2] = tempMono[f];
                dst[f * 2 + 1] = tempMono[f];
            }
        }
    }

    mFd = dupFd;
    LOGI("Loaded .ins: totalRecords=%u active=%d keys=%d layers=%d (preload=%.2f MB)",
         totalRecords, activeCount, mNumKeys, mLayersPerKey,
         (mPreloadPcm.size() * sizeof(int16_t)) / (1024.0 * 1024.0));
    return true;
}
