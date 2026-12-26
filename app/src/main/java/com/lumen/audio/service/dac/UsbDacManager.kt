package com.lumen.audio.service.dac

import android.content.Context
import android.content.SharedPreferences
import android.hardware.usb.UsbManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.Format
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class DacSettings(
    val direct: Boolean,
    val exclusive: Boolean,
    val bitPerfect: Boolean,
    val nativeRate: Boolean,
    val fixedVolume: Boolean,
    val banner: Boolean
) {
    companion object {
        fun read(prefs: SharedPreferences) = DacSettings(
            prefs.getBoolean("dac_direct_mode", true),
            prefs.getBoolean("usb_exclusive_mode", true),
            prefs.getBoolean("dac_bit_perfect", false) || prefs.getString("playback_mode", null) == "BIT_PERFECT" ||
                !prefs.getBoolean("native_dsp_mode", true),
            prefs.getBoolean("native_sample_rate", true), prefs.getBoolean("dac_fixed_volume", false),
            prefs.getBoolean("dac_connection_banner", true)
        )
    }
}

internal data class OutputChoice(val id: Int, val label: String)

internal data class AudioRouteState(
    val device: String = "System audio output",
    val usb: Boolean = false,
    val usbHardware: String? = null,
    val rates: List<Int> = emptyList(),
    val encodings: List<String> = emptyList(),
    val track: String? = null,
    val provider: String? = null,
    val source: String? = null,
    val decoded: String? = null,
    val output: String = "Android system mixer",
    val outputs: List<OutputChoice> = emptyList(),
    val preferredId: Int? = null,
    val mimeType: String? = null,
    val codecLabel: String? = null,
    val codecDescription: String? = null,
    val shortCodecBadge: String? = null,
    val bitrateKbps: Int? = null,
    val sampleRateHz: Int? = null,
    val bitDepthLabel: String? = null,
    val channelCount: Int? = null
)

/** Hardware capabilities come from AudioManager. Stream format and sharing mode come from the active sink. */
internal object UsbDacManager {
    private val mutableState = MutableStateFlow(AudioRouteState())
    val state = mutableState.asStateFlow()
    private val mutableDacConnected = MutableStateFlow(false)
    val isDacConnected = mutableDacConnected.asStateFlow()
    private var manager: AudioManager? = null
    private var usbManager: UsbManager? = null
    private var callback: AudioDeviceCallback? = null
    @Volatile var device: AudioDeviceInfo? = null
        private set(value) {
            field = value
            mutableProcessingLocked.value = bypass
        }
    var preferredDevice: AudioDeviceInfo? = null
        private set
    private var preferredId: Int? = null
    private var refreshDevices: (() -> Unit)? = null
    private val mutableProcessingLocked = MutableStateFlow(false)
    val processingLocked = mutableProcessingLocked.asStateFlow()
    @Volatile var settings: DacSettings? = null
        set(value) {
            field = value
            mutableProcessingLocked.value = bypass
        }
    val bypass: Boolean get() = device != null && settings?.bitPerfect == true
    val nativeRequested: Boolean get() = bypass && settings?.direct == true && settings?.exclusive == true
    private var mixerDevice: AudioDeviceInfo? = null
    private var lastSizedUri: android.net.Uri? = null
    private var contentBytes = 0L

    fun selectOutput(id: Int?) {
        preferredId = id
        refreshDevices?.invoke()
    }

    fun start(context: Context, onUsbChanged: () -> Unit) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        manager = audio
        usbManager = context.getSystemService(UsbManager::class.java)
        fun refresh() {
            val devices = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type in OUTPUT_TYPES }
            val selected = devices.firstOrNull { it.id == preferredId }
            val previousPreference = preferredDevice?.id
            preferredDevice = selected
            preferredId = selected?.id
            val active = selected ?: devices.firstOrNull { it.type in USB_TYPES } ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET }
                ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            val usb = active?.takeIf { it.type in USB_TYPES }
            val changed = device?.id != usb?.id || previousPreference != preferredId
            if (changed) clearMixer()
            device = usb
            mutableDacConnected.value = usb != null
            val hardware = if (usb == null) null else runCatching {
                val candidates = usbManager?.deviceList?.values.orEmpty()
                val match = candidates.firstOrNull { it.productName == usb.productName?.toString() }
                match?.let { "%04x:%04x".format(it.vendorId, it.productId) }
            }.getOrNull()
            mutableState.update { it.copy(device = active?.let(::deviceLabel) ?: "System audio output",
                usb = usb != null, usbHardware = hardware, rates = active?.sampleRates?.sorted().orEmpty(),
                encodings = active?.encodings?.map(::encodingName).orEmpty(),
                outputs = devices.map { d -> OutputChoice(d.id, deviceLabel(d)) }, preferredId = preferredId) }
            if (changed) onUsbChanged()
        }
        refreshDevices = ::refresh
        callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
        }.also { audio.registerAudioDeviceCallback(it, Handler(Looper.getMainLooper())) }
        refresh()
    }

    fun stop() {
        clearMixer()
        callback?.let { manager?.unregisterAudioDeviceCallback(it) }
        callback = null
        manager = null
        usbManager = null
        device = null
        mutableDacConnected.value = false
        preferredDevice = null
        preferredId = null
        refreshDevices = null
        settings = null
        lastSizedUri = null
        contentBytes = 0L
        mutableState.value = AudioRouteState()
    }

    fun containerSize(uri: android.net.Uri, headers: Map<String, List<String>>) {
        fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, true) }?.value?.firstOrNull()
        val range = header("Content-Range")
        val bytes = if (range == null) header("Content-Length")?.toLongOrNull() else range.substringAfterLast('/').toLongOrNull()
        if (bytes != null && bytes > 0) {
            lastSizedUri = uri
            contentBytes = bytes
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun source(item: androidx.media3.common.MediaItem?, format: Format?, durationMs: Long, localFileBytes: Long? = null) {
        val meta = item?.mediaMetadata
        val title = listOfNotNull(meta?.title?.toString(), meta?.artist?.toString()).joinToString(" · ").ifBlank { null }
        val codecInfo = format?.let { resolveCodecInfo(it.sampleMimeType, it.codecs) }
        val isLossless = codecInfo?.third in setOf("FLAC", "ALAC", "PCM", "WAV")
        fun sanitizeBps(bps: Long?): Long? {
            val v = bps?.takeIf { it > 0L } ?: return null
            // Reject sample rates mistakenly reported as bitrate by ExoPlayer (44.1 / 48 / 96 kHz).
            if (v == 44_100L || v == 48_000L || v == 96_000L) return null
            if (isLossless && v < 350_000L) return null
            return v
        }
        val knownBytes = (if (lastSizedUri != null && item?.localConfiguration?.uri == lastSizedUri && contentBytes > 0L) contentBytes else null)
            ?: meta?.extras?.getLong("stream_content_length_bytes", 0L)?.takeIf { it > 0L }
            ?: localFileBytes?.takeIf { it > 0L }
            ?: item?.localConfiguration?.uri?.takeIf { it.scheme == "file" }?.path
                ?.let { path -> runCatching { java.io.File(path).length() }.getOrNull()?.takeIf { len -> len > 0L } }
        val bytesDerivedBps = com.lumen.audio.service.encodedBitrateBps(0, knownBytes, durationMs)?.toLong()
        val extraBps = sanitizeBps(meta?.extras?.getInt("stream_bitrate_bps", 0)?.takeIf { it > 0 }?.toLong())
        val averageBps = format?.let { f ->
            if (codecInfo?.third == "FLAC") {
                // A low measured rate is valid for highly compressible or quiet audio.
                sanitizeBps(f.averageBitrate.toLong()) ?: bytesDerivedBps ?: extraBps
            } else {
                sanitizeBps(f.bitrate.toLong()) ?: sanitizeBps(f.averageBitrate.toLong())
                    ?: sanitizeBps(f.peakBitrate.toLong()) ?: extraBps
                    ?: bytesDerivedBps ?: sanitizeBps(pcmBitrateBps(f))
            }
        } ?: extraBps ?: bytesDerivedBps
        val description = format?.let { f ->
            listOfNotNull(f.sampleMimeType, f.codecs, f.containerMimeType?.takeUnless { it == f.sampleMimeType },
                averageBps?.let { "${it / 1000} kbps" },
                f.sampleRate.takeIf { it > 0 }?.let { "$it Hz" },
                f.pcmEncoding.takeIf { it != C.ENCODING_INVALID && it != Format.NO_VALUE }?.let(::encodingName),
                f.channelCount.takeIf { it > 0 }?.let { "$it ch" },
                durationMs.takeIf { it > 0 }?.let { "%d:%02d".format(it / 60_000, it / 1000 % 60) }).joinToString(" · ")
        }
        val bitDepth = format?.let { resolveBitDepthLabel(it.pcmEncoding, it.sampleMimeType) }
        mutableState.update {
            it.copy(
                track = title,
                provider = meta?.extras?.getString("stream_provider"),
                source = description,
                mimeType = format?.sampleMimeType,
                codecLabel = codecInfo?.first,
                codecDescription = codecInfo?.second,
                shortCodecBadge = codecInfo?.third,
                bitrateKbps = averageBps?.let { bps -> (bps / 1000L).toInt().takeIf { v -> v > 0 } },
                sampleRateHz = format?.sampleRate?.takeIf { sr -> sr > 0 },
                bitDepthLabel = bitDepth,
                channelCount = format?.channelCount?.takeIf { ch -> ch > 0 }
            )
        }
    }

    private fun pcmBitrateBps(format: Format): Long? {
        val mime = format.sampleMimeType.orEmpty().lowercase()
        if (!mime.contains("raw") && !mime.contains("pcm") && !mime.contains("wav")) return null
        val sr = format.sampleRate.takeIf { it > 0 } ?: return null
        val ch = format.channelCount.takeIf { it > 0 } ?: return null
        val bits = when (format.pcmEncoding) {
            AudioFormat.ENCODING_PCM_8BIT -> 8
            AudioFormat.ENCODING_PCM_16BIT -> 16
            AudioFormat.ENCODING_PCM_24BIT_PACKED, C.ENCODING_PCM_24BIT -> 24
            AudioFormat.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT -> 32
            else -> return null
        }
        return sr.toLong() * ch * bits
    }

    private fun resolveCodecInfo(mime: String?, codecs: String?): Triple<String, String, String> {
        val m = mime.orEmpty().lowercase()
        val c = codecs.orEmpty().lowercase()
        return when {
            m.contains("eac3-joc") || c.contains("ec+3") -> Triple("E-AC-3 JOC", "Dolby Digital Plus with Dolby Atmos (Joint Object Coding)", "ATMOS")
            m.contains("eac3") || c.contains("ec-3") -> Triple("E-AC-3", "Dolby Digital Plus (Enhanced AC-3)", "E-AC-3")
            m.contains("ac4") || c.contains("ac-4") -> Triple("AC-4", "Dolby AC-4 Next-Generation Immersive Audio", "AC-4")
            m.contains("flac") -> Triple("FLAC", "Free Lossless Audio Codec", "FLAC")
            m.contains("alac") -> Triple("ALAC", "Apple Lossless Audio Codec", "ALAC")
            m.contains("opus") || c.contains("opus") -> Triple("Opus", "IETF Opus Interactive Lossy Audio Codec", "OPUS")
            m.contains("vorbis") -> Triple("Vorbis", "Xiph.Org Ogg Vorbis Lossy Audio", "OGG")
            m.contains("mpeg") || m.contains("mp3") -> Triple("MP3", "MPEG-1 Audio Layer III", "MP3")
            m.contains("mp4a") || m.contains("aac") || c.contains("mp4a.40.2") -> Triple("AAC-LC", "Advanced Audio Coding (MPEG-4 Low Complexity)", "AAC")
            m.contains("raw") || m.contains("pcm") || m.contains("wav") -> Triple("PCM", "Uncompressed Linear Pulse-Code Modulation", "PCM")
            else -> {
                val fallback = mime?.substringAfter('/')?.uppercase()?.ifBlank { "AUDIO" } ?: "AUDIO"
                Triple(fallback, mime ?: "Digital Audio Stream", fallback)
            }
        }
    }

    private fun resolveBitDepthLabel(pcmEncoding: Int, mime: String?): String = when (pcmEncoding) {
        AudioFormat.ENCODING_PCM_8BIT -> "8-bit"
        AudioFormat.ENCODING_PCM_16BIT -> "16-bit"
        AudioFormat.ENCODING_PCM_24BIT_PACKED, C.ENCODING_PCM_24BIT -> "24-bit"
        AudioFormat.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT -> "32-bit"
        AudioFormat.ENCODING_PCM_FLOAT -> "32-bit Float"
        else -> if (mime?.contains("flac", ignoreCase = true) == true) "16–24 bit Lossless" else "Variable Bit Depth"
    }

    fun decoded(format: Format) {
        val value = "${format.sampleRate} Hz · ${encodingName(format.pcmEncoding)} · ${format.channelCount} ch"
        mutableState.update { it.copy(decoded = value) }
    }

    fun output(description: String) = mutableState.update { it.copy(output = description) }

    /** Applies only a mixer mode that exactly matches the requested PCM stream. */
    internal fun applyBitPerfectMixer(
        device: AudioDeviceInfo?,
        sampleRateHz: Int,
        bitDepth: Int,
        apiLevel: Int,
        provider: MixerAttributesProvider,
        attributes: AudioAttributes? = null,
        preferFloat: Boolean = false,
        channelCount: Int = 2
    ): BitPerfectResult {
        if (apiLevel < 34 || sampleRateHz <= 0 || bitDepth !in setOf(16, 24, 32) || channelCount !in 1..8) {
            return BitPerfectResult.Unavailable
        }
        val expectedMask = when (channelCount) {
            1 -> AudioFormat.CHANNEL_OUT_MONO
            2 -> AudioFormat.CHANNEL_OUT_STEREO
            else -> AudioFormat.CHANNEL_OUT_DEFAULT
        }
        val encodings = when (bitDepth) {
            16 -> listOf(AudioFormat.ENCODING_PCM_16BIT)
            24 -> listOf(AudioFormat.ENCODING_PCM_24BIT_PACKED)
            else -> if (preferFloat) listOf(AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT)
                else listOf(AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT)
        }
        val supported = runCatching { provider.getSupported(device) }.getOrDefault(emptyList())
        val matching = encodings.firstNotNullOfOrNull { encoding ->
            supported.firstOrNull {
                it.mixerBehavior == MixerAttribute.BEHAVIOR_BIT_PERFECT &&
                    it.sampleRate == sampleRateHz && it.encoding == encoding &&
                    Integer.bitCount(it.channelMask) == channelCount &&
                    (channelCount > 2 || it.channelMask == expectedMask)
            }
        }
        val preferred = runCatching { provider.getPreferred(attributes, device) }.getOrNull()
        val preferredMatches = preferred != null && matchesMixer(preferred, sampleRateHz, matching)
        if (matching == null) {
            if (preferred?.mixerBehavior == MixerAttribute.BEHAVIOR_BIT_PERFECT) {
                runCatching { provider.clear(attributes, device) }
            }
            return BitPerfectResult.Fallback("No matching bit-perfect mixer format is available")
        }
        if (!preferredMatches && preferred?.mixerBehavior == MixerAttribute.BEHAVIOR_BIT_PERFECT) {
            runCatching { provider.clear(attributes, device) }
        }
        val nowPreferred = runCatching { provider.getPreferred(attributes, device) }.getOrNull()
        if (!matchesMixer(nowPreferred, sampleRateHz, matching)) {
            val accepted = runCatching { provider.set(attributes, device, matching) }.getOrDefault(false)
            if (!accepted) return BitPerfectResult.Fallback("Android rejected the bit-perfect mixer format")
        }
        val verified = runCatching { provider.getPreferred(attributes, device) }.getOrNull()
        if (!matchesMixer(verified, sampleRateHz, matching)) {
            runCatching { provider.clear(attributes, device) }
            return BitPerfectResult.Fallback("Android did not verify the requested bit-perfect mixer format")
        }
        return BitPerfectResult.Verified(sampleRateHz, bitDepth)
    }

    private fun matchesMixer(actual: MixerAttribute?, sampleRateHz: Int, expected: MixerAttribute?): Boolean =
        actual != null && expected != null && actual.mixerBehavior == MixerAttribute.BEHAVIOR_BIT_PERFECT &&
            actual.sampleRate == sampleRateHz && actual.encoding == expected.encoding && actual.channelMask == expected.channelMask

    @Synchronized fun clearMixer() {
        val previous = mixerDevice ?: device ?: return
        mixerDevice = null
        if (Build.VERSION.SDK_INT >= 34) runCatching { manager?.clearPreferredMixerAttributes(mediaAttributes(), previous) }
    }

    @Synchronized fun applyMixer(format: Format): AudioFormat? {
        val selected = device ?: return null
        if (!bypass || settings?.nativeRate != true || Build.VERSION.SDK_INT < 34) return null
        return runCatching { applyMatchingMixer(selected, format) }.getOrNull()
    }

    @RequiresApi(34)
    private fun applyMatchingMixer(selected: AudioDeviceInfo, format: Format): AudioFormat? {
        val audio = manager ?: return null
        val attrs = mediaAttributes()
        val encoding = when (format.pcmEncoding) {
            C.ENCODING_PCM_24BIT -> AudioFormat.ENCODING_PCM_24BIT_PACKED
            C.ENCODING_PCM_32BIT -> AudioFormat.ENCODING_PCM_32BIT
            else -> format.pcmEncoding
        }
        val bitDepth = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> 16
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
            AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT -> 32
            else -> return null
        }
        val provider = AndroidMixerAttributesProvider(audio)
        val result = applyBitPerfectMixer(
            selected, format.sampleRate, bitDepth, Build.VERSION.SDK_INT, provider,
            attributes = attrs,
            preferFloat = encoding == AudioFormat.ENCODING_PCM_FLOAT,
            channelCount = format.channelCount
        )
        if (result !is BitPerfectResult.Verified) return null
        mixerDevice = selected
        return provider.getPreferred(attrs, selected)?.raw?.format
    }

    private fun mediaAttributes() = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

    private fun encodingName(encoding: Int): String = when (encoding) {
        AudioFormat.ENCODING_PCM_8BIT -> "8-bit PCM"
        AudioFormat.ENCODING_PCM_16BIT -> "16-bit PCM"
        AudioFormat.ENCODING_PCM_24BIT_PACKED, C.ENCODING_PCM_24BIT -> "24-bit PCM"
        AudioFormat.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT -> "32-bit PCM"
        AudioFormat.ENCODING_PCM_FLOAT -> "32-bit float"
        else -> "encoding $encoding"
    }

    private fun deviceLabel(device: AudioDeviceInfo): String = when (device.type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone speaker"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired headphones"
        else -> device.productName?.toString()?.takeIf(String::isNotBlank) ?: "Audio output ${device.id}"
    }

    private val USB_TYPES = setOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY)
    private val OUTPUT_TYPES = USB_TYPES + setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HEARING_AID)
}
