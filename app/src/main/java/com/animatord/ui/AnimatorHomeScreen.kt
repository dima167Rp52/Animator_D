package com.animatord.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.animatord.data.AnimationProject
import com.animatord.data.ProjectRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AnimatorHomeScreen() {
    val context = LocalContext.current
    val repository = remember { ProjectRepository(context) }
    val scope = rememberCoroutineScope()
    var projects by remember { mutableStateOf(emptyList<AnimationProject>()) }
    var openedProject by remember { mutableStateOf<AnimationProject?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var projectName by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    suspend fun refresh() {
        projects = withContext(Dispatchers.IO) { repository.loadAll() }
    }

    LaunchedEffect(Unit) { refresh() }
    BackHandler(enabled = openedProject != null) {
        openedProject?.let { project ->
            scope.launch(Dispatchers.IO) { repository.save(project) }
        }
        openedProject = null
        scope.launch { refresh() }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) { repository.importProject(uri) }
                }.onSuccess {
                    refresh()
                    message = "Анимация импортирована"
                }.onFailure {
                    message = "Не удалось импортировать файл: ${it.localizedMessage ?: "ошибка"}"
                }
            }
        }
    }

    if (openedProject != null) {
        AnimationEditorScreen(
            initialProject = openedProject!!,
            repository = repository,
            onBack = { updated ->
                scope.launch(Dispatchers.IO) { repository.save(updated) }
                openedProject = null
                scope.launch { refresh() }
            }
        )
        return
    }

    Scaffold(
        containerColor = Color(0xFFF5F7FC),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { projectName = ""; showCreateDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = Color.White
            ) { Text("+", style = MaterialTheme.typography.headlineMedium) }
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(24.dp))
            Text("Animator_D", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text("Твоя студия 2D-анимации", color = Color(0xFF697386))
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = { projectName = ""; showCreateDialog = true }) {
                    Text("＋  Новая анимация")
                }
                OutlinedButton(onClick = {
                    importLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
                }) { Text("Импорт") }
            }
            Spacer(Modifier.height(22.dp))
            Text("Мои анимации", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))

            if (projects.isEmpty()) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("🎬", style = MaterialTheme.typography.displayMedium)
                        Spacer(Modifier.height(8.dp))
                        Text("Здесь пока пусто", fontWeight = FontWeight.SemiBold)
                        Text("Создай первую анимацию кнопкой выше", color = Color.Gray)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 90.dp)
                ) {
                    items(projects, key = { it.id }) { project ->
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable { openedProject = project },
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier.size(58.dp).background(
                                        Color(0xFFEAF0FF), RoundedCornerShape(14.dp)
                                    ),
                                    contentAlignment = Alignment.Center
                                ) { Text("▶", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.headlineMedium) }
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(project.name, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${project.frames.size} кадров · ${project.width}×${project.height}",
                                        color = Color(0xFF7B8495),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                TextButton(onClick = {
                                    scope.launch(Dispatchers.IO) { repository.delete(project.id) }
                                    scope.launch { refresh() }
                                }) { Text("Удалить", color = Color(0xFFB64A50)) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Новая анимация") },
            text = {
                OutlinedTextField(
                    value = projectName,
                    onValueChange = { projectName = it },
                    label = { Text("Название") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = projectName.trim()
                    if (name.isNotEmpty()) {
                        val project = AnimationProject(name = name)
                        openedProject = project
                        showCreateDialog = false
                        scope.launch {
                            withContext(Dispatchers.IO) { repository.save(project) }
                            refresh()
                        }
                    }
                }) { Text("Создать") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Отмена") }
            }
        )
    }

    message?.let { text ->
        AlertDialog(
            onDismissRequest = { message = null },
            confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } },
            text = { Text(text) }
        )
    }
}
