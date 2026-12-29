package com.codetrio.spatialflow.util

import java.io.IOException

// Route JNI failures through the existing lyrics fallback and download failure handlers.
internal inline fun <T> withFFmpegKit(operation: () -> T): T {
    try {
        return operation()
    } catch (error: Error) {
        // FFmpegKit wraps the first UnsatisfiedLinkError in a plain Error.
        // Later calls can throw NoClassDefFoundError for the failed initializer.
        if (error !is LinkageError && error.cause !is UnsatisfiedLinkError) throw error
        throw IOException("FFmpegKit could not load its native libraries", error)
    }
}
