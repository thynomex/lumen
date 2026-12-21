#include "OboeStreamEngine.h"
#include <android/log.h>
#include <chrono>

#define LOG_TAG "LumenOboe"

// Ring buffer capacity: 500ms of audio at maximum resolution (384kHz, 32-bit float/int, stereo)
// 384000 samples/sec * 8 bytes/frame * 0.5s = ~1,536,000 bytes
static constexpr size_t DEFAULT_RING_BUFFER_CAPACITY = 2'097'152;

OboeStreamEngine::OboeStreamEngine()
    : mRingBuffer(std::make_unique<LockFreeRingBuffer>(DEFAULT_RING_BUFFER_CAPACITY)) {}

OboeStreamEngine::~OboeStreamEngine() {
    close();
}

bool OboeStreamEngine::openStream(int32_t deviceId, int32_t sampleRate, int32_t channels, int32_t bitDepth) {
    std::lock_guard<std::mutex> lock(mStreamMutex);
    closeStreamInternal();

    if (deviceId <= 0 || sampleRate <= 0 || channels < 1 || channels > 32) {
        mLastOpenResult = oboe::Result::ErrorIllegalArgument;
        return false;
    }
    mSampleRate = sampleRate;
    mChannelCount = channels;
    mBitDepth = bitDepth;

    oboe::AudioFormat oboeFormat = oboe::AudioFormat::I16;
    size_t bytesPerSample = 2;

    switch (bitDepth) {
        case 24:
            oboeFormat = oboe::AudioFormat::I24;
            bytesPerSample = 3; // 24-bit packed integer (3 bytes)
            break;
        case 32:
            oboeFormat = oboe::AudioFormat::I32;
            bytesPerSample = 4; // 32-bit integer (4 bytes)
            break;
        case -32: // Special token for 32-bit float
            oboeFormat = oboe::AudioFormat::Float;
            bytesPerSample = 4; // 32-bit float (4 bytes)
            break;
        case 16:
            oboeFormat = oboe::AudioFormat::I16;
            bytesPerSample = 2; // 16-bit integer (2 bytes)
            break;
        default:
            mLastOpenResult = oboe::Result::ErrorInvalidFormat;
            return false;
    }

    mBytesPerFrame = mChannelCount * bytesPerSample;

    oboe::AudioStreamBuilder builder;
    builder.setDirection(oboe::Direction::Output);
    builder.setPerformanceMode(oboe::PerformanceMode::LowLatency);
    builder.setSharingMode(oboe::SharingMode::Exclusive); // Prefer AudioFlinger bypass / direct MMAP
    builder.setAudioApi(oboe::AudioApi::AAudio);           // Prefer AAudio MMAP
    builder.setUsage(oboe::Usage::Media);
    builder.setContentType(oboe::ContentType::Music);

    if (deviceId > 0) {
        builder.setDeviceId(deviceId); // Lock to USB DAC hardware endpoint
    }

    builder.setSampleRate(mSampleRate);
    builder.setChannelCount(mChannelCount);
    builder.setFormat(oboeFormat);

    // Strict Audiophile Bit-Perfect Guarantees:
    // Reject any software sample rate conversion or channel/format remapping
    builder.setSampleRateConversionQuality(oboe::SampleRateConversionQuality::None);
    builder.setFormatConversionAllowed(false);
    builder.setChannelConversionAllowed(false);

    builder.setDataCallback(this);
    builder.setErrorCallback(this);

    mLastOpenResult = builder.openStream(mStream);
    if (mLastOpenResult != oboe::Result::OK || !mStream) {
        closeStreamInternal();
        return false;
    }
    if (mStream->getDeviceId() != deviceId ||
        mStream->getSharingMode() != oboe::SharingMode::Exclusive ||
        mStream->getAudioApi() != oboe::AudioApi::AAudio ||
        mStream->getSampleRate() != sampleRate || mStream->getChannelCount() != channels ||
        mStream->getFormat() != oboeFormat) {
        mLastOpenResult = oboe::Result::ErrorInvalidFormat;
        closeStreamInternal();
        return false;
    }
    mActiveStream.store(mStream.get(), std::memory_order_release);
    mActiveBufferSizeInFrames.store(mStream->getBufferSizeInFrames(), std::memory_order_release);
    mRingBuffer->reset();
    mHardwareFrames.store(0, std::memory_order_relaxed);
    mFinalDataFrame.store(0, std::memory_order_relaxed);
    mFinalBufferSizeInFrames.store(0, std::memory_order_relaxed);
    mTotalFramesRendered.store(0, std::memory_order_relaxed);
    mUnderflowCount.store(0, std::memory_order_relaxed);

    __android_log_print(ANDROID_LOG_INFO, LOG_TAG,
                        "Opened Oboe Stream: %d Hz, %d channels, %d-bit, API: %s, Sharing: %s, Burst: %d",
                        mStream->getSampleRate(),
                        mStream->getChannelCount(),
                        mBitDepth,
                        (mStream->getAudioApi() == oboe::AudioApi::AAudio ? "AAudio" : "OpenSLES"),
                        (mStream->getSharingMode() == oboe::SharingMode::Exclusive ? "Exclusive" : "Shared"),
                        mStream->getFramesPerBurst());

    return true;
}

size_t OboeStreamEngine::writePcm(const uint8_t* data, size_t bytes) {
    if (!data || bytes == 0 || !mActiveStream.load(std::memory_order_acquire)) return 0;
    return mRingBuffer->write(data, bytes, mBytesPerFrame);
}

bool OboeStreamEngine::start() {
    std::lock_guard<std::mutex> lock(mStreamMutex);
    if (!mStream) return false;
    oboe::Result result = mStream->requestStart();
    return result == oboe::Result::OK;
}

bool OboeStreamEngine::pause() {
    std::lock_guard<std::mutex> lock(mStreamMutex);
    if (!mStream) return false;
    oboe::Result result = mStream->requestPause();
    return result == oboe::Result::OK;
}

bool OboeStreamEngine::flush() {
    std::lock_guard<std::mutex> lock(mStreamMutex);
    if (!mStream) return false;
    const auto state = mStream->getState();
    const bool resume = state == oboe::StreamState::Started || state == oboe::StreamState::Starting;
    if (state != oboe::StreamState::Stopped && state != oboe::StreamState::Open &&
        state != oboe::StreamState::Flushed && state != oboe::StreamState::Paused) {
        if (mStream->pause() != oboe::Result::OK) return false;
    }
    // The producer is the calling renderer thread; the consumer is now quiescent.
    mRingBuffer->reset();
    mFinalDataFrame.store(0, std::memory_order_relaxed);
    mFinalBufferSizeInFrames.store(0, std::memory_order_relaxed);
    if (mStream->getState() == oboe::StreamState::Paused && mStream->flush() != oboe::Result::OK) return false;
    return !resume || mStream->requestStart() == oboe::Result::OK;
}

bool OboeStreamEngine::stop() {
    std::lock_guard<std::mutex> lock(mStreamMutex);
    if (!mStream) return false;
    oboe::Result result = mStream->requestStop();
    return result == oboe::Result::OK;
}

void OboeStreamEngine::close() {
    std::lock_guard<std::mutex> lock(mStreamMutex);
    closeStreamInternal();
}

void OboeStreamEngine::closeStreamInternal() {
    mActiveStream.store(nullptr, std::memory_order_release);
    mActiveBufferSizeInFrames.store(0, std::memory_order_release);
    if (mStream) {
        mStream->stop();
        mStream->close();
        mStream.reset();
    }
    if (mRingBuffer) {
        mRingBuffer->reset();
    }
}

bool OboeStreamEngine::hasDrained() const noexcept {
    if (mRingBuffer->getAvailableRead() != 0) return false;
    if (mActiveStream.load(std::memory_order_acquire) == nullptr) return true;
    const auto finalFrame = mFinalDataFrame.load(std::memory_order_acquire);
    if (finalFrame == 0) return true;
    // Keep this renderer poll lock free. The callback's frame counter is monotonic
    // and already includes the hardware callback cadence.
    return mHardwareFrames.load(std::memory_order_acquire) >=
        finalFrame + mFinalBufferSizeInFrames.load(std::memory_order_relaxed);
}

int64_t OboeStreamEngine::getHardwareTimestampUs() {
    std::lock_guard<std::mutex> lock(mStreamMutex);
    if (!mStream || mSampleRate <= 0) return 0;

    int64_t framePosition = 0;
    int64_t timeNanoseconds = 0;

    // Interrogate hardware clock directly via AAudio timestamp
    oboe::Result result = mStream->getTimestamp(CLOCK_MONOTONIC, &framePosition, &timeNanoseconds);
    if (result == oboe::Result::OK && framePosition >= 0) {
        return (framePosition * 1000000LL) / mSampleRate;
    }

    // Fallback: estimate from total rendered frames
    int64_t rendered = mTotalFramesRendered.load(std::memory_order_relaxed);
    return (rendered * 1000000LL) / mSampleRate;
}

oboe::DataCallbackResult OboeStreamEngine::onAudioReady(
    oboe::AudioStream * /* audioStream */,
    void *audioData,
    int32_t numFrames
) {
    if (__builtin_expect(!audioData || numFrames <= 0, 0)) {
        return oboe::DataCallbackResult::Continue;
    }

    const size_t requestedBytes = static_cast<size_t>(numFrames) * mBytesPerFrame;
    uint8_t* out = static_cast<uint8_t*>(audioData);

    const size_t bytesRead = mRingBuffer->read(out, requestedBytes, mBytesPerFrame);

    if (__builtin_expect(bytesRead < requestedBytes, 0)) {
        // Underflow: zero-pad remainder to prevent loud clicks or audio bursts
        std::memset(out + bytesRead, 0, requestedBytes - bytesRead);
        mUnderflowCount.fetch_add(1, std::memory_order_relaxed);
    }

    const auto dataFrames = static_cast<int64_t>(bytesRead / mBytesPerFrame);
    const auto start = mHardwareFrames.fetch_add(numFrames, std::memory_order_acq_rel);
    if (dataFrames > 0) {
        mTotalFramesRendered.fetch_add(dataFrames, std::memory_order_relaxed);
        const auto bufferFrames = mActiveBufferSizeInFrames.load(std::memory_order_relaxed);
        if (bufferFrames > 0) mFinalBufferSizeInFrames.store(bufferFrames, std::memory_order_relaxed);
        mFinalDataFrame.store(start + dataFrames, std::memory_order_release);
    }
    return oboe::DataCallbackResult::Continue;
}

void OboeStreamEngine::onErrorAfterClose(
    oboe::AudioStream *audioStream,
    oboe::Result error
) {
    __android_log_print(ANDROID_LOG_WARN, LOG_TAG,
                        "Oboe stream closed due to error/disconnect: %s",
                        oboe::convertToText(error));

    if (mActiveStream.compare_exchange_strong(audioStream, nullptr) && mDisconnectCallback) {
        mDisconnectCallback(static_cast<int32_t>(error));
    }
}

const char* OboeStreamEngine::getLastOpenResultText() const noexcept {
    std::lock_guard<std::mutex> lock(mStreamMutex);
    return oboe::convertToText(mLastOpenResult);
}
