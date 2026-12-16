package com.animatord.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import com.animatord.data.DrawObject
import com.animatord.data.DrawingTool
import com.animatord.data.NormalizedPoint
import kotlin.math.max
import kotlin.math.min

@Composable
fun DrawingCanvas(
    objects: List<DrawObject>,
    selectedIds: Set<String>,
    tool: DrawingTool,
    color: Int,
    brushSize: Float,
    enabled: Boolean,
    onObjectsChanged: (List<DrawObject>) -> Unit,
    onSelectionChanged: (Set<String>) -> Unit,
    onColorPicked: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var preview by remember { mutableStateOf<DrawObject?>(null) }

    val latestObjects by rememberUpdatedState(objects)
    val latestSelected by rememberUpdatedState(selectedIds)
    val latestOnObjectsChanged by rememberUpdatedState(onObjectsChanged)
    val latestOnSelectionChanged by rememberUpdatedState(onSelectionChanged)
    val latestOnColorPicked by rememberUpdatedState(onColorPicked)
    val latestColor by rememberUpdatedState(color)
    val latestBrushSize by rememberUpdatedState(brushSize)

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White)
            .pointerInput(tool, enabled) {
                if (enabled) {
                    detectTapGestures { position ->
                        val point = NormalizedPoint(
                            (position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                            (position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        )
                        val target = latestObjects.lastOrNull { contains(it, point) }
                        when (tool) {
                            DrawingTool.FILL -> if (target != null) {
                                latestOnObjectsChanged(latestObjects.map {
                                    if (it.id == target.id) it.copy(filled = true, color = latestColor) else it
                                })
                            }
                            DrawingTool.EYEDROPPER -> target?.let { latestOnColorPicked(it.color) }
                            DrawingTool.SELECT, DrawingTool.MOVE -> {
                                latestOnSelectionChanged(if (target == null) emptySet() else setOf(target.id))
                            }
                            else -> Unit
                        }
                    }
                }
            }
            .pointerInput(tool, enabled) {
                if (enabled) {
                    var start = NormalizedPoint(0f, 0f)
                    var dragIds = emptySet<String>()
                    detectDragGestures(
                        onDragStart = { position ->
                            start = NormalizedPoint(
                                (position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                (position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            )
                            val topObject = latestObjects.lastOrNull { contains(it, start) }
                            dragIds = when (tool) {
                                DrawingTool.MOVE -> {
                                    if (latestSelected.isNotEmpty()) latestSelected
                                    else if (topObject != null) setOf(topObject.id) else emptySet()
                                }
                                else -> emptySet()
                            }
                            if (tool == DrawingTool.MOVE && dragIds.isNotEmpty()) {
                                latestOnSelectionChanged(dragIds)
                            }
                            if (tool == DrawingTool.BRUSH || tool == DrawingTool.ERASER) {
                                preview = DrawObject(
                                    tool = tool,
                                    left = start.x,
                                    top = start.y,
                                    right = start.x,
                                    bottom = start.y,
                                    color = if (tool == DrawingTool.ERASER) Color.White.toArgb() else latestColor,
                                    strokeWidth = latestBrushSize,
                                    points = listOf(start)
                                )
                            }
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val current = NormalizedPoint(
                                (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                (change.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            )
                            when (tool) {
                                DrawingTool.BRUSH, DrawingTool.ERASER -> {
                                    preview = preview?.let { old ->
                                        val points = old.points + current
                                        old.copy(
                                            points = points,
                                            left = points.minOf { it.x },
                                            top = points.minOf { it.y },
                                            right = points.maxOf { it.x },
                                            bottom = points.maxOf { it.y }
                                        )
                                    }
                                }
                                DrawingTool.RECTANGLE, DrawingTool.OVAL, DrawingTool.LINE -> {
                                    preview = shapeObject(tool, start, current, latestColor, latestBrushSize)
                                }
                                DrawingTool.SELECT -> {
                                    preview = shapeObject(DrawingTool.RECTANGLE, start, current, 0xFF4A70D8.toInt(), 0.002f)
                                }
                                DrawingTool.MOVE -> {
                                    val dx = dragAmount.x / size.width.coerceAtLeast(1)
                                    val dy = dragAmount.y / size.height.coerceAtLeast(1)
                                    if (dragIds.isNotEmpty()) {
                                        latestOnObjectsChanged(latestObjects.map { obj ->
                                            if (obj.id in dragIds) moveObject(obj, dx, dy) else obj
                                        })
                                    }
                                }
                                else -> Unit
                            }
                        },
                        onDragEnd = {
                            val finished = preview
                            when (tool) {
                                DrawingTool.BRUSH, DrawingTool.ERASER,
                                DrawingTool.RECTANGLE, DrawingTool.OVAL, DrawingTool.LINE -> {
                                    if (finished != null) latestOnObjectsChanged(latestObjects + finished)
                                }
                                DrawingTool.SELECT -> {
                                    if (finished != null) {
                                        val selection = latestObjects.filter { intersects(it, finished) }.map { it.id }.toSet()
                                        latestOnSelectionChanged(selection)
                                    }
                                }
                                else -> Unit
                            }
                            preview = null
                        },
                        onDragCancel = { preview = null }
                    )
                }
            }
    ) {
        drawRect(Color.White)
        val all = latestObjects + listOfNotNull(preview)
        all.forEach { obj -> drawObject(obj) }
        latestObjects.filter { it.id in latestSelected }.forEach { obj ->
            val l = obj.left * size.width
            val t = obj.top * size.height
            val r = obj.right * size.width
            val b = obj.bottom * size.height
            drawRect(
                color = Color(0xFF4A70D8),
                topLeft = Offset(min(l, r), min(t, b)),
                size = androidx.compose.ui.geometry.Size(max(2f, kotlin.math.abs(r - l)), max(2f, kotlin.math.abs(b - t))),
                style = Stroke(width = 2.dp.toPx())
            )
        }
    }
}

private fun shapeObject(
    tool: DrawingTool,
    a: NormalizedPoint,
    b: NormalizedPoint,
    color: Int,
    stroke: Float
) = DrawObject(
    tool = tool,
    left = min(a.x, b.x),
    top = min(a.y, b.y),
    right = max(a.x, b.x),
    bottom = max(a.y, b.y),
    color = color,
    strokeWidth = stroke
)

private fun contains(obj: DrawObject, point: NormalizedPoint): Boolean {
    val l = min(obj.left, obj.right)
    val r = max(obj.left, obj.right)
    val t = min(obj.top, obj.bottom)
    val b = max(obj.top, obj.bottom)
    val pad = max(obj.strokeWidth, 0.012f)
    return point.x >= l - pad && point.x <= r + pad &&
        point.y >= t - pad && point.y <= b + pad
}

private fun intersects(a: DrawObject, b: DrawObject): Boolean {
    return min(a.left, a.right) <= max(b.left, b.right) &&
        max(a.left, a.right) >= min(b.left, b.right) &&
        min(a.top, a.bottom) <= max(b.top, b.bottom) &&
        max(a.top, a.bottom) >= min(b.top, b.bottom)
}

private fun moveObject(obj: DrawObject, dx: Float, dy: Float): DrawObject =
    obj.copy(
        left = (obj.left + dx).coerceIn(-1f, 2f),
        right = (obj.right + dx).coerceIn(-1f, 2f),
        top = (obj.top + dy).coerceIn(-1f, 2f),
        bottom = (obj.bottom + dy).coerceIn(-1f, 2f),
        points = obj.points.map {
            NormalizedPoint((it.x + dx).coerceIn(-1f, 2f), (it.y + dy).coerceIn(-1f, 2f))
        }
    )

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawObject(obj: DrawObject) {
    val stroke = max(1f, obj.strokeWidth * size.minDimension)
    val paintColor = if (obj.tool == DrawingTool.ERASER) Color.White else Color(obj.color)
    val l = min(obj.left, obj.right) * size.width
    val t = min(obj.top, obj.bottom) * size.height
    val r = max(obj.left, obj.right) * size.width
    val b = max(obj.top, obj.bottom) * size.height
    val topLeft = Offset(l, t)
    val objectSize = androidx.compose.ui.geometry.Size(max(1f, r - l), max(1f, b - t))

    when (obj.tool) {
        DrawingTool.BRUSH, DrawingTool.ERASER -> {
            if (obj.points.isEmpty()) return
            if (obj.points.size == 1) {
                val p = obj.points.first()
                drawCircle(paintColor, stroke / 2f, Offset(p.x * size.width, p.y * size.height))
            } else {
                val path = Path().apply {
                    moveTo(obj.points.first().x * size.width, obj.points.first().y * size.height)
                    obj.points.drop(1).forEach { lineTo(it.x * size.width, it.y * size.height) }
                }
                drawPath(path, paintColor, style = Stroke(width = stroke, cap = StrokeCap.Round))
            }
        }
        DrawingTool.RECTANGLE -> drawRect(
            paintColor, topLeft, objectSize,
            style = if (obj.filled) androidx.compose.ui.graphics.drawscope.Fill else Stroke(stroke)
        )
        DrawingTool.OVAL -> drawOval(
            paintColor, topLeft, objectSize,
            style = if (obj.filled) androidx.compose.ui.graphics.drawscope.Fill else Stroke(stroke)
        )
        DrawingTool.LINE -> drawLine(
            paintColor,
            Offset(obj.left * size.width, obj.top * size.height),
            Offset(obj.right * size.width, obj.bottom * size.height),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        else -> Unit
    }
}

private fun Color.toArgb(): Int = android.graphics.Color.argb(
    (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt()
)
