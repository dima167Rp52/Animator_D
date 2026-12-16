package com.animatord.data

import android.content.Context
import android.net.Uri
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class ProjectRepository(private val context: Context) {
    private val folder: File
        get() = File(context.filesDir, "AnimatorD/projects").apply { mkdirs() }

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun save(project: AnimationProject) {
        val target = File(folder, "${project.id}.animd")
        val temp = File(folder, "${project.id}.tmp")
        temp.writeText(json.encodeToString(project), Charsets.UTF_8)
        if (target.exists() && !target.delete()) {
            temp.delete()
            error("Не удалось обновить файл проекта")
        }
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
    }

    fun loadAll(): List<AnimationProject> {
        return folder.listFiles()
            ?.filter { it.isFile && it.extension == "animd" }
            ?.mapNotNull { file ->
                runCatching { json.decodeFromString<AnimationProject>(file.readText()) }.getOrNull()
            }
            ?.sortedByDescending { it.modifiedAt }
            ?: emptyList()
    }

    fun delete(projectId: String) {
        File(folder, "$projectId.animd").delete()
    }

    fun importProject(uri: Uri): AnimationProject {
        val text = context.contentResolver.openInputStream(uri)
            ?.bufferedReader()
            ?.use { it.readText() }
            ?: error("Не удалось открыть файл")
        val imported = json.decodeFromString<AnimationProject>(text)
        val safe = imported.copy(
            id = java.util.UUID.randomUUID().toString(),
            modifiedAt = System.currentTimeMillis()
        )
        save(safe)
        return safe
    }

    fun exportProject(project: AnimationProject, uri: Uri) {
        context.contentResolver.openOutputStream(uri, "w")?.bufferedWriter()?.use {
            it.write(json.encodeToString(project))
        } ?: error("Не удалось создать файл")
    }
}
