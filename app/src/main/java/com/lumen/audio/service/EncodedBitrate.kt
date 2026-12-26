package com.lumen.audio.service

/** File bytes over media duration give the encoded average. Transport throughput and decoded PCM
 * describe different rates and cannot substitute for an unknown compressed bitrate. */
internal fun encodedBitrateBps(formatBps: Int, bytes: Long?, durationMs: Long): Int? {
    if (formatBps > 0) return formatBps
    if (bytes == null || bytes <= 0L || durationMs <= 0L) return null
    val measured = bytes.toDouble() * 8_000.0 / durationMs
    if (measured !in 1.0..Int.MAX_VALUE.toDouble()) return null
    return measured.toInt()
}
