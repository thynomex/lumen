// Adapted for Lumen from SpatialFlow 1.8.4, RecapMediaExporter.kt, EGL blitter (Apache License 2.0).
package com.lumen.audio.ui.recap

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import android.content.ContentValues
import android.content.Context
import android.graphics.Canvas
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.*
import java.io.File
import java.io.OutputStream

internal object RecapMediaExporter {
    private const val EGL_RECORDABLE_ANDROID = 0x3142
    private const val MP4_WIDTH = 1080
    private const val MP4_HEIGHT = 1920

    suspend fun export(context: Context, story: RecapCanvas, video: Boolean, prefix: String = "Lumen_Recap_" + System.currentTimeMillis(), progress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        val bitmap = Bitmap.createBitmap(MP4_WIDTH, MP4_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        try {
            if (video) {
                check(context.cacheDir.usableSpace > 100_000_000L) { "Free up storage to export this video" }
                val temp = File.createTempFile("recap-", ".mp4", context.cacheDir)
                try {
                    encode(temp, story, bitmap, canvas, progress)
                    ensureActive()
                    publish(context, "$prefix.mp4", true) { out ->
                        temp.inputStream().use { input -> copyVideo(input, out) { ensureActive() } }
                    }
                } finally { temp.delete() }
            } else {
                for (scene in RecapScene.entries) {
                    ensureActive()
                    story.draw(canvas, scene.startMs + scene.lengthMs / 2)
                    publish(context, prefix + "_" + (scene.ordinal + 1).toString().padStart(2,'0') + ".png", false) {
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                        ensureActive()
                    }
                    progress((scene.ordinal + 1) * 100 / RecapScene.entries.size)
                }
            }
        } finally { bitmap.recycle() }
    }

    private fun copyVideo(input: java.io.InputStream, out: OutputStream, active: () -> Unit) {
        val buffer = ByteArray(128 * 1024)
        while (true) {
            active()
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer,0,n)
        }
    }

    private fun publish(context: Context, name: String, video: Boolean, write: (OutputStream) -> Unit) {
        val folder = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        if (Build.VERSION.SDK_INT < 29) {
            @Suppress("DEPRECATION") val dir = File(Environment.getExternalStoragePublicDirectory(folder), "Lumen")
            check(dir.isDirectory || dir.mkdirs()) { "Allow storage access to save your recap" }
            val file = File(dir, name)
            try { file.outputStream().use(write) } catch (error: Throwable) { file.delete(); throw error }
            android.media.MediaScannerConnection.scanFile(context, arrayOf(file.path), null, null)
            return
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, if (video) "video/mp4" else "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Lumen")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val uri = checkNotNull(resolver.insert(collection, values))
        try {
            checkNotNull(resolver.openOutputStream(uri)).use(write)
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            check(resolver.update(uri,values,null,null) == 1)
        } catch (error: Throwable) {
            runCatching { resolver.delete(uri,null,null) }
            throw error
        }
    }

    // Keep the EGL context and all codec calls on the same IO thread until teardown.
    private fun CoroutineScope.encode(file: File, story: RecapCanvas, bitmap: Bitmap, canvas: Canvas, progress: (Int) -> Unit) {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, MP4_WIDTH, MP4_HEIGHT).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 12_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, RecapMotion.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        var input: Surface? = null
        var renderer: EglSurfaceBlitter? = null
        var muxer: MediaMuxer? = null
        try {
            codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface().also { input = it }
            codec.start()
            val output = MediaMuxer(file.path,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
            val blitter = EglSurfaceBlitter(surface,MP4_WIDTH,MP4_HEIGHT).also { renderer = it }
            val info = MediaCodec.BufferInfo()
            var track = -1
            var written = 0
            fun drain(final: Boolean) {
                val deadline = android.os.SystemClock.elapsedRealtime() + 15_000L
                while (true) {
                    ensureActive()
                    check(android.os.SystemClock.elapsedRealtime() < deadline) { "Video encoder timed out" }
                    val i = codec.dequeueOutputBuffer(info,if (final) 10_000L else 0L)
                    if (i == MediaCodec.INFO_TRY_AGAIN_LATER && !final) return
                    if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = output.addTrack(codec.outputFormat)
                        output.start()
                    } else if (i >= 0) {
                        try {
                            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                output.writeSampleData(track,checkNotNull(codec.getOutputBuffer(i)),info)
                                written++
                            }
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                        } finally { codec.releaseOutputBuffer(i,false) }
                    }
                }
            }
            for (i in 0 until RecapMotion.frames) {
                ensureActive()
                drain(false)
                val time = RecapMotion.ptsNs(i)
                story.draw(canvas,time / 1_000_000L)
                blitter.drawFrame(bitmap,time)
                if (i % 15 == 0) progress(i*100/RecapMotion.frames)
            }
            codec.signalEndOfInputStream()
            drain(true)
            check(written == RecapMotion.frames) { "Incomplete video" }
            output.stop()
        } finally {
            runCatching { renderer?.release() }
            runCatching { input?.release() }
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { muxer?.release() }
        }
    }

    private class EglSurfaceBlitter(surface: Surface, private val width: Int, private val height: Int) {
        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var program = 0
        private var texId = 0
        private var aPosLoc = -1
        private var aTexLoc = -1
        private var texAllocated = false

        private val vertexBuf: FloatBuffer = floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        // Flip V because Android Bitmap row 0 is top, GL texture coord 0 is bottom
        private val texBuf: FloatBuffer = floatBuffer(floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f))

        init {
            try {
                initialize(surface)
            } catch (failure: Throwable) {
                runCatching { release() }
                throw failure
            }
        }

        private fun initialize(surface: Surface) {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(eglDisplay != EGL14.EGL_NO_DISPLAY) { "Unable to get EGL14 display" }
            val version = IntArray(2)
            check(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) { "EGL14 init failed" }

            val configAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            check(EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0)) {
                "EGL14 chooseConfig failed"
            }
            val cfg = configs[0] ?: error("No recordable EGL14 config found")

            eglContext = EGL14.eglCreateContext(
                eglDisplay, cfg, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
            )
            eglSurface = EGL14.eglCreateWindowSurface(
                eglDisplay, cfg, surface, intArrayOf(EGL14.EGL_NONE), 0
            )
            check(eglContext != EGL14.EGL_NO_CONTEXT && eglSurface != EGL14.EGL_NO_SURFACE)
            check(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                "EGL14 makeCurrent failed"
            }

            GLES20.glViewport(0, 0, width, height)
            program = buildProgram()
            aPosLoc = GLES20.glGetAttribLocation(program, "aPos")
            aTexLoc = GLES20.glGetAttribLocation(program, "aTex")
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            texId = ids[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }

        fun drawFrame(bitmap: Bitmap, ptsNs: Long) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            // Allocate GPU texture storage once, then stream pixels in-place with texSubImage2D
            if (!texAllocated) {
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
                texAllocated = true
            } else {
                GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
            }
            GLES20.glUseProgram(program)
            GLES20.glEnableVertexAttribArray(aPosLoc)
            GLES20.glVertexAttribPointer(aPosLoc, 2, GLES20.GL_FLOAT, false, 0, vertexBuf)
            GLES20.glEnableVertexAttribArray(aTexLoc)
            GLES20.glVertexAttribPointer(aTexLoc, 2, GLES20.GL_FLOAT, false, 0, texBuf)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(aPosLoc)
            GLES20.glDisableVertexAttribArray(aTexLoc)

            check(EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, ptsNs))
            check(EGL14.eglSwapBuffers(eglDisplay, eglSurface))
        }

        fun release() {
            if (texId != 0) GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
            if (program != 0) GLES20.glDeleteProgram(program)
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                EGL14.eglTerminate(eglDisplay)
            }
            eglDisplay = EGL14.EGL_NO_DISPLAY
            eglContext = EGL14.EGL_NO_CONTEXT
            eglSurface = EGL14.EGL_NO_SURFACE
        }

        private fun buildProgram(): Int {
            val vSrc = """
                attribute vec2 aPos;
                attribute vec2 aTex;
                varying vec2 vTex;
                void main() {
                    gl_Position = vec4(aPos, 0.0, 1.0);
                    vTex = aTex;
                }
            """.trimIndent()
            val fSrc = """
                precision mediump float;
                varying vec2 vTex;
                uniform sampler2D uTex;
                void main() {
                    gl_FragColor = texture2D(uTex, vTex);
                }
            """.trimIndent()
            val vs = compile(GLES20.GL_VERTEX_SHADER, vSrc)
            val fs = compile(GLES20.GL_FRAGMENT_SHADER, fSrc)
            return GLES20.glCreateProgram().also {
                GLES20.glAttachShader(it, vs)
                GLES20.glAttachShader(it, fs)
                GLES20.glLinkProgram(it)
                GLES20.glDeleteShader(vs)
                GLES20.glDeleteShader(fs)
            }
        }

        private fun compile(type: Int, src: String): Int = GLES20.glCreateShader(type).also {
            GLES20.glShaderSource(it, src)
            GLES20.glCompileShader(it)
        }

        private fun floatBuffer(data: FloatArray): FloatBuffer = ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                position(0)
            }
    }
}
