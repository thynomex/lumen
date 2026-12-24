#pragma once

#include <cstdint>
#include <cstddef>
#include <vector>

namespace lumen::dsp {

constexpr int kBandCount = 10;
constexpr int kCoeffsPerBand = 5;
constexpr int kFilterStride = 9; // b0, b1, b2, a1, a2, z1L, z2L, z1R, z2R

class FloatDspNativeEngine {
public:
    explicit FloatDspNativeEngine(int sampleRate);

    void configure(int sampleRate);
    void reset();

    void update(
        const float* eqCoeffs,
        int eqActiveMask,
        float eqPreamp,
        bool binauralEnabled,
        float binauralStrength,
        float binauralRoomSize,
        bool binauralCrossfeed,
        bool orbitEnabled,
        float orbitDepth,
        float orbitReverbWet,
        double orbitStepSine,
        double orbitStepCosine,
        bool reverbEnabled,
        float reverbWet,
        float reverbRoomSize,
        float reverbDamping,
        float reverbWidth,
        float reverbDecay,
        bool processingRequested
    );

    void processPcmFloat(const float* __restrict input, float* __restrict output, int frameCount);
    void processPcm16(const int16_t* __restrict input, int16_t* __restrict output, int frameCount);

    int sampleRate() const noexcept { return mSampleRate; }
    bool isIdleBypass() const noexcept { return !mProcessingRequested && mWetMix == 0.0f; }

private:
    void processCore(const float* __restrict inL, const float* __restrict inR,
                     float* __restrict outL, float* __restrict outR, int frames);
    void processEqBlock(float* __restrict bufL, float* __restrict bufR, int frames);
    void processBinauralBlock(float* __restrict bufL, float* __restrict bufR, int frames);
    void processOrbitBlock(float* __restrict bufL, float* __restrict bufR, int frames);
    void processReverbBlock(float* __restrict bufL, float* __restrict bufR, int frames);

    int mSampleRate = 48000;
    bool mProcessingRequested = false;
    float mWetMix = 0.0f;
    float mMixStep = 1.0f / 240.0f;

    // Parametric EQ state
    alignas(16) float mEqFilters[kBandCount * kFilterStride]{};
    float mEqTargets[kBandCount * kCoeffsPerBand]{};
    float mEqIncrements[kBandCount * kCoeffsPerBand]{};
    int mEqActiveMask = 0;
    int mEqTargetMask = 0;
    int mEqRampRemaining = 0;
    int mEqRampFrames = 240;
    float mEqPreamp = 1.0f;
    float mEqTargetPreamp = 1.0f;
    float mEqPreampIncrement = 0.0f;

    // Binaural spatializer state
    std::vector<float> mBinDelayL;
    std::vector<float> mBinDelayR;
    int mBinMask = 0;
    int mBinCursor = 0;
    float mBinSmoothing = 0.0f;
    float mBinShadowCoeff = 0.0f;
    float mBinShadowL = 0.0f;
    float mBinShadowR = 0.0f;
    float mBinMix = 0.0f;
    float mBinTargetMix = 0.0f;
    float mBinStrength = 0.0f;
    float mBinTargetStrength = 0.0f;
    float mBinRoom = 0.0f;
    float mBinTargetRoom = 0.0f;
    float mBinCrossfeed = 0.0f;
    float mBinTargetCrossfeed = 0.0f;

    // Realtime 8D orbit state
    std::vector<float> mOrbitEarL;
    std::vector<float> mOrbitEarR;
    std::vector<float> mOrbitAmbL;
    std::vector<float> mOrbitAmbR;
    int mOrbitEarMask = 0;
    int mOrbitAmbMask = 0;
    int mOrbitCursor = 0;
    int mOrbitFirstTap = 0;
    int mOrbitSecondTap = 0;
    float mOrbitMaxDelay = 0.0f;
    float mOrbitSmoothing = 0.0f;
    float mOrbitShadowCoeff = 0.0f;
    float mOrbitShadowL = 0.0f;
    float mOrbitShadowR = 0.0f;
    double mOrbitSine = 0.0;
    double mOrbitCosine = 1.0;
    double mOrbitStepSine = 0.0;
    double mOrbitStepCosine = 1.0;
    double mOrbitTargetStepSine = 0.0;
    double mOrbitTargetStepCosine = 1.0;
    float mOrbitMix = 0.0f;
    float mOrbitTargetMix = 0.0f;
    float mOrbitDepth = 0.0f;
    float mOrbitTargetDepth = 0.0f;
    float mOrbitWet = 0.0f;
    float mOrbitTargetWet = 0.0f;
    float mOrbitGainL = 1.0f;
    float mOrbitGainR = 1.0f;
    float mOrbitGainLStep = 0.0f;
    float mOrbitGainRStep = 0.0f;

    // Multi-space Schroeder reverb state
    std::vector<float> mReverbCombs[8];
    std::vector<float> mReverbAllpasses[4];
    int mReverbCombIdx[8]{};
    int mReverbAllpassIdx[4]{};
    float mReverbDampingState[8]{};
    bool mReverbEnabled = false;
    float mReverbWet = 0.0f;
    float mReverbFeedback = 0.0f;
    float mReverbDamping = 0.0f;
    float mReverbFeedbackInput = 0.18f;
    float mReverbDampingInput = 1.0f;
    float mReverbDryMix = 1.0f;
    float mReverbWetSame = 0.0f;
    float mReverbWetCross = 0.0f;

    // Fixed scratch buffers (stack/member, never allocated during audio processing)
    static constexpr int kBlockFrames = 256;
    alignas(16) float mDryL[kBlockFrames]{};
    alignas(16) float mDryR[kBlockFrames]{};
    alignas(16) float mWorkL[kBlockFrames]{};
    alignas(16) float mWorkR[kBlockFrames]{};
};

} // namespace lumen::dsp
