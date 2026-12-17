package com.animatord.ui

import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.animatord.animation.interpolateObjects
import com.animatord.data.AnimationFrame
import com.animatord.data.AnimationProject
import com.animatord.data.DrawObject
import com.animatord.data.DrawingTool
import com.animatord.data.NormalizedPoint
import com.animatord.data.ProjectRepository
import com.animatord.editor.DrawingCanvas
import com.animatord.export.VideoExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private data class UndoEntry(val frameId: String, val objects: List<DrawObject>)

private val durationUnits = listOf(
    "мс" to 1L,
    "сек" to 1_000L,
    "мин" to 60_000L,
    "ч" to 3_600_000L
)

private fun formatDuration(ms: Int, factor: Long): String {
    val value = ms.toDouble() / factor.toDouble()
    return if (value % 1.0 == 0.0) value.toLong().toString()
    else String.format(java.util.Locale.US, "%.3f", value).trimEnd('0').trimEnd('.')
}

@Composable
fun AnimationEditorScreen(
    initialProject: AnimationProject,
    repository: ProjectRepository,
    onBack: (AnimationProject) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var document by remember(initialProject.id) { mutableStateOf(initialProject) }
    val latestDocument by rememberUpdatedState(document)
    var frameIndex by remember { mutableIntStateOf(0) }
    var activeTool by remember { mutableStateOf(DrawingTool.BRUSH) }
    var selectedColor by remember { mutableIntStateOf(0xFF202124.toInt()) }
    var brushSize by remember { mutableFloatStateOf(0.008f) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    var isPlaying by remember { mutableStateOf(false) }
    var playbackIndex by remember { mutableIntStateOf(0) }
    var playbackProgress by remember { mutableFloatStateOf(0f) }
    var isExporting by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameValue by remember { mutableStateOf(initialProject.name) }
    var showColorPicker by remember { mutableStateOf(false) }
    var showTextDialog by remember { mutableStateOf(false) }
    var textInput by remember { mutableStateOf("") }
    var textPosition by remember { mutableStateOf(NormalizedPoint(0.5f, 0.5f)) }
    var durationUnit by remember { mutableStateOf("мс") }
    var durationInput by remember { mutableStateOf(initialProject.frames.firstOrNull()?.durationMs?.toString() ?: "500") }
    var showDurationUnits by remember { mutableStateOf(false) }
    var canvasZoom by remember { mutableFloatStateOf(1f) }
    val undoHistory = remember(initialProject.id) { mutableStateListOf<UndoEntry>() }

    val currentFrame = document.frames.getOrNull(frameIndex) ?: document.frames.first()
    val selectedDurationFactor = durationUnits.first { it.first == durationUnit }.second
    val palette = listOf(
        0xFF202124.toInt(), 0xFFE53935.toInt(), 0xFFFF8A00.toInt(),
        0xFFFFD600.toInt(), 0xFF43A047.toInt(), 0xFF00A6A6.toInt(),
        0xFF1E88E5.toInt(), 0xFF673AB7.toInt(), 0xFFE91E63.toInt(),
        0xFFFFFFFF.toInt()
    )

    fun changeDocument(updated: AnimationProject) {
        document = updated.copy(modifiedAt = System.currentTimeMillis(), formatVersion = 2)
    }

    fun updateCurrentFrame(updated: AnimationFrame) {
        changeDocument(document.copy(
            frames = document.frames.mapIndexed { index, frame ->
                if (index == frameIndex) updated else frame
            }
        ))
    }

    fun changeObjects(objects: List<DrawObject>) {
        updateCurrentFrame(currentFrame.copy(objects = objects))
    }

    fun selectObjectsByColor() {
        val selectedObject = currentFrame.objects.firstOrNull { it.id in selectedIds } ?: return
        selectedIds = currentFrame.objects
            .filter { it.tool != DrawingTool.FILL_REGION && it.color == selectedObject.color }
            .map { it.id }
            .toSet()
    }

    fun groupSelectedObjects() {
        val selectedGroupIds = currentFrame.objects
            .filter { it.id in selectedIds }
            .mapNotNull { it.groupId }
            .toSet()
        val idsToGroup = selectedIds + currentFrame.objects
            .filter { it.groupId != null && it.groupId in selectedGroupIds }
            .map { it.id }
        if (idsToGroup.size < 2) return

        saveUndoCheckpoint()
        val newGroupId = java.util.UUID.randomUUID().toString()
        changeObjects(currentFrame.objects.map { obj ->
            if (obj.id in idsToGroup) obj.copy(groupId = newGroupId) else obj
        })
        selectedIds = idsToGroup
    }

    fun ungroupSelectedObjects() {
        val selectedGroupIds = currentFrame.objects
            .filter { it.id in selectedIds }
            .mapNotNull { it.groupId }
            .toSet()
        val idsToUngroup = selectedIds + currentFrame.objects
            .filter { it.groupId != null && it.groupId in selectedGroupIds }
            .map { it.id }
        if (selectedGroupIds.isEmpty()) return

        saveUndoCheckpoint()
        changeObjects(currentFrame.objects.map { obj ->
            if (obj.id in idsToUngroup) obj.copy(groupId = null) else obj
        })
        selectedIds = idsToUngroup
    }

    fun saveUndoCheckpoint() {
        val snapshot = UndoEntry(currentFrame.id, currentFrame.objects)
        val last = undoHistory.lastOrNull()
        if (last?.frameId != snapshot.frameId || last.objects != snapshot.objects) {
            undoHistory.add(snapshot)
            if (undoHistory.size > 50) undoHistory.removeAt(0)
        }
    }

    fun undoLastAction() {
        if (undoHistory.isEmpty()) return
        val snapshot = undoHistory.removeAt(undoHistory.lastIndex)
        val targetIndex = document.frames.indexOfFirst { it.id == snapshot.frameId }
        if (targetIndex >= 0) {
            val restoredFrames = document.frames.toMutableList()
            restoredFrames[targetIndex] = restoredFrames[targetIndex].copy(objects = snapshot.objects)
            changeDocument(document.copy(frames = restoredFrames))
            if (targetIndex == frameIndex) selectedIds = emptySet()
        }
    }

    fun saveDurationFromInput(value: String) {
        durationInput = value
        val parsed = value.replace(',', '.').toDoubleOrNull() ?: return
        val millis = (parsed * selectedDurationFactor).roundToInt().coerceIn(50, 86_400_000)
        updateCurrentFrame(currentFrame.copy(durationMs = millis))
    }

    val videoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("video/mp4")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isExporting = true
                runCatching {
                    withContext(Dispatchers.IO) {
                        VideoExporter.exportMp4(context, latestDocument, uri)
                    }
                }.onSuccess {
                    Toast.makeText(context, "Видео MP4 сохранено", Toast.LENGTH_LONG).show()
                }.onFailure {
                    Toast.makeText(context, "Ошибка экспорта: ${it.localizedMessage}", Toast.LENGTH_LONG).show()
                }
                isExporting = false
            }
        }
    }

    val projectLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) { repository.exportProject(latestDocument, uri) }
                }.onSuccess {
                    Toast.makeText(context, "Файл проекта сохранён", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(context, "Не удалось сохранить проект", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    BackHandler {
        isPlaying = false
        onBack(latestDocument)
    }

    LaunchedEffect(document.id) {
        while (true) {
            delay(10_000)
            val snapshot = latestDocument
            withContext(Dispatchers.IO) { repository.save(snapshot) }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val snapshot = latestDocument
            scope.launch(Dispatchers.IO) { repository.save(snapshot) }
        }
    }

    LaunchedEffect(frameIndex) {
        val frame = latestDocument.frames.getOrNull(frameIndex) ?: return@LaunchedEffect
        durationInput = formatDuration(frame.durationMs, selectedDurationFactor)
    }

    LaunchedEffect(isPlaying, document.frames.size) {
        if (isPlaying && document.frames.size > 1) {
            playbackIndex = frameIndex.coerceIn(0, document.frames.lastIndex)
            playbackProgress = 0f
            while (isPlaying) {
                val frames = latestDocument.frames
                if (frames.size < 2) break
                val fromIndex = playbackIndex.coerceIn(0, frames.lastIndex)
                val toIndex = (fromIndex + 1) % frames.size
                val duration = frames[fromIndex].durationMs.coerceIn(50, 86_400_000)
                val startTime = SystemClock.elapsedRealtime()
                while (isPlaying) {
                    val elapsed = SystemClock.elapsedRealtime() - startTime
                    playbackProgress = (elapsed.toFloat() / duration).coerceIn(0f, 1f)
                    if (elapsed >= duration) break
                    delay(16)
                }
                if (!isPlaying) break
                playbackIndex = toIndex
                playbackProgress = 0f
            }
        } else {
            playbackProgress = 0f
        }
    }

    val previewObjects = remember(isPlaying, document.frames, playbackIndex, playbackProgress, frameIndex) {
        if (isPlaying && document.frames.size > 1) {
            val from = document.frames[playbackIndex.coerceIn(0, document.frames.lastIndex)]
            val toIndex = (playbackIndex + 1) % document.frames.size
            val to = document.frames[toIndex]
            if (to.smoothMotion) interpolateObjects(from.objects, to.objects, playbackProgress)
            else from.objects
        } else currentFrame.objects
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF5F7FC))
            .padding(horizontal = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(54.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = {
                isPlaying = false
                onBack(latestDocument)
            }) { Text("‹ Назад") }
            TextButton(
                onClick = {
                    renameValue = document.name
                    showRenameDialog = true
                },
                modifier = Modifier.weight(1f)
            ) { Text(document.name, maxLines = 1, fontWeight = FontWeight.SemiBold) }
            Button(
                onClick = { videoLauncher.launch("${document.name}.mp4") },
                enabled = !isExporting
            ) {
                Text(if (isExporting) "Экспорт…" else "Экспорт MP4")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = {
                    if (document.frames.size > 1) {
                        if (!isPlaying) playbackIndex = frameIndex
                        isPlaying = !isPlaying
                    }
                },
                enabled = document.frames.size > 1,
                modifier = Modifier.weight(1f)
            ) { Text(if (isPlaying) "Ⅱ Стоп" else "▶ Просмотр") }
            OutlinedButton(
                onClick = { projectLauncher.launch("${document.name}.animd") },
                modifier = Modifier.weight(1f)
            ) { Text("Проект") }
        }

        Spacer(Modifier.height(5.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = ::undoLastAction, enabled = undoHistory.isNotEmpty()) {
                Text("↶ Назад")
            }
            Spacer(Modifier.weight(1f))
            Text("Масштаб холста", style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { canvasZoom = (canvasZoom / 1.2f).coerceAtLeast(0.5f) }) { Text("−") }
            Text("${(canvasZoom * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
            TextButton(onClick = { canvasZoom = (canvasZoom * 1.2f).coerceAtMost(4f) }) { Text("+") }
        }

        DrawingCanvas(
            objects = previewObjects,
            selectedIds = if (isPlaying) emptySet() else selectedIds,
            tool = activeTool,
            color = selectedColor,
            brushSize = brushSize,
            enabled = !isPlaying,
            zoom = canvasZoom,
            onBeforeObjectsChanged = ::saveUndoCheckpoint,
            onObjectsChanged = ::changeObjects,
            onSelectionChanged = { selectedIds = it },
            onColorPicked = { selectedColor = it },
            onTextRequested = { point ->
                textPosition = point
                textInput = ""
                showTextDialog = true
            },
            modifier = Modifier.fillMaxWidth().weight(1f)
        )
        Spacer(Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 280.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text("Инструменты", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(vertical = 6.dp)
            ) {
                val tools = listOf(
                    DrawingTool.BRUSH to "Кисть",
                    DrawingTool.ERASER to "Ластик",
                    DrawingTool.RECTANGLE to "Квадрат",
                    DrawingTool.OVAL to "Овал",
                    DrawingTool.LINE to "Линия",
                    DrawingTool.FILL to "Заливка",
                    DrawingTool.EYEDROPPER to "Пипетка",
                    DrawingTool.SELECT to "Выбор",
                    DrawingTool.MOVE to "Двигать",
                    DrawingTool.TEXT to "Текст"
                )
                itemsIndexed(tools) { _, entry ->
                    FilterChip(
                        selected = activeTool == entry.first,
                        onClick = {
                            activeTool = entry.first
                            if (entry.first != DrawingTool.MOVE && entry.first != DrawingTool.SELECT) {
                                selectedIds = emptySet()
                            }
                        },
                        label = { Text(entry.second) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    enabled = selectedIds.isNotEmpty(),
                    onClick = ::selectObjectsByColor,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) { Text("По цвету") }
                Button(
                    enabled = selectedIds.size >= 2,
                    onClick = ::groupSelectedObjects,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) { Text("Склеить") }
                OutlinedButton(
                    enabled = currentFrame.objects.any { it.id in selectedIds && it.groupId != null },
                    onClick = ::ungroupSelectedObjects,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) { Text("Разъединить") }
                TextButton(
                    enabled = selectedIds.isNotEmpty(),
                    onClick = { selectedIds = emptySet() }
                ) { Text("Снять") }
            }
            Text(
                "Выбрано: ${selectedIds.size}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Цвет", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.width(8.dp))
                Row(
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    palette.forEach { swatch ->
                        Surface(
                            modifier = Modifier.size(24.dp),
                            shape = RoundedCornerShape(50),
                            color = Color(swatch),
                            border = BorderStroke(
                                if (selectedColor == swatch) 3.dp else 1.dp,
                                if (selectedColor == swatch) MaterialTheme.colorScheme.primary else Color(0xFFCCD2DE)
                            ),
                            onClick = { selectedColor = swatch }
                        ) {}
                    }
                }
                Spacer(Modifier.width(6.dp))
                OutlinedButton(onClick = { showColorPicker = true }) { Text("RGB") }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Размер кисти", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = brushSize,
                    onValueChange = { brushSize = it },
                    valueRange = 0.002f..0.05f,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                )
                Text("${(brushSize * 1000).toInt()}", style = MaterialTheme.typography.labelSmall)
            }

            HorizontalDivider(color = Color(0xFFDDE2EC))
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Кадры", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    val copyFrame = currentFrame.copy(id = java.util.UUID.randomUUID().toString())
                    changeDocument(document.copy(frames = document.frames + copyFrame))
                    frameIndex = document.frames.size
                    selectedIds = emptySet()
                }) { Text("+ Кадр") }
                TextButton(onClick = {
                    val copyFrame = currentFrame.copy(id = java.util.UUID.randomUUID().toString())
                    val updated = document.frames.toMutableList().apply { add(frameIndex + 1, copyFrame) }
                    changeDocument(document.copy(frames = updated))
                    frameIndex += 1
                    selectedIds = emptySet()
                }) { Text("Дублировать") }
                TextButton(
                    enabled = document.frames.size > 1,
                    onClick = {
                        val updated = document.frames.toMutableList().apply { removeAt(frameIndex) }
                        changeDocument(document.copy(frames = updated))
                        frameIndex = frameIndex.coerceAtMost(updated.lastIndex)
                        selectedIds = emptySet()
                    }
                ) { Text("Удалить") }
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 6.dp)
            ) {
                itemsIndexed(document.frames) { index, frame ->
                    Surface(
                        onClick = {
                            isPlaying = false
                            frameIndex = index
                            selectedIds = emptySet()
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = if (frameIndex == index) Color(0xFFDDE6FF) else Color.White,
                        border = BorderStroke(
                            if (frameIndex == index) 2.dp else 1.dp,
                            if (frameIndex == index) MaterialTheme.colorScheme.primary else Color(0xFFE0E4EC)
                        )
                    ) {
                        Column(
                            modifier = Modifier.width(68.dp).padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("${index + 1}", fontWeight = FontWeight.Bold)
                            Text("${frame.objects.size} слоёв", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            HorizontalDivider(color = Color(0xFFDDE2EC))
            Text("Время кадра", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = durationInput,
                    onValueChange = ::saveDurationFromInput,
                    modifier = Modifier.weight(1f),
                    label = { Text("Число") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                Box {
                    OutlinedButton(onClick = { showDurationUnits = true }) {
                        Text(durationUnit)
                    }
                    DropdownMenu(
                        expanded = showDurationUnits,
                        onDismissRequest = { showDurationUnits = false }
                    ) {
                        durationUnits.forEach { (label, factor) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = {
                                    durationUnit = label
                                    durationInput = formatDuration(currentFrame.durationMs, factor)
                                    showDurationUnits = false
                                }
                            )
                        }
                    }
                }
            }
            Text(
                "Итого: ${currentFrame.durationMs} мс · ${formatDuration(currentFrame.durationMs, 1_000)} сек",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Плавное движение из предыдущего кадра", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                Switch(
                    checked = currentFrame.smoothMotion,
                    onCheckedChange = { updateCurrentFrame(currentFrame.copy(smoothMotion = it)) }
                )
            }
            Spacer(Modifier.height(8.dp))
}
    }

    if (showColorPicker) {
        ColorPickerDialog(
            initialColor = selectedColor,
            onDismiss = { showColorPicker = false },
            onApply = { selectedColor = it }
        )
    }

    if (showTextDialog) {
        AlertDialog(
            onDismissRequest = { showTextDialog = false },
            title = { Text("Добавить текст") },
            text = {
                OutlinedTextField(
                    value = textInput,
                    onValueChange = { textInput = it },
                    label = { Text("Текст") },
                    placeholder = { Text("Напиши что-нибудь…") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val value = textInput.trim()
                    if (value.isNotEmpty()) {
                        saveUndoCheckpoint()
                        val textSize = 0.045f
                        val width = (value.length * textSize * 0.58f).coerceAtMost(1f - textPosition.x)
                        changeObjects(currentFrame.objects + DrawObject(
                            tool = DrawingTool.TEXT,
                            left = textPosition.x,
                            top = textPosition.y,
                            right = textPosition.x + width,
                            bottom = (textPosition.y + textSize * 1.4f).coerceAtMost(1f),
                            color = selectedColor,
                            text = value,
                            textSize = textSize
                        ))
                    }
                    showTextDialog = false
                }) { Text("Добавить") }
            },
            dismissButton = {
                TextButton(onClick = { showTextDialog = false }) { Text("Отмена") }
            }
        )
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Переименовать анимацию") },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it },
                    label = { Text("Название проекта") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val newName = renameValue.trim()
                    if (newName.isNotEmpty()) changeDocument(document.copy(name = newName))
                    showRenameDialog = false
                }) { Text("Сохранить") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("Отмена") }
            }
        )
    }

}
