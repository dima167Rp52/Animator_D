package com.animatord.data

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class DrawingTool {
    BRUSH, ERASER, RECTANGLE, OVAL, LINE, FILL, FILL_REGION,
    EYEDROPPER, SELECT, MOVE, TEXT
}

@Serializable
data class NormalizedPoint(val x: Float, val y: Float)

@Serializable
data class DrawObject(
    val id: String = UUID.randomUUID().toString(),
    val tool: DrawingTool = DrawingTool.BRUSH,
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
    val color: Int = 0xFF202124.toInt(),
    val strokeWidth: Float = 0.008f,
    val filled: Boolean = false,
    val points: List<NormalizedPoint> = emptyList(),
    val text: String = "",
    val textSize: Float = 0.045f,
    val rasterPngBase64: String? = null,
    val groupId: String? = null
)

@Serializable
data class AnimationFrame(
    val id: String = UUID.randomUUID().toString(),
    val durationMs: Int = 500,
    val smoothMotion: Boolean = false,
    val objects: List<DrawObject> = emptyList()
)

@Serializable
data class AnimationProject(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val width: Int = 720,
    val height: Int = 1280,
    val frames: List<AnimationFrame> = listOf(AnimationFrame()),
    val modifiedAt: Long = System.currentTimeMillis(),
    val formatVersion: Int = 2
)
