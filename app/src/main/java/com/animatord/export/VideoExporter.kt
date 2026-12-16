package com.animatord.export

import android.content.Context
import android.graphics.Canvas
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.util.Base64
import android.os.SystemClock
import com.animatord.data.AnimationProject
import com.animatord.data.DrawObject
import com.animatord.data.DrawingTool
import com.animatord.animation.interpolateObjects
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

object VideoExporter {
    fun exportMp4(context: Context, project: AnimationProject, uri: Uri) {
        require(project.frames.isNotEmpty()) { "В проекте нет кадров" }
        val width = project.width.coerceAtLeast(2).let { if (it % 2 == 0) it else it - 1 }
        val height = project.height.coerceAtLeast(2).let { if (it % 2 == 0) it else it - 1 }
        val descriptor = context.contentResolver.openFileDescriptor(uri, "w")
            ?: error("Не удалось открыть файл для записи")

        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var inputSurface: android.view.Surface? = null
        var muxerStarted = false
        var trackIndex = -1
        val bufferInfo = MediaCodec.BufferInfo()

        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder = codec
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            inputSurface = surface
            val outputMuxer = MediaMuxer(descriptor.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = outputMuxer
            codec.start()

            project.frames.forEachIndexed { frameIndex, frame ->
                val nextFrame = project.frames[(frameIndex + 1) % project.frames.size]
                val repeats = (frame.durationMs.coerceIn(50, 86_400_000) / 33.33f).toInt().coerceAtLeast(1)
                repeat(repeats) { sample ->
                    val progress = sample.toFloat() / repeats.toFloat()
                    val frameObjects = if (nextFrame.smoothMotion) {
                        interpolateObjects(frame.objects, nextFrame.objects, progress)
                    } else {
                        frame.objects
                    }
                    val canvas = surface.lockCanvas(null)
                    try {
                        drawFrame(canvas, frameObjects, width, height)
                    } finally {
                        surface.unlockCanvasAndPost(canvas)
                    }
                    SystemClock.sleep(33)
                    val result = drainEncoder(codec, outputMuxer, bufferInfo, false, muxerStarted, trackIndex)
                    muxerStarted = result.first
                    trackIndex = result.second
                }
            }

            codec.signalEndOfInputStream()
            var finished = false
            var attempts = 0
            while (!finished && attempts < 500) {
                val result = drainEncoder(codec, outputMuxer, bufferInfo, true, muxerStarted, trackIndex)
                muxerStarted = result.first
                trackIndex = result.second
                finished = result.third
                attempts++
            }
            check(finished && muxerStarted) { "Не удалось завершить кодирование видео" }
        } finally {
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { inputSurface?.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { descriptor.close() }
        }
    }

    private fun drainEncoder(
        encoder: MediaCodec,
        muxer: MediaMuxer,
        info: MediaCodec.BufferInfo,
        endOfStream: Boolean,
        alreadyStarted: Boolean,
        existingTrack: Int
    ): Triple<Boolean, Int, Boolean> {
        var started = alreadyStarted
        var track = existingTrack
        var finished = false
        var attempts = 0

        while (attempts < if (endOfStream) 500 else 20) {
            attempts++
            when (val index = encoder.dequeueOutputBuffer(info, 10_000)) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) return Triple(started, track, finished)
                }
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    check(!started) { "Формат кодека изменился повторно" }
                    track = muxer.addTrack(encoder.outputFormat)
                    muxer.start()
                    started = true
                }
                else -> if (index >= 0) {
                    val encodedData: ByteBuffer? = encoder.getOutputBuffer(index)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && started && encodedData != null) {
                        encodedData.position(info.offset)
                        encodedData.limit(info.offset + info.size)
                        muxer.writeSampleData(track, encodedData, info)
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) finished = true
                    encoder.releaseOutputBuffer(index, false)
                    if (finished) return Triple(started, track, true)
                }
            }
        }
        return Triple(started, track, finished)
    }

    private fun drawFrame(canvas: Canvas, objects: List<DrawObject>, width: Int, height: Int) {
        canvas.drawColor(android.graphics.Color.WHITE)
        objects.forEach { obj -> drawObject(canvas, obj, width, height) }
    }

    private fun drawObject(canvas: Canvas, obj: DrawObject, width: Int, height: Int) {
        if (obj.tool == DrawingTool.FILL_REGION && obj.rasterPngBase64 != null) {
            runCatching {
                val bytes = Base64.decode(obj.rasterPngBase64, Base64.DEFAULT)
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bitmap != null) {
                    canvas.drawBitmap(bitmap, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), null)
                    bitmap.recycle()
                }
            }
            return
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (obj.tool == DrawingTool.ERASER) android.graphics.Color.WHITE else obj.color
            strokeWidth = max(1f, obj.strokeWidth * min(width, height))
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            style = if (obj.filled) Paint.Style.FILL else Paint.Style.STROKE
        }
        val left = min(obj.left, obj.right) * width
        val top = min(obj.top, obj.bottom) * height
        val right = max(obj.left, obj.right) * width
        val bottom = max(obj.top, obj.bottom) * height

        when (obj.tool) {
            DrawingTool.BRUSH, DrawingTool.ERASER -> {
                if (obj.points.isEmpty()) return
                if (obj.points.size == 1) {
                    val point = obj.points.first()
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(point.x * width, point.y * height, paint.strokeWidth / 2f, paint)
                } else {
                    val path = Path().apply {
                        moveTo(obj.points.first().x * width, obj.points.first().y * height)
                        obj.points.drop(1).forEach { lineTo(it.x * width, it.y * height) }
                    }
                    paint.style = Paint.Style.STROKE
                    canvas.drawPath(path, paint)
                }
            }
            DrawingTool.RECTANGLE -> canvas.drawRect(RectF(left, top, right, bottom), paint)
            DrawingTool.OVAL -> canvas.drawOval(RectF(left, top, right, bottom), paint)
            DrawingTool.LINE -> {
                paint.style = Paint.Style.STROKE
                canvas.drawLine(obj.left * width, obj.top * height, obj.right * width, obj.bottom * height, paint)
            }
            DrawingTool.TEXT -> {
                paint.style = Paint.Style.FILL
                paint.textSize = obj.textSize * height
                canvas.drawText(obj.text, obj.left * width, obj.top * height + paint.textSize, paint)
            }
            else -> Unit
        }
    }
}
