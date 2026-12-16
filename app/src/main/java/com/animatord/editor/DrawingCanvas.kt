package com.animatord.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint as AndroidPaint
import android.graphics.RectF
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.animatord.data.DrawObject
import com.animatord.data.DrawingTool
import com.animatord.data.NormalizedPoint
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@Composable
fun DrawingCanvas(
    objects: List<DrawObject>,
    selectedIds: Set<String>,
    tool: DrawingTool,
    color: Int,
    brushSize: Float,
    enabled: Boolean,
    zoom: Float,
    panOffset: Offset,
    onZoomChange: (Float) -> Unit,
    onPanChange: (Offset) -> Unit,
    onBeforeObjectsChanged: () -> Unit,
    onObjectsChanged: (List<DrawObject>) -> Unit,
    onSelectionChanged: (Set<String>) -> Unit,
    onColorPicked: (Int) -> Unit,
    onTextRequested: (NormalizedPoint) -> Unit,
    modifier: Modifier = Modifier
) {
    var preview by remember { mutableStateOf<DrawObject?>(null) }

    val latestObjects by rememberUpdatedState(objects)
    val latestSelected by rememberUpdatedState(selectedIds)
    val latestOnBeforeObjectsChanged by rememberUpdatedState(onBeforeObjectsChanged)
    val latestOnObjectsChanged by rememberUpdatedState(onObjectsChanged)
    val latestOnSelectionChanged by rememberUpdatedState(onSelectionChanged)
    val latestOnColorPicked by rememberUpdatedState(onColorPicked)
    val latestOnTextRequested by rememberUpdatedState(onTextRequested)
    val latestColor by rememberUpdatedState(color)
    val latestBrushSize by rememberUpdatedState(brushSize)
    val latestZoom by rememberUpdatedState(zoom)
    val latestPanOffset by rememberUpdatedState(panOffset)
    val latestOnZoomChange by rememberUpdatedState(onZoomChange)
    val latestOnPanChange by rememberUpdatedState(onPanChange)

    val rasterImages = remember(objects) {
        objects.mapNotNull { obj ->
            val encoded = obj.rasterPngBase64 ?: return@mapNotNull null
            runCatching {
                val bytes = Base64.decode(encoded, Base64.DEFAULT)
                obj.id to BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()?.second?.let { image -> obj.id to image }
        }.toMap()
    }

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White)
            .pointerInput(enabled) {
                if (enabled) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                val a = pressed[0]
                                val b = pressed[1]
                                val previousDistance = distance(a.previousPosition, b.previousPosition)
                                val currentDistance = distance(a.position, b.position)
                                if (previousDistance > 1f && currentDistance > 1f) {
                                    latestOnZoomChange(
                                        (latestZoom * currentDistance / previousDistance).coerceIn(0.5f, 4f)
                                    )
                                }
                                val panX = ((a.position.x - a.previousPosition.x) +
                                    (b.position.x - b.previousPosition.x)) / 2f
                                val panY = ((a.position.y - a.previousPosition.y) +
                                    (b.position.y - b.previousPosition.y)) / 2f
                                if (panX != 0f || panY != 0f) {
                                    latestOnPanChange(
                                        Offset(
                                            (latestPanOffset.x + panX).coerceIn(-size.width * 2f, size.width * 2f),
                                            (latestPanOffset.y + panY).coerceIn(-size.height * 2f, size.height * 2f)
                                        )
                                    )
                                }
                                pressed.forEach { it.consume() }
                            }
                        }
                    }
                }
            }
            .pointerInput(tool, enabled) {
                if (enabled) {
                    detectTapGestures { position ->
                        val point = canvasPoint(position, size.width, size.height, latestZoom, latestPanOffset)
                        val target = latestObjects.lastOrNull {
                            it.tool != DrawingTool.FILL_REGION && contains(it, point)
                        }
                        when (tool) {
                            DrawingTool.FILL -> {
                                val fill = createFloodFillLayer(
                                    latestObjects, point, latestColor,
                                    size.width.toInt().coerceAtLeast(1),
                                    size.height.toInt().coerceAtLeast(1)
                                )
                                if (fill != null) {
                                    latestOnBeforeObjectsChanged()
                                    latestOnObjectsChanged(latestObjects + fill)
                                }
                            }
                            DrawingTool.EYEDROPPER -> target?.let { latestOnColorPicked(it.color) }
                            DrawingTool.SELECT, DrawingTool.MOVE -> {
                                latestOnSelectionChanged(if (target == null) emptySet() else setOf(target.id))
                            }
                            DrawingTool.TEXT -> latestOnTextRequested(point)
                            else -> Unit
                        }
                    }
                }
            }
            .pointerInput(tool, enabled) {
                if (enabled) {
                    var start = NormalizedPoint(0f, 0f)
                    var dragIds = emptySet<String>()
                    var undoCheckpointSaved = false
                    detectDragGestures(
                        onDragStart = { position ->
                            undoCheckpointSaved = false
                            start = canvasPoint(position, size.width, size.height, latestZoom, latestPanOffset)
                            val topObject = latestObjects.lastOrNull {
                                it.tool != DrawingTool.FILL_REGION && contains(it, start)
                            }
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
                            if (!undoCheckpointSaved &&
                                (tool == DrawingTool.BRUSH || tool == DrawingTool.ERASER ||
                                    tool == DrawingTool.RECTANGLE || tool == DrawingTool.OVAL ||
                                    tool == DrawingTool.LINE || (tool == DrawingTool.MOVE && dragIds.isNotEmpty()))
                            ) {
                                latestOnBeforeObjectsChanged()
                                undoCheckpointSaved = true
                            }
                            change.consume()
                            val current = canvasPoint(change.position, size.width, size.height, latestZoom, latestPanOffset)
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
                                DrawingTool.MOVE -> {
                                    val dx = dragAmount.x / size.width.coerceAtLeast(1) / latestZoom
                                    val dy = dragAmount.y / size.height.coerceAtLeast(1) / latestZoom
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
                                else -> Unit
                            }
                            preview = null
                        },
                        onDragCancel = { preview = null }
                    )
                }
            }
    ) {
        withTransform({
            translate(panOffset.x, panOffset.y)
            scale(zoom, zoom, pivot = Offset(size.width / 2f, size.height / 2f))
        }) {
            drawRect(Color.White)
            val all = latestObjects + listOfNotNull(preview)
            all.forEach { obj ->
                val raster = rasterImages[obj.id]
                if (raster != null) {
                    drawImage(raster, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
                } else {
                    drawObject(obj)
                }
            }
            latestObjects.filter { it.id in latestSelected }.forEach { obj ->
                val l = obj.left * size.width
                val t = obj.top * size.height
                val r = obj.right * size.width
                val b = obj.bottom * size.height
                drawRect(
                    color = Color(0xFF4A70D8),
                    topLeft = Offset(min(l, r), min(t, b)),
                    size = androidx.compose.ui.geometry.Size(max(2f, abs(r - l)), max(2f, abs(b - t))),
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        }
    }
}

private fun canvasPoint(position: Offset, width: Int, height: Int, zoom: Float, pan: Offset): NormalizedPoint {
    val safeWidth = width.coerceAtLeast(1).toFloat()
    val safeHeight = height.coerceAtLeast(1).toFloat()
    val safeZoom = zoom.coerceAtLeast(0.01f)
    val x = ((position.x - pan.x - safeWidth / 2f) / safeZoom + safeWidth / 2f) / safeWidth
    val y = ((position.y - pan.y - safeHeight / 2f) / safeZoom + safeHeight / 2f) / safeHeight
    return NormalizedPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
}

private fun distance(a: Offset, b: Offset): Float {
    val dx = a.x - b.x
    val dy = a.y - b.y
    return sqrt(dx * dx + dy * dy)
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

private fun DrawScope.drawObject(obj: DrawObject) {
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
        DrawingTool.TEXT -> drawIntoCanvas { canvas ->
            val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = obj.color
                textSize = obj.textSize * size.height
                typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
            }
            canvas.nativeCanvas.drawText(obj.text, obj.left * size.width, obj.top * size.height + paint.textSize, paint)
        }
        else -> Unit
    }
}

private fun createFloodFillLayer(
    objects: List<DrawObject>,
    point: NormalizedPoint,
    fillColor: Int,
    viewWidth: Int,
    viewHeight: Int
): DrawObject? {
    val downScale = min(1f, 720f / max(viewWidth, viewHeight).toFloat())
    val width = (viewWidth * downScale).toInt().coerceAtLeast(1)
    val height = (viewHeight * downScale).toInt().coerceAtLeast(1)
    val total = width * height
    val source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val sourceCanvas = android.graphics.Canvas(source)
    sourceCanvas.drawColor(android.graphics.Color.WHITE)
    objects.forEach { obj -> drawObjectToBitmap(sourceCanvas, obj, width, height) }

    val pixels = IntArray(total)
    source.getPixels(pixels, 0, width, 0, 0, width, height)
    val seedX = (point.x * width).toInt().coerceIn(0, width - 1)
    val seedY = (point.y * height).toInt().coerceIn(0, height - 1)
    val seed = seedY * width + seedX
    val targetColor = pixels[seed]
    if (colorDistance(targetColor, fillColor) < 5) {
        source.recycle()
        return null
    }

    val visited = BooleanArray(total)
    val queue = IntArray(total)
    var head = 0
    var tail = 0
    if (matchesColor(pixels[seed], targetColor)) {
        queue[tail++] = seed
        visited[seed] = true
    }
    val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val fillPixels = IntArray(total)
    while (head < tail) {
        val index = queue[head++]
        fillPixels[index] = fillColor
        val x = index % width
        val y = index / width

        fun add(neighbor: Int) {
            if (!visited[neighbor] && matchesColor(pixels[neighbor], targetColor)) {
                visited[neighbor] = true
                queue[tail++] = neighbor
            }
        }
        if (x > 0) add(index - 1)
        if (x + 1 < width) add(index + 1)
        if (y > 0) add(index - width)
        if (y + 1 < height) add(index + width)
    }
    output.setPixels(fillPixels, 0, width, 0, 0, width, height)
    source.recycle()

    val bytes = ByteArrayOutputStream()
    output.compress(Bitmap.CompressFormat.PNG, 100, bytes)
    output.recycle()
    val encoded = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
    if (tail == 0) return null
    return DrawObject(
        tool = DrawingTool.FILL_REGION,
        left = 0f,
        top = 0f,
        right = 1f,
        bottom = 1f,
        color = fillColor,
        filled = true,
        rasterPngBase64 = encoded
    )
}

private fun matchesColor(a: Int, b: Int): Boolean = colorDistance(a, b) <= 28

private fun colorDistance(a: Int, b: Int): Int {
    val dr = android.graphics.Color.red(a) - android.graphics.Color.red(b)
    val dg = android.graphics.Color.green(a) - android.graphics.Color.green(b)
    val db = android.graphics.Color.blue(a) - android.graphics.Color.blue(b)
    val da = android.graphics.Color.alpha(a) - android.graphics.Color.alpha(b)
    return dr * dr + dg * dg + db * db + da * da
}

private fun drawObjectToBitmap(canvas: android.graphics.Canvas, obj: DrawObject, width: Int, height: Int) {
    obj.rasterPngBase64?.let { encoded ->
        runCatching {
            val data = Base64.decode(encoded, Base64.DEFAULT)
            val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size)
            if (bitmap != null) {
                canvas.drawBitmap(bitmap, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), null)
                bitmap.recycle()
            }
        }
        return
    }
    val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = if (obj.tool == DrawingTool.ERASER) android.graphics.Color.WHITE else obj.color
        strokeWidth = max(1f, obj.strokeWidth * min(width, height))
        strokeCap = AndroidPaint.Cap.ROUND
        strokeJoin = AndroidPaint.Join.ROUND
        style = if (obj.filled) AndroidPaint.Style.FILL else AndroidPaint.Style.STROKE
    }
    val left = min(obj.left, obj.right) * width
    val top = min(obj.top, obj.bottom) * height
    val right = max(obj.left, obj.right) * width
    val bottom = max(obj.top, obj.bottom) * height
    when (obj.tool) {
        DrawingTool.BRUSH, DrawingTool.ERASER -> {
            if (obj.points.size == 1) {
                val p = obj.points.first()
                paint.style = AndroidPaint.Style.FILL
                canvas.drawCircle(p.x * width, p.y * height, paint.strokeWidth / 2f, paint)
            } else if (obj.points.size > 1) {
                val path = android.graphics.Path().apply {
                    moveTo(obj.points.first().x * width, obj.points.first().y * height)
                    obj.points.drop(1).forEach { lineTo(it.x * width, it.y * height) }
                }
                paint.style = AndroidPaint.Style.STROKE
                canvas.drawPath(path, paint)
            }
        }
        DrawingTool.RECTANGLE -> canvas.drawRect(RectF(left, top, right, bottom), paint)
        DrawingTool.OVAL -> canvas.drawOval(RectF(left, top, right, bottom), paint)
        DrawingTool.LINE -> {
            paint.style = AndroidPaint.Style.STROKE
            canvas.drawLine(obj.left * width, obj.top * height, obj.right * width, obj.bottom * height, paint)
        }
        DrawingTool.TEXT -> {
            paint.style = AndroidPaint.Style.FILL
            paint.textSize = obj.textSize * height
            canvas.drawText(obj.text, obj.left * width, obj.top * height + paint.textSize, paint)
        }
        else -> Unit
    }
}

private fun Color.toArgb(): Int = android.graphics.Color.argb(
    (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt()
)
