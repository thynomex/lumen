package com.lumen.audio.service.dsp

/** Separate from the ten-band parametric EQ. Keep the five-band 1.8.2 preference format readable. */
internal data class FiveBandPreset(val name: String, val gains: List<Float>) {
    companion object {
        val builtIns = listOf(
            FiveBandPreset("Flat", List(5) { 0f }),
            FiveBandPreset("Bass Boost", listOf(6f, 4f, 0f, -2f, -4f)),
            FiveBandPreset("Treble Boost", listOf(-4f, -2f, 0f, 4f, 6f)),
            FiveBandPreset("Vocal", listOf(-2f, -1f, 4f, 3f, -1f)),
            FiveBandPreset("Acoustic", listOf(3f, 1f, 0f, 2f, 3f)),
            FiveBandPreset("Electronic", listOf(4f, 2f, -1f, 2f, 4f))
        )

        fun validName(name: String): Boolean = name.isNotBlank() && name.length <= 48 &&
            name.none { it.isISOControl() || it == '|' || it == ';' } &&
            builtIns.none { it.name.equals(name.trim(), true) }

        fun decode(encoded: String): List<FiveBandPreset> = encoded.splitToSequence(";;").mapNotNull { entry ->
            val name = entry.substringBefore('|').trim()
            if (!validName(name)) return@mapNotNull null
            val gains = entry.substringAfter('|', "").split(',').map {
                it.toFloatOrNull()?.takeIf { gain -> gain in -12f..12f } ?: return@mapNotNull null
            }
            if (gains.size == 5) FiveBandPreset(name, gains) else null
        }.distinctBy { it.name.lowercase() }.toList()

        fun encode(presets: List<FiveBandPreset>): String =
            presets.joinToString(";;") { "${it.name}|${it.gains.joinToString(",")}" }
    }
}
