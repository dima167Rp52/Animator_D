package com.animatord.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.animatord.animation.interpolateObjects
import com.animatord.data.AnimationFrame
import com.animatord.data.AnimationProject
import com.animatord.data.DrawObject
import com.animatord.data.DrawingTool
import com.animatord.data.ProjectRepository
import com.animatord.editor.DrawingCanvas
import com.animatord.export.VideoExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.os.SystemClock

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
    var showProjectExportDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameValue by remember { mutableStateOf(initialProject.name) }

    val currentFrame = document.frames.getOrNull(frameIndex) ?: document.frames.first()
    val palette = listOf(
        0xFF202124.toInt(), 0xFFE53935.toInt(), 0xFFFF8A00.toInt(),
        0xFFFFD600.toInt(), 0xFF43A047.toInt(), 0xFF00A6A6.toInt(),
        0xFF1E88E5.toInt(), 0xFF673AB7.toInt(), 0xFFE91E63.toInt(),
        0xFFFFFFFF.toInt()
    )

    fun changeDocument(updated: AnimationProject) {
        document = updated.copy(modifiedAt = System.currentTimeMillis())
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

    LaunchedEffect(isPlaying, document.frames.size) {
        if (isPlaying && document.frames.size > 1) {
            playbackIndex = frameIndex.coerceIn(0, document.frames.lastIndex)
            playbackProgress = 0f
            while (isPlaying) {
                val frames = latestDocument.frames
                if (frames.size < 2) break
                val fromIndex = playbackIndex.coerceIn(0, frames.lastIndex)
                val toIndex = (fromIndex + 1) % frames.size
                val duration = frames[fromIndex].durationMs.coerceIn(100, 5_000)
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
        modifier = Modifier.fillMaxSize().background(Color(0xFFF5F7FC)).padding(horizontal = 12.dp)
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
            ) {
                Text(document.name, maxLines = 1, fontWeight = FontWeight.SemiBold)
            }
            TextButton(onClick = { showProjectExportDialog = true }) { Text("Экспорт") }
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
            ) { Text("Файл проекта") }
            OutlinedButton(
                onClick = { videoLauncher.launch("${document.name}.mp4") },
                enabled = !isExporting,
                modifier = Modifier.weight(1f)
            ) { Text(if (isExporting) "Экспорт…" else "MP4") }
        }

        Spacer(Modifier.height(10.dp))
        DrawingCanvas(
            objects = previewObjects,
            selectedIds = if (isPlaying) emptySet() else selectedIds,
            tool = activeTool,
            color = selectedColor,
            brushSize = brushSize,
            enabled = !isPlaying,
            onObjectsChanged = ::changeObjects,
            onSelectionChanged = { selectedIds = it },
            onColorPicked = { selectedColor = it },
            modifier = Modifier.fillMaxWidth().weight(1f)
        )
        Spacer(Modifier.height(10.dp))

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
                DrawingTool.MOVE to "Двигать"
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

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Цвет", style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.width(8.dp))
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                palette.forEach { swatch ->
                    Surface(
                        modifier = Modifier.size(27.dp),
                        shape = RoundedCornerShape(50),
                        color = Color(swatch),
                        border = androidx.compose.foundation.BorderStroke(
                            if (selectedColor == swatch) 3.dp else 1.dp,
                            if (selectedColor == swatch) MaterialTheme.colorScheme.primary else Color(0xFFCCD2DE)
                        ),
                        onClick = { selectedColor = swatch }
                    ) {}
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Размер", style = MaterialTheme.typography.labelMedium)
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
            TextButton(
                onClick = {
                    val copyFrame = currentFrame.copy(id = java.util.UUID.randomUUID().toString())
                    val updated = document.frames.toMutableList().apply { add(frameIndex + 1, copyFrame) }
                    changeDocument(document.copy(frames = updated))
                    frameIndex += 1
                    selectedIds = emptySet()
                }
            ) { Text("Дублировать") }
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
                    border = androidx.compose.foundation.BorderStroke(
                        if (frameIndex == index) 2.dp else 1.dp,
                        if (frameIndex == index) MaterialTheme.colorScheme.primary else Color(0xFFE0E4EC)
                    )
                ) {
                    Column(
                        modifier = Modifier.width(68.dp).padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("${index + 1}", fontWeight = FontWeight.Bold)
                        Text("${frame.objects.size} объектов", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Длительность", style = MaterialTheme.typography.labelMedium)
            Slider(
                value = currentFrame.durationMs.toFloat(),
                onValueChange = {
                    updateCurrentFrame(currentFrame.copy(durationMs = it.toInt().coerceIn(100, 5000)))
                },
                valueRange = 100f..5000f,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
            )
            Text("${currentFrame.durationMs} мс", style = MaterialTheme.typography.labelSmall)
        }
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

    if (showProjectExportDialog) {
        AlertDialog(
            onDismissRequest = { showProjectExportDialog = false },
            title = { Text("Экспорт анимации") },
            text = { Text("Выбери MP4 для видео или «Файл проекта» для сохранения редактируемой копии.") },
            confirmButton = {
                TextButton(onClick = {
                    showProjectExportDialog = false
                    videoLauncher.launch("${document.name}.mp4")
                }) { Text("Видео MP4") }
            },
            dismissButton = {
                TextButton(onClick = { showProjectExportDialog = false }) { Text("Закрыть") }
            }
        )
    }
}
