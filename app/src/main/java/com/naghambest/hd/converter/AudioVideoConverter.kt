package com.naghambest.hd.converter

import android.content.Context
import android.provider.DocumentsContract
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES20
import android.opengl.GLUtils
import android.view.Surface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.CoroutineContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Creates a 720p H.264 still-title video stream and muxes the source audio track into MP4. */
object AudioVideoConverter {
    suspend fun export(
        context: Context,
        audioUri: Uri,
        title: String,
        destination: Uri,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        val jobContext = currentCoroutineContext()
        jobContext.ensureActive()
        val extractor = MediaExtractor()
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var renderer: EglFrameRenderer? = null
        var muxerStarted = false
        var outputWritten = false
        val temp = File(context.cacheDir, "nagham-${System.nanoTime()}.mp4")
        try {
            extractor.setDataSource(context, audioUri, null)
            val audioTrack = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("لم يتم العثور على مسار صوتي داخل الملف")
            val audioFormat = extractor.getTrackFormat(audioTrack)
            val durationUs = runCatching { audioFormat.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(60_000_000L).coerceAtLeast(1_000_000L)
            extractor.selectTrack(audioTrack)

            muxer = MediaMuxer(temp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val audioMuxerTrack = try {
                muxer.addTrack(audioFormat)
            } catch (e: Exception) {
                error("صيغة الصوت ${audioFormat.getString(MediaFormat.KEY_MIME)} غير مدعومة مباشرة داخل MP4 على هذا الهاتف")
            }

            val videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 1280, 720).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfoCompat.COLOR_FORMAT_SURFACE)
                setInteger(MediaFormat.KEY_BIT_RATE, 1_400_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 1)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val inputSurface = encoder.createInputSurface()
            encoder.start()
            renderer = EglFrameRenderer(inputSurface, title)

            val info = MediaCodec.BufferInfo()
            var videoMuxerTrack = -1
            fun drain(endOfStream: Boolean): Boolean {
                var sawEnd = false
                var keepDraining = true
                while (keepDraining) {
                    jobContext.ensureActive()
                    val outputIndex = encoder!!.dequeueOutputBuffer(info, if (endOfStream) 10_000L else 2_000L)
                    when {
                        outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> keepDraining = false
                        outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            check(videoMuxerTrack == -1) { "تم تغيير تنسيق الفيديو أكثر من مرة" }
                            videoMuxerTrack = muxer!!.addTrack(encoder.outputFormat)
                            muxer!!.start()
                            muxerStarted = true
                        }
                        outputIndex >= 0 -> {
                            val outputBuffer = encoder.getOutputBuffer(outputIndex)
                            if (info.size > 0 && muxerStarted && outputBuffer != null &&
                                (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                            ) {
                                outputBuffer.position(info.offset)
                                outputBuffer.limit(info.offset + info.size)
                                muxer!!.writeSampleData(videoMuxerTrack, outputBuffer, info)
                            }
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) sawEnd = true
                            encoder.releaseOutputBuffer(outputIndex, false)
                            if (sawEnd) keepDraining = false
                        }
                    }
                }
                return sawEnd
            }

            // Two timestamped frames are enough for this static artwork: the second anchors
            // the video's duration close to the source audio's final timestamp.
            renderer.render(0L)
            val formatDeadline = android.os.SystemClock.elapsedRealtime() + 15_000L
            while (!muxerStarted && android.os.SystemClock.elapsedRealtime() < formatDeadline) {
                drain(false)
                if (!muxerStarted) kotlinx.coroutines.delay(25L)
            }
            check(muxerStarted) { "لم يبدأ ترميز الفيديو على هذا الجهاز خلال المهلة" }
            withContext(Dispatchers.Main) { onProgress(0.08f) }

            copyAudioSamples(extractor, muxer!!, audioMuxerTrack, audioFormat, durationUs, jobContext, onProgress)
            withContext(Dispatchers.Main) { onProgress(0.78f) }

            val finalFrameUs = (durationUs - 500_000L).coerceAtLeast(500_000L)
            renderer.render(finalFrameUs * 1_000L)
            drain(false)
            withContext(Dispatchers.Main) { onProgress(0.88f) }

            encoder.signalEndOfInputStream()
            var eos = false
            while (!eos) eos = drain(true)
            withContext(Dispatchers.Main) { onProgress(0.94f) }

            muxer.stop()
            muxerStarted = false
            muxer.release()
            muxer = null
            val totalBytes = temp.length().coerceAtLeast(1L)
            context.contentResolver.openOutputStream(destination, "w")?.use { output ->
                temp.inputStream().buffered().use { input ->
                    val buffer = ByteArray(128 * 1024)
                    var copied = 0L
                    var lastReported = 0L
                    while (true) {
                        jobContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        if (copied - lastReported >= 2L * 1024L * 1024L || copied >= totalBytes) {
                            lastReported = copied
                            val value = 0.94f + 0.06f * (copied.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            withContext(Dispatchers.Main) { onProgress(value) }
                        }
                    }
                }
            } ?: error("تعذر فتح ملف الوجهة للحفظ")
            outputWritten = true
            withContext(Dispatchers.Main) { onProgress(1f) }
        } finally {
            runCatching { renderer?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { extractor.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            if (!outputWritten) runCatching {
                if (DocumentsContract.isDocumentUri(context, destination)) DocumentsContract.deleteDocument(context.contentResolver, destination)
                else context.contentResolver.delete(destination, null, null)
            }
            temp.delete()
        }
    }

    private suspend fun copyAudioSamples(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        trackIndex: Int,
        format: MediaFormat,
        durationUs: Long,
        jobContext: CoroutineContext,
        onProgress: (Float) -> Unit
    ) {
        val initial = runCatching { format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(256 * 1024)
            .coerceIn(16 * 1024, 8 * 1024 * 1024)
        val buffer = ByteBuffer.allocateDirect(maxOf(initial, 2 * 1024 * 1024))
        val info = MediaCodec.BufferInfo()
        var sampleCounter = 0
        while (true) {
            if (sampleCounter++ % 48 == 0) {
                jobContext.ensureActive()
                val fraction = (extractor.sampleTime.toFloat() / durationUs.toFloat()).coerceIn(0f, 1f)
                withContext(Dispatchers.Main) { onProgress(0.08f + 0.70f * fraction) }
            }
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            check(size <= buffer.capacity()) { "حجم إطار الصوت أكبر من المخزن المسموح" }
            info.set(0, size, extractor.sampleTime.coerceAtLeast(0L), extractor.sampleFlags)
            buffer.position(0); buffer.limit(size)
            muxer.writeSampleData(trackIndex, buffer, info)
            extractor.advance()
        }
    }

    private object MediaCodecInfoCompat {
        const val COLOR_FORMAT_SURFACE = 0x7F000789
    }
}

private class EglFrameRenderer(private val inputSurface: Surface, title: String) {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: android.opengl.EGLConfig
    private val eglContext: android.opengl.EGLContext
    private val eglSurface: android.opengl.EGLSurface
    private val program: Int
    private val textureId: Int
    private val bitmap: Bitmap
    private val positionBuffer: java.nio.FloatBuffer
    private val textureBuffer: java.nio.FloatBuffer

    init {
        val versions = IntArray(2)
        check(EGL14.eglInitialize(display, versions, 0, versions, 1)) { "تعذر تهيئة EGL" }
        val configAttributes = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            0x3142, 1, // EGL_RECORDABLE_ANDROID for MediaCodec input surfaces
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val number = IntArray(1)
        check(EGL14.eglChooseConfig(display, configAttributes, 0, configs, 0, 1, number, 0) && number[0] > 0) { "لا تتوفر إعدادات EGL مناسبة" }
        config = configs[0]!!
        eglContext = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(eglContext != EGL14.EGL_NO_CONTEXT) { "تعذر إنشاء سياق OpenGL" }
        eglSurface = EGL14.eglCreateWindowSurface(display, config, inputSurface, intArrayOf(EGL14.EGL_NONE), 0)
        check(eglSurface != EGL14.EGL_NO_SURFACE) { "تعذر إنشاء سطح الفيديو" }
        check(EGL14.eglMakeCurrent(display, eglSurface, eglSurface, eglContext)) { "تعذر ربط سطح الفيديو" }

        bitmap = buildArtwork(title)
        val generated = IntArray(1)
        GLES20.glGenTextures(1, generated, 0)
        textureId = generated[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)

        val positions = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        val coords = floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f)
        positionBuffer = ByteBuffer.allocateDirect(positions.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(positions); position(0) }
        textureBuffer = ByteBuffer.allocateDirect(coords.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(coords); position(0) }
    }

    fun render(presentationTimeNs: Long) {
        EGL14.eglMakeCurrent(display, eglSurface, eglSurface, eglContext)
        GLES20.glViewport(0, 0, 1280, 720)
        GLES20.glUseProgram(program)
        val position = GLES20.glGetAttribLocation(program, "aPosition")
        val texCoord = GLES20.glGetAttribLocation(program, "aTexCoord")
        GLES20.glEnableVertexAttribArray(position)
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, positionBuffer)
        GLES20.glEnableVertexAttribArray(texCoord)
        GLES20.glVertexAttribPointer(texCoord, 2, GLES20.GL_FLOAT, false, 0, textureBuffer)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexture"), 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        EGLExt.eglPresentationTimeANDROID(display, eglSurface, presentationTimeNs.coerceAtLeast(0L))
        check(EGL14.eglSwapBuffers(display, eglSurface)) { "فشل إرسال إطار الفيديو إلى المشفر" }
    }

    fun release() {
        runCatching { EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT) }
        runCatching { GLES20.glDeleteTextures(1, intArrayOf(textureId), 0) }
        runCatching { GLES20.glDeleteProgram(program) }
        bitmap.recycle()
        runCatching { EGL14.eglDestroySurface(display, eglSurface) }
        runCatching { inputSurface.release() }
        runCatching { EGL14.eglDestroyContext(display, eglContext) }
        runCatching { EGL14.eglTerminate(display) }
    }

    private fun buildArtwork(title: String): Bitmap {
        val image = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val background = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 1280f, 720f, intArrayOf(0xFF111A2A.toInt(), 0xFF030407.toInt(), 0xFF1A1D27.toInt()), null, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, 1280f, 720f, background)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD4AF37.toInt(); strokeWidth = 3f }
        canvas.drawLine(170f, 170f, 1110f, 170f, line)
        canvas.drawLine(170f, 550f, 1110f, 550f, line)
        val note = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5DEB3.toInt(); textSize = 118f; typeface = Typeface.create("sans-serif", Typeface.BOLD); textAlign = Paint.Align.CENTER }
        canvas.drawText("♫", 640f, 330f, note)
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFF5DF.toInt(); textSize = 54f; typeface = Typeface.create("sans-serif", Typeface.BOLD); textAlign = Paint.Align.CENTER }
        val fittingTitle = fitText(title.ifBlank { "نغم الأفضل" }, titlePaint, 1020f)
        canvas.drawText(fittingTitle, 640f, 430f, titlePaint)
        val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFCBD5E1.toInt(); textSize = 24f; letterSpacing = 4f; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
        canvas.drawText("NAGHAM BEST  ·  HD AUDIO", 640f, 490f, sub)
        return image
    }

    private fun fitText(value: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(value) <= maxWidth) return value
        var end = value.length
        while (end > 1 && paint.measureText(value.substring(0, end) + "…") > maxWidth) end--
        return value.substring(0, end) + "…"
    }

    private fun createProgram(vertex: String, fragment: String): Int {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, vertex)
        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragment)
        val linked = GLES20.glCreateProgram()
        GLES20.glAttachShader(linked, vertexShader)
        GLES20.glAttachShader(linked, fragmentShader)
        GLES20.glLinkProgram(linked)
        val status = IntArray(1)
        GLES20.glGetProgramiv(linked, GLES20.GL_LINK_STATUS, status, 0)
        check(status[0] == GLES20.GL_TRUE) { "تعذر ربط برنامج رسم الفيديو: ${GLES20.glGetProgramInfoLog(linked)}" }
        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)
        return linked
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        check(status[0] == GLES20.GL_TRUE) { "تعذر إعداد رسم الفيديو: ${GLES20.glGetShaderInfoLog(shader)}" }
        return shader
    }

    companion object {
        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() { gl_Position = aPosition; vTexCoord = aTexCoord; }
        """
        private const val FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uTexture;
            void main() { gl_FragColor = texture2D(uTexture, vTexCoord); }
        """
    }
}
