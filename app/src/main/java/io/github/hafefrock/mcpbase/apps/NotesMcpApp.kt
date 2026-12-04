package io.github.hafefrock.mcpbase.apps

import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

data class NoteItem(
  val id: String,
  val title: String,
  val content: String,
  val done: Boolean = false,
  val updatedAtMs: Long = System.currentTimeMillis(),
)

interface NotesRepository {
  suspend fun list(query: String? = null): List<NoteItem>

  suspend fun save(
    title: String,
    content: String,
    id: String? = null,
    done: Boolean? = null,
  ): NoteItem

  suspend fun delete(id: String): Boolean
}

class JsonFileNotesRepository(
  private val storageFile: File,
) : NotesRepository {
  private val mutex = Mutex()
  private val json = Json { ignoreUnknownKeys = true }

  override suspend fun list(query: String?): List<NoteItem> =
    mutex.withLock {
      withContext(Dispatchers.IO) {
        val all = readAllLocked().sortedByDescending { it.updatedAtMs }
        val q = query?.trim()?.takeIf { it.isNotEmpty() } ?: return@withContext all
        all.filter {
          it.title.contains(q, ignoreCase = true) || it.content.contains(q, ignoreCase = true)
        }
      }
    }

  override suspend fun save(
    title: String,
    content: String,
    id: String?,
    done: Boolean?,
  ): NoteItem =
    mutex.withLock {
      withContext(Dispatchers.IO) {
        val current = readAllLocked().toMutableList()
        val now = System.currentTimeMillis()
        val normalizedId = id?.trim()?.takeIf { it.isNotEmpty() }
        val existingIdx =
          if (normalizedId != null) current.indexOfFirst { it.id == normalizedId } else -1

        val savedItem =
          if (existingIdx >= 0) {
            val prev = current[existingIdx]
            prev.copy(
              title = title,
              content = content,
              done = done ?: prev.done,
              updatedAtMs = now,
            ).also { current[existingIdx] = it }
          } else {
            val newId = normalizedId ?: UUID.randomUUID().toString().substring(0, 8)
            NoteItem(
              id = newId,
              title = title,
              content = content,
              done = done ?: false,
              updatedAtMs = now,
            ).also { current.add(it) }
          }

        writeAllLocked(current)
        savedItem
      }
    }

  override suspend fun delete(id: String): Boolean =
    mutex.withLock {
      withContext(Dispatchers.IO) {
        val current = readAllLocked().toMutableList()
        val removed = current.removeAll { it.id == id }
        if (removed) {
          writeAllLocked(current)
        }
        removed
      }
    }

  private fun readAllLocked(): List<NoteItem> {
    if (!storageFile.exists()) return emptyList()
    val raw = runCatching { storageFile.readText(Charsets.UTF_8) }.getOrNull() ?: return emptyList()
    if (raw.isBlank()) return emptyList()
    val array = runCatching { json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return emptyList()
    return array.mapNotNull { elem ->
      val obj = elem as? JsonObject ?: return@mapNotNull null
      val noteId = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
      val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: ""
      val content = obj["content"]?.jsonPrimitive?.contentOrNull ?: ""
      val done = obj["done"]?.jsonPrimitive?.booleanOrNull ?: false
      val updatedAt = obj["updatedAtMs"]?.jsonPrimitive?.longOrNull ?: 0L
      NoteItem(noteId, title, content, done, updatedAt)
    }
  }

  private fun writeAllLocked(items: List<NoteItem>) {
    storageFile.parentFile?.mkdirs()
    val serialized =
      buildJsonArray {
        for (item in items) {
          add(
            buildJsonObject {
              put("id", item.id)
              put("title", item.title)
              put("content", item.content)
              put("done", item.done)
              put("updatedAtMs", item.updatedAtMs)
            }
          )
        }
      }.toString()
    val tmpFile = File(storageFile.parentFile, "${storageFile.name}.tmp")
    tmpFile.writeText(serialized, Charsets.UTF_8)
    if (!tmpFile.renameTo(storageFile)) {
      storageFile.writeText(serialized, Charsets.UTF_8)
      tmpFile.delete()
    }
  }
}

class NotesMcpApp(
  private val repository: NotesRepository,
  initialActive: Boolean = true,
) : McpApp {
  override val id: String = ID
  override val name: String = "Catatan"
  @Volatile override var isActive: Boolean = initialActive

  override val tools: List<McpToolDefinition> =
    listOf(
      McpToolDefinition(
        name = "list",
        description = "Lists local notes and tasks, optionally filtered by a search query.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("query") {
                put("type", "string")
                put("description", "Optional text filter matching title or content.")
              }
            }
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "save",
        description = "Creates a new local note/task or updates an existing one by id.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("id") {
                put("type", "string")
                put("description", "Optional existing note id to update.")
              }
              putJsonObject("title") {
                put("type", "string")
                put("description", "Note or task title.")
              }
              putJsonObject("content") {
                put("type", "string")
                put("description", "Note body or task details.")
              }
              putJsonObject("done") {
                put("type", "boolean")
                put("description", "Optional completion flag for tasks.")
              }
            }
            put(
              "required",
              buildJsonArray {
                add(JsonPrimitive("title"))
                add(JsonPrimitive("content"))
              },
            )
            put("additionalProperties", false)
          },
      ),
      McpToolDefinition(
        name = "delete",
        description = "Deletes a local note or task by id.",
        inputSchema =
          buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
              putJsonObject("id") {
                put("type", "string")
                put("description", "Id of the note to delete.")
              }
            }
            put("required", buildJsonArray { add(JsonPrimitive("id")) })
            put("additionalProperties", false)
          },
      ),
    )

  override suspend fun callTool(toolName: String, arguments: JsonObject?): McpToolResult {
    return when (toolName) {
      "list" -> {
        val query = (arguments?.get("query") as? JsonPrimitive)?.takeIf { it.isString }?.content
        val items = repository.list(query)
        val json =
          buildJsonObject {
            put(
              "notes",
              buildJsonArray {
                for (item in items) {
                  add(noteToJson(item))
                }
              },
            )
          }.toString()
        McpToolResult(listOf(McpToolContent(text = json)))
      }
      "save" -> {
        val title = (arguments?.get("title") as? JsonPrimitive)?.takeIf { it.isString }?.content
        val content = (arguments?.get("content") as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (title.isNullOrBlank() || content == null) {
          return McpToolResult(
            listOf(
              McpToolContent(text = "Missing required string parameters 'title' and 'content'.")
            ),
            isError = true,
          )
        }
        val id = (arguments["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val done = (arguments["done"] as? JsonPrimitive)?.booleanOrNull
        val saved = repository.save(title = title.trim(), content = content, id = id, done = done)
        McpToolResult(listOf(McpToolContent(text = noteToJson(saved).toString())))
      }
      "delete" -> {
        val id = (arguments?.get("id") as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (id.isNullOrBlank()) {
          return McpToolResult(
            listOf(McpToolContent(text = "Missing required string parameter 'id'.")),
            isError = true,
          )
        }
        val deleted = repository.delete(id.trim())
        if (deleted) {
          McpToolResult(listOf(McpToolContent(text = "Catatan '$id' dihapus.")))
        } else {
          McpToolResult(
            listOf(McpToolContent(text = "Catatan dengan id '$id' tidak ditemukan.")),
            isError = true,
          )
        }
      }
      else -> McpToolResult(listOf(McpToolContent(text = "Unknown tool: $toolName")), isError = true)
    }
  }

  private fun noteToJson(item: NoteItem): JsonObject = buildJsonObject {
    put("id", item.id)
    put("title", item.title)
    put("content", item.content)
    put("done", item.done)
    put("updatedAtMs", item.updatedAtMs)
  }

  companion object {
    const val ID = "notes"
  }
}
