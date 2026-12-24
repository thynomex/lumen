package com.lumen.audio.service.dsp

import java.nio.ByteBuffer

/**
 * JNI bridge to the native C++/NEON stereo float DSP chain (`FloatDspNative.cpp` in `liblumen_audio.so`).
 *
 * Gracefully reports [isAvailable] == false on non-Android JVMs (unit tests), allowing
 * [FloatDspChainProcessor] to fall back cleanly to its pure-Kotlin implementation.
 */
internal object NativeFloatDsp {
    val isAvailable: Boolean = try {
        System.loadLibrary("lumen_audio")
        true
    } catch (_: Throwable) {
        false
    }

    external fun nativeCreate(sampleRate: Int): Long
    external fun nativeDestroy(handle: Long)
    external fun nativeConfigure(handle: Long, sampleRate: Int)
    external fun nativeReset(handle: Long)
    external fun nativeUpdate(
        handle: Long,
        eqCoeffs: FloatArray,
        eqActiveMask: Int,
        eqPreamp: Float,
        binauralEnabled: Boolean,
        binauralStrength: Float,
        binauralRoomSize: Float,
        binauralCrossfeed: Boolean,
        orbitEnabled: Boolean,
        orbitDepth: Float,
        orbitReverbWet: Float,
        orbitStepSine: Double,
        orbitStepCosine: Double,
        reverbEnabled: Boolean,
        reverbWet: Float,
        reverbRoomSize: Float,
        reverbDamping: Float,
        reverbWidth: Float,
        reverbDecay: Float,
        processingRequested: Boolean
    )
    external fun nativeProcessDirect(
        handle: Long,
        inputBuffer: ByteBuffer,
        inputOffsetBytes: Int,
        outputBuffer: ByteBuffer,
        outputOffsetBytes: Int,
        frameCount: Int,
        isFloat: Boolean
    ): Boolean
}
