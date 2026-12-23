package com.lumen.audio.service.dac

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbDacManagerMixerTest {
    private class FakeMixerProvider(
        private val supported: List<MixerAttribute>,
        private var preferred: MixerAttribute? = null,
        private val acceptSet: Boolean = true
    ) : MixerAttributesProvider {
        var clearedCount = 0
        var lastSet: MixerAttribute? = null
        override fun getSupported(device: AudioDeviceInfo?) = supported
        override fun getPreferred(attributes: AudioAttributes?, device: AudioDeviceInfo?) = preferred
        override fun set(attributes: AudioAttributes?, device: AudioDeviceInfo?, mixerAttribute: MixerAttribute): Boolean {
            if (!acceptSet) return false
            lastSet = mixerAttribute
            preferred = mixerAttribute
            return true
        }
        override fun clear(attributes: AudioAttributes?, device: AudioDeviceInfo?): Boolean {
            clearedCount++
            preferred = null
            return true
        }
    }

    @Test
    fun clearsStalePreferenceWhenRateDoesNotMatch() {
        val stale = MixerAttribute(MixerAttribute.BEHAVIOR_BIT_PERFECT, 48000, AudioFormat.ENCODING_PCM_24BIT_PACKED)
        val provider = FakeMixerProvider(listOf(stale), stale)
        val result = UsbDacManager.applyBitPerfectMixer(null, 96000, 24, 34, provider)
        assertTrue(result is BitPerfectResult.Fallback)
        assertEquals(1, provider.clearedCount)
        assertEquals(null, provider.getPreferred(null, null))
    }

    @Test
    fun prefersFloatWhenRequestedAndVerifiesReadback() {
        val bitPerfectFloat = MixerAttribute(MixerAttribute.BEHAVIOR_BIT_PERFECT, 192000, AudioFormat.ENCODING_PCM_FLOAT)
        val provider = FakeMixerProvider(listOf(bitPerfectFloat))
        val result = UsbDacManager.applyBitPerfectMixer(null, 192000, 32, 34, provider, preferFloat = true)
        assertEquals(BitPerfectResult.Verified(192000, 32), result)
        assertEquals(AudioFormat.ENCODING_PCM_FLOAT, provider.lastSet?.encoding)
    }
}
