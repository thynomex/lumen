package com.codetrio.spatialflow.service

internal object SmartPreload {
    const val KEY = "smart_preload_depth"
    const val DEFAULT_DEPTH = 2
    val options = listOf(0, 1, 2, 5)

    fun depth(selected: Int, metered: Boolean, dataSaver: Boolean): Int {
        val requested = selected.takeIf { it in options } ?: DEFAULT_DEPTH
        return when {
            dataSaver -> 0
            metered -> minOf(requested, 1)
            else -> requested
        }
    }

    // The service already puts shuffled entries in playback order.
    fun upcoming(size: Int, current: Int, depth: Int, repeatOne: Boolean, repeatAll: Boolean): List<Int> {
        if (repeatOne || current !in 0 until size) return emptyList()
        return (1..minOf(depth, size - 1)).mapNotNull { offset ->
            val index = current + offset
            when {
                index < size -> index
                repeatAll -> index % size
                else -> null
            }
        }
    }
}
