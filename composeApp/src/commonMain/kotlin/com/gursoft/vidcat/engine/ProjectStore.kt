package com.gursoft.vidcat.engine

import com.gursoft.vidcat.model.Project
import com.gursoft.vidcat.platform.Platform
import kotlinx.serialization.json.Json

/** Projects are JSON files in app storage; media is copied into app storage on import. */
class ProjectStore(private val platform: Platform) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val dir get() = "${platform.appDir}/projects"

    fun list(): List<Project> = platform.listFiles(dir)
        .filter { it.endsWith(".json") }
        .mapNotNull { name -> platform.readText("$dir/$name")?.let { runCatching { json.decodeFromString(Project.serializer(), it) }.getOrNull() } }
        .sortedByDescending { it.updatedAt }

    fun save(project: Project) = platform.writeText("$dir/${project.id}.json", json.encodeToString(Project.serializer(), project))

    fun delete(project: Project) = platform.deleteFile("$dir/${project.id}.json")
}
