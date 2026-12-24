#include "FloatDspNative.h"

#include <jni.h>
#include <algorithm>
#include <cmath>
#include <cstring>

#if defined(__ARM_NEON) || defined(__aarch64__)
#include <arm_neon.h>
#elif defined(__SSE__)
#include <xmmintrin.h>
#endif

namespace lumen::dsp {

namespace {

constexpr double kPi = 3.14159265358979323846;
constexpr float kInvGainBlock = 1.0f / 32.0f;
constexpr float kInvShortScale = 1.0f / 32768.0f;

/**
 * Enables hardware flush-to-zero (FTZ) on the current audio thread for the duration
 * of a DSP block, avoiding denormal stalls without per-sample scalar branches.
 */
struct ScopedHardwareFtz {
#if defined(__aarch64__)
    uint64_t savedFpcr = 0;
    ScopedHardwareFtz() noexcept {
        uint64_t val = 0;
        asm volatile("mrs %0, fpcr" : "=r"(val));
        savedFpcr = val;
        // Bit 24: FZ (flush-to-zero), Bit 25: DN (default NaN)
        const uint64_t desired = val | (1ULL << 24) | (1ULL << 25);
        if (desired != val) {
            asm volatile("msr fpcr, %0" : : "r"(desired));
        }
    }
    ~ScopedHardwareFtz() noexcept {
        asm volatile("msr fpcr, %0" : : "r"(savedFpcr));
    }
#elif defined(__arm__) && defined(__ARM_NEON)
    uint32_t savedFpscr = 0;
    ScopedHardwareFtz() noexcept {
        uint32_t val = 0;
        asm volatile("vmrs %0, fpscr" : "=r"(val));
        savedFpscr = val;
        const uint32_t desired = val | (1U << 24) | (1U << 25);
        if (desired != val) {
            asm volatile("vmsr fpscr, %0" : : "r"(desired));
        }
    }
    ~ScopedHardwareFtz() noexcept {
        asm volatile("vmsr fpscr, %0" : : "r"(savedFpscr));
    }
#elif defined(__SSE__)
    unsigned int savedMxcsr = 0;
    ScopedHardwareFtz() noexcept {
        savedMxcsr = _mm_getcsr();
        const unsigned int desired = savedMxcsr | 0x8040U; // FTZ | DAZ
        if (desired != savedMxcsr) {
            _mm_setcsr(desired);
        }
    }
    ~ScopedHardwareFtz() noexcept {
        _mm_setcsr(savedMxcsr);
    }
#else
    ScopedHardwareFtz() noexcept = default;
    ~ScopedHardwareFtz() noexcept = default;
#endif
};

inline float sanitizeInput(float value) noexcept {
    if (!std::isfinite(value)) return 0.0f;
    if (value > 16.0f) return 16.0f;
    if (value < -16.0f) return -16.0f;
    return value;
}

inline float cleanState(float value) noexcept {
    return std::isfinite(value) ? value : 0.0f;
}

inline float softClip(float value) noexcept {
    if (!std::isfinite(value)) {
        if (std::isnan(value)) return 0.0f;
        return value > 0.0f ? 1.0f : -1.0f;
    }
    const float bounded = std::clamp(value, -3.0f, 3.0f);
    const float sq = bounded * bounded;
    const float clipped = bounded * (27.0f + sq) / (27.0f + 9.0f * sq);
    return std::clamp(clipped, -1.0f, 1.0f);
}

inline int16_t floatToPcm16(float value) noexcept {
    const int rounded = static_cast<int>(std::lrintf(value * 32768.0f));
    return static_cast<int16_t>(std::clamp(rounded, -32768, 32767));
}

} // namespace

FloatDspNativeEngine::FloatDspNativeEngine(int sampleRate) {
    configure(sampleRate);
}

void FloatDspNativeEngine::configure(int sampleRate) {
    const int rate = std::clamp(sampleRate, 8000, 192000);
    mSampleRate = rate;
    mMixStep = 1.0f / static_cast<float>(std::max(1, rate / 200));

    // Parametric EQ
    mEqRampFrames = std::max(1, rate / 200);

    // Binaural delay line
    int binCap = 2;
    while (binCap < static_cast<int>(rate * 0.00065 + 2.0)) binCap <<= 1;
    mBinDelayL.assign(static_cast<size_t>(binCap), 0.0f);
    mBinDelayR.assign(static_cast<size_t>(binCap), 0.0f);
    mBinMask = binCap - 1;
    mBinSmoothing = static_cast<float>(1.0 - std::exp(-1.0 / (rate * 0.005)));
    mBinShadowCoeff = static_cast<float>(1.0 - std::exp(-2.0 * kPi * 1200.0 / rate));

    // Realtime 8D delay lines
    int earCap = 2;
    while (earCap < static_cast<int>(rate * 0.00065 + 2.0)) earCap <<= 1;
    int ambCap = 2;
    while (ambCap < static_cast<int>(rate * 0.061 + 2.0)) ambCap <<= 1;
    mOrbitEarL.assign(static_cast<size_t>(earCap), 0.0f);
    mOrbitEarR.assign(static_cast<size_t>(earCap), 0.0f);
    mOrbitAmbL.assign(static_cast<size_t>(ambCap), 0.0f);
    mOrbitAmbR.assign(static_cast<size_t>(ambCap), 0.0f);
    mOrbitEarMask = earCap - 1;
    mOrbitAmbMask = ambCap - 1;
    mOrbitFirstTap = static_cast<int>(rate * 0.037f);
    mOrbitSecondTap = static_cast<int>(rate * 0.061f);
    mOrbitMaxDelay = rate * 0.00065f;
    mOrbitSmoothing = static_cast<float>(1.0 - std::exp(-1.0 / (rate * 0.005)));
    mOrbitShadowCoeff = static_cast<float>(1.0 - std::exp(-2.0 * kPi * 1800.0 / rate));

    // Multi-space reverb delay lines
    constexpr int combLengths[4] = {1116, 1188, 1277, 1356};
    constexpr int passLengths[2] = {556, 441};
    for (int i = 0; i < 8; ++i) {
        const int len = std::max(1, static_cast<int>(std::lrintf((combLengths[i / 2] + (i % 2) * 23) * rate / 44100.0f)));
        mReverbCombs[i].assign(static_cast<size_t>(len), 0.0f);
    }
    for (int i = 0; i < 4; ++i) {
        const int len = std::max(1, static_cast<int>(std::lrintf((passLengths[i / 2] + (i % 2) * 23) * rate / 44100.0f)));
        mReverbAllpasses[i].assign(static_cast<size_t>(len), 0.0f);
    }

    reset();
}

void FloatDspNativeEngine::reset() {
    mWetMix = 0.0f;

    std::memset(mEqFilters, 0, sizeof(mEqFilters));
    std::memset(mEqTargets, 0, sizeof(mEqTargets));
    std::memset(mEqIncrements, 0, sizeof(mEqIncrements));
    for (int band = 0; band < kBandCount; ++band) {
        mEqFilters[band * kFilterStride] = 1.0f;
    }
    mEqActiveMask = 0;
    mEqTargetMask = 0;
    mEqRampRemaining = 0;
    mEqPreamp = 1.0f;
    mEqTargetPreamp = 1.0f;
    mEqPreampIncrement = 0.0f;

    std::fill(mBinDelayL.begin(), mBinDelayL.end(), 0.0f);
    std::fill(mBinDelayR.begin(), mBinDelayR.end(), 0.0f);
    mBinCursor = 0;
    mBinMix = 0.0f;
    mBinStrength = 0.0f;
    mBinRoom = 0.0f;
    mBinCrossfeed = 0.0f;
    mBinShadowL = 0.0f;
    mBinShadowR = 0.0f;

    std::fill(mOrbitEarL.begin(), mOrbitEarL.end(), 0.0f);
    std::fill(mOrbitEarR.begin(), mOrbitEarR.end(), 0.0f);
    std::fill(mOrbitAmbL.begin(), mOrbitAmbL.end(), 0.0f);
    std::fill(mOrbitAmbR.begin(), mOrbitAmbR.end(), 0.0f);
    mOrbitCursor = 0;
    mOrbitSine = 0.0;
    mOrbitCosine = 1.0;
    mOrbitStepSine = 0.0;
    mOrbitStepCosine = 1.0;
    mOrbitMix = 0.0f;
    mOrbitDepth = 0.0f;
    mOrbitWet = 0.0f;
    mOrbitShadowL = 0.0f;
    mOrbitShadowR = 0.0f;
    mOrbitGainL = 1.0f;
    mOrbitGainR = 1.0f;
    mOrbitGainLStep = 0.0f;
    mOrbitGainRStep = 0.0f;

    for (auto& line : mReverbCombs) std::fill(line.begin(), line.end(), 0.0f);
    for (auto& line : mReverbAllpasses) std::fill(line.begin(), line.end(), 0.0f);
    std::memset(mReverbCombIdx, 0, sizeof(mReverbCombIdx));
    std::memset(mReverbAllpassIdx, 0, sizeof(mReverbAllpassIdx));
    std::memset(mReverbDampingState, 0, sizeof(mReverbDampingState));
}

void FloatDspNativeEngine::update(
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
) {
    mProcessingRequested = processingRequested;

    // EQ ramp setup
    mEqTargetMask = eqActiveMask;
    mEqActiveMask |= eqActiveMask;
    mEqTargetPreamp = eqPreamp;
    const float invRamp = 1.0f / static_cast<float>(mEqRampFrames);
    mEqPreampIncrement = (eqPreamp - mEqPreamp) * invRamp;
    if (eqCoeffs != nullptr) {
        for (int band = 0; band < kBandCount; ++band) {
            const int src = band * kCoeffsPerBand;
            const int dst = band * kFilterStride;
            for (int c = 0; c < kCoeffsPerBand; ++c) {
                const float target = eqCoeffs[src + c];
                mEqTargets[src + c] = target;
                mEqIncrements[src + c] = (target - mEqFilters[dst + c]) * invRamp;
            }
        }
    }
    mEqRampRemaining = mEqRampFrames;

    // Binaural targets
    mBinTargetMix = binauralEnabled ? 1.0f : 0.0f;
    mBinTargetStrength = binauralStrength;
    mBinTargetRoom = binauralRoomSize;
    mBinTargetCrossfeed = binauralCrossfeed ? 1.0f : 0.0f;

    // Orbit targets
    mOrbitTargetMix = orbitEnabled ? 1.0f : 0.0f;
    mOrbitTargetDepth = orbitDepth;
    mOrbitTargetWet = orbitReverbWet;
    mOrbitTargetStepSine = orbitStepSine;
    mOrbitTargetStepCosine = orbitStepCosine;

    // Reverb parameters
    mReverbEnabled = reverbEnabled;
    mReverbWet = reverbWet;
    mReverbFeedback = std::clamp(reverbRoomSize + (reverbDecay - 0.5f) * 0.16f, 0.0f, 0.96f);
    mReverbDamping = reverbDamping;
    mReverbFeedbackInput = 0.18f;
    mReverbDampingInput = 1.0f - reverbDamping;
    mReverbDryMix = 1.0f - reverbWet;
    mReverbWetSame = reverbWet * (1.0f + reverbWidth) * 0.5f;
    mReverbWetCross = reverbWet * (1.0f - reverbWidth) * 0.5f;
}

void FloatDspNativeEngine::processEqBlock(float* __restrict bufL, float* __restrict bufR, int frames) {
    int offset = 0;

    // 1. Parameter-ramp prefix (typically <= 240 frames on slider/preset change)
    if (mEqRampRemaining > 0) {
        const int rampCount = std::min(frames, mEqRampRemaining);
        for (int n = 0; n < rampCount; ++n) {
            mEqPreamp += mEqPreampIncrement;
            int updateMask = mEqActiveMask;
            while (updateMask != 0) {
                const int band = __builtin_ctz(static_cast<unsigned int>(updateMask));
                const int dst = band * kFilterStride;
                const int src = band * kCoeffsPerBand;
                mEqFilters[dst + 0] += mEqIncrements[src + 0];
                mEqFilters[dst + 1] += mEqIncrements[src + 1];
                mEqFilters[dst + 2] += mEqIncrements[src + 2];
                mEqFilters[dst + 3] += mEqIncrements[src + 3];
                mEqFilters[dst + 4] += mEqIncrements[src + 4];
                updateMask &= (updateMask - 1);
            }
            if (--mEqRampRemaining == 0) {
                mEqPreamp = mEqTargetPreamp;
                mEqActiveMask = mEqTargetMask;
                for (int band = 0; band < kBandCount; ++band) {
                    const int dst = band * kFilterStride;
                    const int src = band * kCoeffsPerBand;
                    for (int c = 0; c < kCoeffsPerBand; ++c) {
                        mEqFilters[dst + c] = mEqTargets[src + c];
                    }
                    if ((mEqActiveMask & (1 << band)) == 0) {
                        mEqFilters[dst + 5] = 0.0f;
                        mEqFilters[dst + 6] = 0.0f;
                        mEqFilters[dst + 7] = 0.0f;
                        mEqFilters[dst + 8] = 0.0f;
                    }
                }
            }

            float sL = bufL[n] * mEqPreamp;
            float sR = bufR[n] * mEqPreamp;
            int mask = mEqActiveMask;
            while (mask != 0) {
                const int band = __builtin_ctz(static_cast<unsigned int>(mask));
                float* f = &mEqFilters[band * kFilterStride];
                const float yL = f[0] * sL + f[5];
                const float yR = f[0] * sR + f[7];
                f[5] = cleanState(f[1] * sL - f[3] * yL + f[6]);
                f[6] = cleanState(f[2] * sL - f[4] * yL);
                f[7] = cleanState(f[1] * sR - f[3] * yR + f[8]);
                f[8] = cleanState(f[2] * sR - f[4] * yR);
                sL = cleanState(yL);
                sR = cleanState(yR);
                mask &= (mask - 1);
            }
            bufL[n] = sL;
            bufR[n] = sR;
        }
        offset = rampCount;
        if (offset >= frames) return;
    }

    // 2. Steady-state fast path: apply preamp, then band-outer stereo biquad loop (keeps biquad coeffs & states in registers)
    const int rem = frames - offset;
    float* __restrict pL = bufL + offset;
    float* __restrict pR = bufR + offset;

    if (mEqPreamp != 1.0f) {
        const float g = mEqPreamp;
        for (int n = 0; n < rem; ++n) {
            pL[n] *= g;
            pR[n] *= g;
        }
    }

    int mask = mEqActiveMask;
    while (mask != 0) {
        const int band = __builtin_ctz(static_cast<unsigned int>(mask));
        float* f = &mEqFilters[band * kFilterStride];
        const float b0 = f[0];
        const float b1 = f[1];
        const float b2 = f[2];
        const float a1 = f[3];
        const float a2 = f[4];

#if defined(__ARM_NEON) || defined(__aarch64__)
        const float32x2_t vb0 = vdup_n_f32(b0);
        const float32x2_t vb1 = vdup_n_f32(b1);
        const float32x2_t vb2 = vdup_n_f32(b2);
        const float32x2_t va1 = vdup_n_f32(-a1);
        const float32x2_t va2 = vdup_n_f32(-a2);
        float32x2_t vz1 = {f[5], f[7]};
        float32x2_t vz2 = {f[6], f[8]};

        for (int n = 0; n < rem; ++n) {
            const float32x2_t x = {pL[n], pR[n]};
            const float32x2_t y = vmla_f32(vz1, vb0, x);
            vz1 = vmla_f32(vmla_f32(vz2, vb1, x), va1, y);
            vz2 = vmla_f32(vmul_f32(vb2, x), va2, y);
            pL[n] = vget_lane_f32(y, 0);
            pR[n] = vget_lane_f32(y, 1);
        }
        f[5] = cleanState(vget_lane_f32(vz1, 0));
        f[7] = cleanState(vget_lane_f32(vz1, 1));
        f[6] = cleanState(vget_lane_f32(vz2, 0));
        f[8] = cleanState(vget_lane_f32(vz2, 1));
#else
        float z1L = f[5];
        float z2L = f[6];
        float z1R = f[7];
        float z2R = f[8];

        for (int n = 0; n < rem; ++n) {
            const float xL = pL[n];
            const float xR = pR[n];
            const float yL = b0 * xL + z1L;
            const float yR = b0 * xR + z1R;
            z1L = b1 * xL - a1 * yL + z2L;
            z2L = b2 * xL - a2 * yL;
            z1R = b1 * xR - a1 * yR + z2R;
            z2R = b2 * xR - a2 * yR;
            pL[n] = yL;
            pR[n] = yR;
        }
        f[5] = cleanState(z1L);
        f[6] = cleanState(z2L);
        f[7] = cleanState(z1R);
        f[8] = cleanState(z2R);
#endif
        mask &= (mask - 1);
    }
}

void FloatDspNativeEngine::processBinauralBlock(float* __restrict bufL, float* __restrict bufR, int frames) {
    if (mBinTargetMix == 0.0f && mBinMix < 1e-5f) {
        mBinMix = 0.0f;
        return;
    }

    float* __restrict dL = mBinDelayL.data();
    float* __restrict dR = mBinDelayR.data();
    const int mask = mBinMask;
    int cursor = mBinCursor;
    const float smooth = mBinSmoothing;
    const float shadowCoeff = mBinShadowCoeff;
    float shadowL = mBinShadowL;
    float shadowR = mBinShadowR;
    float mix = mBinMix;
    float strength = mBinStrength;
    float room = mBinRoom;
    float crossfeed = mBinCrossfeed;
    const float targetMix = mBinTargetMix;
    const float targetStrength = mBinTargetStrength;
    const float targetRoom = mBinTargetRoom;
    const float targetCrossfeed = mBinTargetCrossfeed;
    const float sr = static_cast<float>(mSampleRate);

    for (int n = 0; n < frames; ++n) {
        const float inL = bufL[n];
        const float inR = bufR[n];
        mix += (targetMix - mix) * smooth;
        strength += (targetStrength - strength) * smooth;
        room += (targetRoom - room) * smooth;
        crossfeed += (targetCrossfeed - crossfeed) * smooth;
        dL[cursor] = inL;
        dR[cursor] = inR;
        const float delay = sr * (0.0003f + room * 0.00035f);
        const int integral = static_cast<int>(delay);
        const float frac = delay - static_cast<float>(integral);
        const int nearIdx = (cursor - integral) & mask;
        const int farIdx = (nearIdx - 1) & mask;
        const float delayedL = dL[nearIdx] + (dL[farIdx] - dL[nearIdx]) * frac;
        const float delayedR = dR[nearIdx] + (dR[farIdx] - dR[nearIdx]) * frac;
        shadowL += shadowCoeff * (delayedL - shadowL);
        shadowR += shadowCoeff * (delayedR - shadowR);
        const float amount = mix * strength;
        const float side = (inL - inR) * 0.5f * amount * (0.12f + room * 0.18f);
        const float feed = amount * crossfeed * 0.25f;
        const float invFeed = 1.0f / (1.0f + feed);
        bufL[n] = (inL + side + shadowR * feed) * invFeed;
        bufR[n] = (inR - side + shadowL * feed) * invFeed;
        cursor = (cursor + 1) & mask;
    }

    mBinCursor = cursor;
    mBinShadowL = cleanState(shadowL);
    mBinShadowR = cleanState(shadowR);
    mBinMix = mix;
    mBinStrength = strength;
    mBinRoom = room;
    mBinCrossfeed = crossfeed;
}

void FloatDspNativeEngine::processOrbitBlock(float* __restrict bufL, float* __restrict bufR, int frames) {
    if (mOrbitTargetMix == 0.0f && mOrbitMix < 1e-5f) {
        mOrbitMix = 0.0f;
        return;
    }

    float* __restrict earL = mOrbitEarL.data();
    float* __restrict earR = mOrbitEarR.data();
    float* __restrict ambL = mOrbitAmbL.data();
    float* __restrict ambR = mOrbitAmbR.data();
    const int earMask = mOrbitEarMask;
    const int ambMask = mOrbitAmbMask;
    const int firstTap = mOrbitFirstTap;
    const int secondTap = mOrbitSecondTap;
    const float maxDelay = mOrbitMaxDelay;
    const float smooth = mOrbitSmoothing;
    const float shadowCoeff = mOrbitShadowCoeff;

    int cursor = mOrbitCursor;
    float shadowL = mOrbitShadowL;
    float shadowR = mOrbitShadowR;
    double sine = mOrbitSine;
    double cosine = mOrbitCosine;
    double stepSine = mOrbitStepSine;
    double stepCosine = mOrbitStepCosine;
    const double targetStepSine = mOrbitTargetStepSine;
    const double targetStepCosine = mOrbitTargetStepCosine;
    float mix = mOrbitMix;
    float depth = mOrbitDepth;
    float wet = mOrbitWet;
    const float targetMix = mOrbitTargetMix;
    const float targetDepth = mOrbitTargetDepth;
    const float targetWet = mOrbitTargetWet;
    float gainL = mOrbitGainL;
    float gainR = mOrbitGainR;
    float gainLStep = mOrbitGainLStep;
    float gainRStep = mOrbitGainRStep;

    for (int n = 0; n < frames; ++n) {
        const float inL = bufL[n];
        const float inR = bufR[n];
        mix += (targetMix - mix) * smooth;
        depth += (targetDepth - depth) * smooth;
        wet += (targetWet - wet) * smooth;
        stepSine += (targetStepSine - stepSine) * smooth;
        stepCosine += (targetStepCosine - stepCosine) * smooth;

        const double prevSine = sine;
        sine = sine * stepCosine + cosine * stepSine;
        cosine = cosine * stepCosine - prevSine * stepSine;
        if ((cursor & 1023) == 0) {
            const double invLen = 1.0 / std::sqrt(sine * sine + cosine * cosine);
            sine *= invLen;
            cosine *= invLen;
        }

        const float pan = std::clamp(static_cast<float>(sine) * depth, -1.0f, 1.0f);
        if ((cursor & 31) == 0) {
            const float targetGainL = std::sqrt(1.0f - pan);
            const float targetGainR = std::sqrt(1.0f + pan);
            gainLStep = (targetGainL - gainL) * kInvGainBlock;
            gainRStep = (targetGainR - gainR) * kInvGainBlock;
        }
        gainL += gainLStep;
        gainR += gainRStep;

        const int pos = cursor & earMask;
        earL[pos] = inL;
        earR[pos] = inR;
        const float delay = std::fabs(pan) * maxDelay;
        const int integral = static_cast<int>(delay);
        const float frac = delay - static_cast<float>(integral);
        const int nearIdx = (cursor - integral) & earMask;
        const int farIdx = (nearIdx - 1) & earMask;
        const float delayedL = (pan > 0.0f) ? (earL[nearIdx] + (earL[farIdx] - earL[nearIdx]) * frac) : inL;
        const float delayedR = (pan < 0.0f) ? (earR[nearIdx] + (earR[farIdx] - earR[nearIdx]) * frac) : inR;

        shadowL += shadowCoeff * (delayedL - shadowL);
        shadowR += shadowCoeff * (delayedR - shadowR);
        const float filteredL = delayedL + (shadowL - delayedL) * std::max(pan, 0.0f) * 0.45f;
        const float filteredR = delayedR + (shadowR - delayedR) * std::max(-pan, 0.0f) * 0.45f;
        const float pannedL = filteredL * gainL;
        const float pannedR = filteredR * gainR;

        const float tailL = ambL[(cursor - firstTap) & ambMask] * 0.65f + ambR[(cursor - secondTap) & ambMask] * 0.35f;
        const float tailR = ambR[(cursor - firstTap) & ambMask] * 0.65f + ambL[(cursor - secondTap) & ambMask] * 0.35f;
        ambL[cursor & ambMask] = std::clamp(pannedL * 0.3f + tailR * 0.42f, -4.0f, 4.0f);
        ambR[cursor & ambMask] = std::clamp(pannedR * 0.3f + tailL * 0.42f, -4.0f, 4.0f);

        bufL[n] = inL + mix * (pannedL + wet * tailL - inL);
        bufR[n] = inR + mix * (pannedR + wet * tailR - inR);
        ++cursor;
    }

    mOrbitCursor = cursor;
    mOrbitShadowL = cleanState(shadowL);
    mOrbitShadowR = cleanState(shadowR);
    mOrbitSine = sine;
    mOrbitCosine = cosine;
    mOrbitStepSine = stepSine;
    mOrbitStepCosine = stepCosine;
    mOrbitMix = mix;
    mOrbitDepth = depth;
    mOrbitWet = wet;
    mOrbitGainL = gainL;
    mOrbitGainR = gainR;
    mOrbitGainLStep = gainLStep;
    mOrbitGainRStep = gainRStep;
}

void FloatDspNativeEngine::processReverbBlock(float* __restrict bufL, float* __restrict bufR, int frames) {
    if (!mReverbEnabled || mReverbCombs[0].empty()) return;

    const float feedback = mReverbFeedback;
    const float damping = mReverbDamping;
    const float feedbackIn = mReverbFeedbackInput;
    const float dampingIn = mReverbDampingInput;
    const float dryMix = mReverbDryMix;
    const float wetSame = mReverbWetSame;
    const float wetCross = mReverbWetCross;

    float* combData[8];
    int combLen[8];
    int combIdx[8];
    float damp[8];
    for (int i = 0; i < 8; ++i) {
        combData[i] = mReverbCombs[i].data();
        combLen[i] = static_cast<int>(mReverbCombs[i].size());
        combIdx[i] = mReverbCombIdx[i];
        damp[i] = mReverbDampingState[i];
    }

    float* apData[4];
    int apLen[4];
    int apIdx[4];
    for (int i = 0; i < 4; ++i) {
        apData[i] = mReverbAllpasses[i].data();
        apLen[i] = static_cast<int>(mReverbAllpasses[i].size());
        apIdx[i] = mReverbAllpassIdx[i];
    }

    for (int n = 0; n < frames; ++n) {
        const float inL = bufL[n];
        const float inR = bufR[n];
        const float scaledInL = inL * feedbackIn;
        const float scaledInR = inR * feedbackIn;
        float sumL = 0.0f;
        float sumR = 0.0f;

        for (int i = 0; i < 8; i += 2) {
            // Left comb
            {
                const int idx = combIdx[i];
                const float delayed = combData[i][idx];
                const float filtered = delayed * dampingIn + damp[i] * damping;
                damp[i] = filtered;
                combData[i][idx] = scaledInL + filtered * feedback;
                combIdx[i] = (idx + 1 == combLen[i]) ? 0 : (idx + 1);
                sumL += delayed;
            }
            // Right comb
            {
                const int j = i + 1;
                const int idx = combIdx[j];
                const float delayed = combData[j][idx];
                const float filtered = delayed * dampingIn + damp[j] * damping;
                damp[j] = filtered;
                combData[j][idx] = scaledInR + filtered * feedback;
                combIdx[j] = (idx + 1 == combLen[j]) ? 0 : (idx + 1);
                sumR += delayed;
            }
        }

        for (int i = 0; i < 4; i += 2) {
            // Left allpass
            {
                const int idx = apIdx[i];
                const float delayed = apData[i][idx];
                apData[i][idx] = sumL + delayed * 0.5f;
                sumL = delayed - sumL;
                apIdx[i] = (idx + 1 == apLen[i]) ? 0 : (idx + 1);
            }
            // Right allpass
            {
                const int j = i + 1;
                const int idx = apIdx[j];
                const float delayed = apData[j][idx];
                apData[j][idx] = sumR + delayed * 0.5f;
                sumR = delayed - sumR;
                apIdx[j] = (idx + 1 == apLen[j]) ? 0 : (idx + 1);
            }
        }

        bufL[n] = inL * dryMix + sumL * wetSame + sumR * wetCross;
        bufR[n] = inR * dryMix + sumR * wetSame + sumL * wetCross;
    }

    for (int i = 0; i < 8; ++i) {
        mReverbCombIdx[i] = combIdx[i];
        mReverbDampingState[i] = cleanState(damp[i]);
    }
    for (int i = 0; i < 4; ++i) {
        mReverbAllpassIdx[i] = apIdx[i];
    }
}

void FloatDspNativeEngine::processCore(
    const float* __restrict inL,
    const float* __restrict inR,
    float* __restrict outL,
    float* __restrict outR,
    int frames
) {
    std::memcpy(outL, inL, static_cast<size_t>(frames) * sizeof(float));
    std::memcpy(outR, inR, static_cast<size_t>(frames) * sizeof(float));

    processEqBlock(outL, outR, frames);
    processBinauralBlock(outL, outR, frames);
    processOrbitBlock(outL, outR, frames);
    processReverbBlock(outL, outR, frames);

    const bool requested = mProcessingRequested;
    const float step = mMixStep;
    float wet = mWetMix;

    if (requested && wet == 1.0f) {
        for (int n = 0; n < frames; ++n) {
            outL[n] = softClip(outL[n]);
            outR[n] = softClip(outR[n]);
        }
    } else {
        for (int n = 0; n < frames; ++n) {
            if (requested) {
                if (wet < 1.0f) wet = std::min(1.0f, wet + step);
            } else {
                wet = std::max(0.0f, wet - step);
            }
            const float clippedL = softClip(outL[n]);
            const float clippedR = softClip(outR[n]);
            if (wet == 1.0f) {
                outL[n] = clippedL;
                outR[n] = clippedR;
            } else {
                outL[n] = std::clamp(inL[n] + wet * (clippedL - inL[n]), -1.0f, 1.0f);
                outR[n] = std::clamp(inR[n] + wet * (clippedR - inR[n]), -1.0f, 1.0f);
            }
        }
        mWetMix = wet;
    }
}

void FloatDspNativeEngine::processPcmFloat(const float* __restrict input, float* __restrict output, int frameCount) {
    if (frameCount <= 0) return;
    if (isIdleBypass()) {
        if (input != output) {
            std::memcpy(output, input, static_cast<size_t>(frameCount) * 2 * sizeof(float));
        }
        return;
    }

    ScopedHardwareFtz ftz;
    int processed = 0;
    while (processed < frameCount) {
        const int block = std::min(kBlockFrames, frameCount - processed);
        const float* inPtr = input + static_cast<size_t>(processed) * 2;
        float* outPtr = output + static_cast<size_t>(processed) * 2;

        for (int n = 0; n < block; ++n) {
            mDryL[n] = sanitizeInput(inPtr[n * 2]);
            mDryR[n] = sanitizeInput(inPtr[n * 2 + 1]);
        }

        processCore(mDryL, mDryR, mWorkL, mWorkR, block);

        for (int n = 0; n < block; ++n) {
            outPtr[n * 2] = mWorkL[n];
            outPtr[n * 2 + 1] = mWorkR[n];
        }
        processed += block;
    }
}

void FloatDspNativeEngine::processPcm16(const int16_t* __restrict input, int16_t* __restrict output, int frameCount) {
    if (frameCount <= 0) return;
    if (isIdleBypass()) {
        if (input != output) {
            std::memcpy(output, input, static_cast<size_t>(frameCount) * 2 * sizeof(int16_t));
        }
        return;
    }

    ScopedHardwareFtz ftz;
    int processed = 0;
    while (processed < frameCount) {
        const int block = std::min(kBlockFrames, frameCount - processed);
        const int16_t* inPtr = input + static_cast<size_t>(processed) * 2;
        int16_t* outPtr = output + static_cast<size_t>(processed) * 2;

        for (int n = 0; n < block; ++n) {
            mDryL[n] = static_cast<float>(inPtr[n * 2]) * kInvShortScale;
            mDryR[n] = static_cast<float>(inPtr[n * 2 + 1]) * kInvShortScale;
        }

        processCore(mDryL, mDryR, mWorkL, mWorkR, block);

        for (int n = 0; n < block; ++n) {
            outPtr[n * 2] = floatToPcm16(mWorkL[n]);
            outPtr[n * 2 + 1] = floatToPcm16(mWorkR[n]);
        }
        processed += block;
    }
}

} // namespace lumen::dsp

using lumen::dsp::FloatDspNativeEngine;

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_lumen_audio_service_dsp_NativeFloatDsp_nativeCreate(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint sampleRate
) {
    auto* engine = new FloatDspNativeEngine(static_cast<int>(sampleRate));
    return reinterpret_cast<jlong>(engine);
}

JNIEXPORT void JNICALL
Java_com_lumen_audio_service_dsp_NativeFloatDsp_nativeDestroy(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle
) {
    auto* engine = reinterpret_cast<FloatDspNativeEngine*>(handle);
    delete engine;
}

JNIEXPORT void JNICALL
Java_com_lumen_audio_service_dsp_NativeFloatDsp_nativeConfigure(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle,
    jint sampleRate
) {
    auto* engine = reinterpret_cast<FloatDspNativeEngine*>(handle);
    if (engine) engine->configure(static_cast<int>(sampleRate));
}

JNIEXPORT void JNICALL
Java_com_lumen_audio_service_dsp_NativeFloatDsp_nativeReset(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle
) {
    auto* engine = reinterpret_cast<FloatDspNativeEngine*>(handle);
    if (engine) engine->reset();
}

JNIEXPORT void JNICALL
Java_com_lumen_audio_service_dsp_NativeFloatDsp_nativeUpdate(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle,
    jfloatArray eqCoeffsArray,
    jint eqActiveMask,
    jfloat eqPreamp,
    jboolean binauralEnabled,
    jfloat binauralStrength,
    jfloat binauralRoomSize,
    jboolean binauralCrossfeed,
    jboolean orbitEnabled,
    jfloat orbitDepth,
    jfloat orbitReverbWet,
    jdouble orbitStepSine,
    jdouble orbitStepCosine,
    jboolean reverbEnabled,
    jfloat reverbWet,
    jfloat reverbRoomSize,
    jfloat reverbDamping,
    jfloat reverbWidth,
    jfloat reverbDecay,
    jboolean processingRequested
) {
    auto* engine = reinterpret_cast<FloatDspNativeEngine*>(handle);
    if (!engine) return;

    float coeffsBuf[lumen::dsp::kBandCount * lumen::dsp::kCoeffsPerBand]{};
    const float* coeffsPtr = nullptr;
    if (eqCoeffsArray != nullptr &&
        env->GetArrayLength(eqCoeffsArray) >= lumen::dsp::kBandCount * lumen::dsp::kCoeffsPerBand) {
        env->GetFloatArrayRegion(eqCoeffsArray, 0, lumen::dsp::kBandCount * lumen::dsp::kCoeffsPerBand, coeffsBuf);
        coeffsPtr = coeffsBuf;
    }

    engine->update(
        coeffsPtr,
        static_cast<int>(eqActiveMask),
        static_cast<float>(eqPreamp),
        binauralEnabled == JNI_TRUE,
        static_cast<float>(binauralStrength),
        static_cast<float>(binauralRoomSize),
        binauralCrossfeed == JNI_TRUE,
        orbitEnabled == JNI_TRUE,
        static_cast<float>(orbitDepth),
        static_cast<float>(orbitReverbWet),
        static_cast<double>(orbitStepSine),
        static_cast<double>(orbitStepCosine),
        reverbEnabled == JNI_TRUE,
        static_cast<float>(reverbWet),
        static_cast<float>(reverbRoomSize),
        static_cast<float>(reverbDamping),
        static_cast<float>(reverbWidth),
        static_cast<float>(reverbDecay),
        processingRequested == JNI_TRUE
    );
}

JNIEXPORT jboolean JNICALL
Java_com_lumen_audio_service_dsp_NativeFloatDsp_nativeProcessDirect(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle,
    jobject inputBuffer,
    jint inputOffsetBytes,
    jobject outputBuffer,
    jint outputOffsetBytes,
    jint frameCount,
    jboolean isFloat
) {
    auto* engine = reinterpret_cast<FloatDspNativeEngine*>(handle);
    if (!engine || !inputBuffer || !outputBuffer || frameCount <= 0) return JNI_FALSE;

    auto* rawIn = static_cast<uint8_t*>(env->GetDirectBufferAddress(inputBuffer));
    auto* rawOut = static_cast<uint8_t*>(env->GetDirectBufferAddress(outputBuffer));
    if (!rawIn || !rawOut) return JNI_FALSE;

    const jlong inCap = env->GetDirectBufferCapacity(inputBuffer);
    const jlong outCap = env->GetDirectBufferCapacity(outputBuffer);
    const jlong bytesPerFrame = (isFloat == JNI_TRUE) ? 8LL : 4LL;
    const jlong totalBytes = static_cast<jlong>(frameCount) * bytesPerFrame;
    if (inputOffsetBytes < 0 || outputOffsetBytes < 0 ||
        static_cast<jlong>(inputOffsetBytes) + totalBytes > inCap ||
        static_cast<jlong>(outputOffsetBytes) + totalBytes > outCap) {
        return JNI_FALSE;
    }

    if (isFloat == JNI_TRUE) {
        engine->processPcmFloat(
            reinterpret_cast<const float*>(rawIn + inputOffsetBytes),
            reinterpret_cast<float*>(rawOut + outputOffsetBytes),
            static_cast<int>(frameCount)
        );
    } else {
        engine->processPcm16(
            reinterpret_cast<const int16_t*>(rawIn + inputOffsetBytes),
            reinterpret_cast<int16_t*>(rawOut + outputOffsetBytes),
            static_cast<int>(frameCount)
        );
    }
    return JNI_TRUE;
}

} // extern "C"
