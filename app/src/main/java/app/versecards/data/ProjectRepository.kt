package app.versecards.data

import app.versecards.model.Project
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

interface ProjectRepository {
    /** All projects, most recently updated first. Populated after [refresh]. */
    val projects: StateFlow<List<Project>>
    suspend fun refresh()
    suspend fun load(id: String): Project?
    suspend fun save(project: Project)
    suspend fun delete(id: String)
}

object ProjectJson {
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
        classDiscriminator = "type"
    }

    fun encode(project: Project): String = json.encodeToString(Project.serializer(), project)
    fun decode(text: String): Project = json.decodeFromString(Project.serializer(), text)
}

/**
 * Stores each project as `<id>.json` in [directory]. Writes go to a temp file that is then
 * atomically moved over the old file, so a crash mid-write never leaves a half-written project.
 * Files that fail to parse are renamed to `.corrupt` instead of being deleted.
 */
class FileProjectRepository(
    private val directory: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ProjectRepository {
    private val mutex = Mutex()
    private val _projects = MutableStateFlow<List<Project>>(emptyList())
    override val projects: StateFlow<List<Project>> = _projects.asStateFlow()

    private fun fileFor(id: String): File {
        require(id.matches(Regex("[A-Za-z0-9_-]+"))) { "Invalid project id" }
        return File(directory, "$id.json")
    }

    override suspend fun refresh() = withContext(io) {
        mutex.withLock { _projects.value = readAllLocked() }
    }

    private fun readAllLocked(): List<Project> {
        directory.mkdirs()
        val files = directory.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: emptyArray()
        return files.mapNotNull { readFile(it) }.sortedByDescending { it.updatedAt }
    }

    private fun readFile(file: File): Project? {
        val text = try {
            file.readText(Charsets.UTF_8)
        } catch (e: java.io.IOException) {
            return null // transient read problem: skip for now, never mark the file as corrupt
        }
        return try {
            ProjectJson.decode(text)
        } catch (e: IllegalArgumentException) { // includes kotlinx.serialization.SerializationException
            file.renameTo(File(file.parentFile, file.name + ".corrupt"))
            null
        }
    }

    override suspend fun load(id: String): Project? = withContext(io) {
        mutex.withLock {
            val file = fileFor(id)
            if (file.exists()) readFile(file) else null
        }
    }

    override suspend fun save(project: Project) = withContext(io) {
        mutex.withLock {
            directory.mkdirs()
            val target = fileFor(project.id)
            val tmp = File(directory, "${project.id}.json.tmp")
            java.io.FileOutputStream(tmp).use { out ->
                out.write(ProjectJson.encode(project).toByteArray(Charsets.UTF_8))
                out.fd.sync() // make sure the bytes are on disk before the atomic rename
            }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            _projects.value = (_projects.value.filterNot { it.id == project.id } + project).sortedByDescending { it.updatedAt }
        }
    }

    override suspend fun delete(id: String) = withContext(io) {
        mutex.withLock {
            fileFor(id).delete()
            _projects.value = _projects.value.filterNot { it.id == id }
        }
    }
}
