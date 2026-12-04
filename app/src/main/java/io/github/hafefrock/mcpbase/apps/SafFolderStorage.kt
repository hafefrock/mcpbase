package io.github.hafefrock.mcpbase.apps

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class SafFileEntry(
  val name: String,
  val isDirectory: Boolean,
  val sizeBytes: Long,
)

sealed class SafOperationResult<out T> {
  data class Ok<T>(val value: T) : SafOperationResult<T>()

  data class Err(val message: String) : SafOperationResult<Nothing>()
}

interface SafFolderStorage {
  val selectedFolderName: StateFlow<String?>

  fun hasFolder(): Boolean

  suspend fun listEntries(relativePath: String): SafOperationResult<List<SafFileEntry>>

  suspend fun readText(relativePath: String): SafOperationResult<String>

  suspend fun writeText(
    relativePath: String,
    content: String,
    overwrite: Boolean = true,
  ): SafOperationResult<String>
}

interface ExternalStorageBridge {
  fun hasAllFilesAccess(): Boolean

  suspend fun listEntries(relativePath: String): SafOperationResult<List<SafFileEntry>>

  suspend fun readText(relativePath: String): SafOperationResult<String>

  suspend fun writeText(
    relativePath: String,
    content: String,
    overwrite: Boolean = true,
  ): SafOperationResult<String>
}

object SafPathValidator {
  fun parseRelativeSegments(rawPath: String): List<String>? {
    val trimmed = rawPath.trim()
    if (trimmed.isEmpty() || trimmed == "/") return emptyList()
    if (trimmed.startsWith("/") || trimmed.startsWith("\\") || trimmed.contains('\u0000')) {
      return null
    }
    val segments = trimmed.split('/', '\\').filter { it.isNotEmpty() }
    if (segments.any { it == "." || it == ".." }) {
      return null
    }
    return segments
  }
}

class AndroidSafFolderStorage(
  context: Context,
) : SafFolderStorage {
  private val appContext = context.applicationContext
  private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
  private val _selectedFolderName = MutableStateFlow<String?>(null)
  override val selectedFolderName: StateFlow<String?> = _selectedFolderName.asStateFlow()

  init {
    refreshFolderName()
  }

  override fun hasFolder(): Boolean = getSavedTreeUri() != null

  fun setSelectedTreeUri(uri: Uri): String? {
    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    runCatching { appContext.contentResolver.takePersistableUriPermission(uri, flags) }
    prefs.edit().putString(KEY_TREE_URI, uri.toString()).apply()
    return refreshFolderName()
  }

  private fun getSavedTreeUri(): Uri? {
    val raw = prefs.getString(KEY_TREE_URI, null)?.takeIf { it.isNotBlank() } ?: return null
    return runCatching { Uri.parse(raw) }.getOrNull()
  }

  private fun refreshFolderName(): String? {
    val treeUri = getSavedTreeUri()
    if (treeUri == null) {
      _selectedFolderName.value = null
      return null
    }
    val name =
      runCatching {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        queryDisplayName(docUri) ?: docId.substringAfterLast(':').ifBlank { "Folder" }
      }.getOrNull()
    _selectedFolderName.value = name
    return name
  }

  override suspend fun listEntries(relativePath: String): SafOperationResult<List<SafFileEntry>> =
    withContext(Dispatchers.IO) {
      val treeUri =
        getSavedTreeUri()
          ?: return@withContext SafOperationResult.Err(NO_FOLDER_MESSAGE)
      val segments =
        SafPathValidator.parseRelativeSegments(relativePath)
          ?: return@withContext SafOperationResult.Err("Path tidak valid: $relativePath")

      runCatching {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val targetDirId =
          resolveExistingDirectoryId(treeUri, rootDocId, segments)
            ?: return@withContext SafOperationResult.Err("Folder tidak ditemukan: $relativePath")
        queryChildren(treeUri, targetDirId)
      }.fold(
        onSuccess = { SafOperationResult.Ok(it) },
        onFailure = { SafOperationResult.Err(it.message ?: "Gagal membaca folder SAF") },
      )
    }

  override suspend fun readText(relativePath: String): SafOperationResult<String> =
    withContext(Dispatchers.IO) {
      val treeUri =
        getSavedTreeUri()
          ?: return@withContext SafOperationResult.Err(NO_FOLDER_MESSAGE)
      val segments =
        SafPathValidator.parseRelativeSegments(relativePath)
          ?.takeIf { it.isNotEmpty() }
          ?: return@withContext SafOperationResult.Err("Path file tidak valid: $relativePath")

      runCatching {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentDocId =
          resolveExistingDirectoryId(treeUri, rootDocId, segments.dropLast(1))
            ?: return@withContext SafOperationResult.Err("Folder induk tidak ditemukan")
        val target =
          findChild(treeUri, parentDocId, segments.last())
            ?: return@withContext SafOperationResult.Err("File tidak ditemukan: $relativePath")
        if (target.isDirectory) {
          return@withContext SafOperationResult.Err("Target adalah folder, bukan file: $relativePath")
        }
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, target.docId)
        val input =
          appContext.contentResolver.openInputStream(docUri)
            ?: return@withContext SafOperationResult.Err("Tidak dapat membuka file: $relativePath")
        input.use { stream ->
          val buffer = ByteArray(8192)
          val out = ByteArrayOutputStream()
          var total = 0
          while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            total += read
            if (total > MAX_READ_BYTES) {
              return@withContext SafOperationResult.Err(
                "Ukuran file melebihi batas baca ($MAX_READ_BYTES byte)."
              )
            }
            out.write(buffer, 0, read)
          }
          out.toString(Charsets.UTF_8.name())
        }
      }.fold(
        onSuccess = { SafOperationResult.Ok(it) },
        onFailure = { SafOperationResult.Err(it.message ?: "Gagal membaca file SAF") },
      )
    }

  override suspend fun writeText(
    relativePath: String,
    content: String,
    overwrite: Boolean,
  ): SafOperationResult<String> =
    withContext(Dispatchers.IO) {
      val treeUri =
        getSavedTreeUri()
          ?: return@withContext SafOperationResult.Err(NO_FOLDER_MESSAGE)
      val segments =
        SafPathValidator.parseRelativeSegments(relativePath)
          ?.takeIf { it.isNotEmpty() }
          ?: return@withContext SafOperationResult.Err("Path file tidak valid: $relativePath")

      runCatching {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentDocId = ensureDirectoryId(treeUri, rootDocId, segments.dropLast(1))
        val fileName = segments.last()
        val existing = findChild(treeUri, parentDocId, fileName)

        if (existing != null) {
          if (existing.isDirectory) {
            return@withContext SafOperationResult.Err("Target adalah folder: $relativePath")
          }
          if (!overwrite) {
            return@withContext SafOperationResult.Err("File sudah ada dan overwrite=false")
          }
          val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, existing.docId)
          val out =
            appContext.contentResolver.openOutputStream(docUri, "wt")
              ?: return@withContext SafOperationResult.Err("Gagal membuka stream tulis")
          out.use { it.write(content.toByteArray(Charsets.UTF_8)) }
        } else {
          val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
          val createdUri =
            DocumentsContract.createDocument(
              appContext.contentResolver,
              parentUri,
              guessMimeType(fileName),
              fileName,
            ) ?: return@withContext SafOperationResult.Err("Gagal membuat file baru: $relativePath")
          val out =
            appContext.contentResolver.openOutputStream(createdUri, "wt")
              ?: return@withContext SafOperationResult.Err("Gagal membuka stream tulis")
          out.use { it.write(content.toByteArray(Charsets.UTF_8)) }
        }
        "Tersimpan: ${segments.joinToString("/")} (${content.toByteArray(Charsets.UTF_8).size} byte)"
      }.fold(
        onSuccess = { SafOperationResult.Ok(it) },
        onFailure = { SafOperationResult.Err(it.message ?: "Gagal menulis file SAF") },
      )
    }

  private fun queryDisplayName(docUri: Uri): String? {
    appContext.contentResolver
      .query(docUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
      ?.use { cursor ->
        if (cursor.moveToFirst()) {
          return cursor.getString(0)
        }
      }
    return null
  }

  private fun resolveExistingDirectoryId(
    treeUri: Uri,
    rootDocId: String,
    segments: List<String>,
  ): String? {
    var currentId = rootDocId
    for (segment in segments) {
      val child = findChild(treeUri, currentId, segment) ?: return null
      if (!child.isDirectory) return null
      currentId = child.docId
    }
    return currentId
  }

  private fun ensureDirectoryId(
    treeUri: Uri,
    rootDocId: String,
    segments: List<String>,
  ): String {
    var currentId = rootDocId
    for (segment in segments) {
      val child = findChild(treeUri, currentId, segment)
      currentId =
        if (child != null) {
          require(child.isDirectory) { "Segmen '$segment' bukan folder" }
          child.docId
        } else {
          val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentId)
          val created =
            DocumentsContract.createDocument(
              appContext.contentResolver,
              parentUri,
              DocumentsContract.Document.MIME_TYPE_DIR,
              segment,
            ) ?: error("Gagal membuat folder '$segment'")
          DocumentsContract.getDocumentId(created)
        }
    }
    return currentId
  }

  private data class ChildNode(
    val docId: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
  )

  private fun queryChildren(treeUri: Uri, parentDocId: String): List<SafFileEntry> {
    return listChildNodes(treeUri, parentDocId)
      .map { SafFileEntry(it.name, it.isDirectory, it.sizeBytes) }
      .sortedWith(compareByDescending<SafFileEntry> { it.isDirectory }.thenBy { it.name })
  }

  private fun findChild(treeUri: Uri, parentDocId: String, name: String): ChildNode? {
    return listChildNodes(treeUri, parentDocId).firstOrNull { it.name == name }
  }

  private fun listChildNodes(treeUri: Uri, parentDocId: String): List<ChildNode> {
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
    val projection =
      arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
      )
    val results = mutableListOf<ChildNode>()
    appContext.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
      val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
      val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
      val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
      val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
      while (cursor.moveToNext()) {
        val docId = if (idIdx >= 0) cursor.getString(idIdx) else continue
        val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: "" else ""
        val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else ""
        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
        results.add(
          ChildNode(
            docId = docId,
            name = name,
            isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
            sizeBytes = size,
          )
        )
      }
    }
    return results
  }

  private fun guessMimeType(fileName: String): String {
    return when {
      fileName.endsWith(".json", ignoreCase = true) -> "application/json"
      fileName.endsWith(".md", ignoreCase = true) -> "text/markdown"
      else -> "text/plain"
    }
  }

  companion object {
    private const val PREFS_NAME = "mcpbase_saf_prefs"
    private const val KEY_TREE_URI = "saf_tree_uri"
    const val MAX_READ_BYTES = 262_144
    const val NO_FOLDER_MESSAGE =
      "Belum ada folder yang dipilih. Buka tab Aplikasi dan ketuk Files (SAF), atau aktifkan Akses Semua File di Pengaturan."
  }
}

class AndroidExternalStorageBridge(
  private val rootDirProvider: () -> File = { Environment.getExternalStorageDirectory() },
  private val permissionChecker: () -> Boolean = {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()
  },
) : ExternalStorageBridge {
  override fun hasAllFilesAccess(): Boolean = permissionChecker()

  override suspend fun listEntries(relativePath: String): SafOperationResult<List<SafFileEntry>> =
    withContext(Dispatchers.IO) {
      if (!hasAllFilesAccess()) {
        return@withContext SafOperationResult.Err(NO_PERMISSION_MESSAGE)
      }
      val target =
        resolveSafeFile(relativePath, allowRoot = true)
          ?: return@withContext SafOperationResult.Err("Path tidak valid: $relativePath")
      if (!target.exists() || !target.isDirectory) {
        return@withContext SafOperationResult.Err("Folder tidak ditemukan: $relativePath")
      }
      runCatching {
        target
          .listFiles()
          .orEmpty()
          .map {
            SafFileEntry(
              name = it.name,
              isDirectory = it.isDirectory,
              sizeBytes = if (it.isFile) it.length() else 0L,
            )
          }
          .sortedWith(compareByDescending<SafFileEntry> { it.isDirectory }.thenBy { it.name })
      }.fold(
        onSuccess = { SafOperationResult.Ok(it) },
        onFailure = { SafOperationResult.Err(it.message ?: "Gagal membaca folder penyimpanan") },
      )
    }

  override suspend fun readText(relativePath: String): SafOperationResult<String> =
    withContext(Dispatchers.IO) {
      if (!hasAllFilesAccess()) {
        return@withContext SafOperationResult.Err(NO_PERMISSION_MESSAGE)
      }
      val target =
        resolveSafeFile(relativePath, allowRoot = false)
          ?: return@withContext SafOperationResult.Err("Path file tidak valid: $relativePath")
      if (!target.exists() || !target.isFile) {
        return@withContext SafOperationResult.Err("File tidak ditemukan: $relativePath")
      }
      if (target.length() > AndroidSafFolderStorage.MAX_READ_BYTES) {
        return@withContext SafOperationResult.Err(
          "Ukuran file melebihi batas baca (${AndroidSafFolderStorage.MAX_READ_BYTES} byte)."
        )
      }
      runCatching { target.readText(Charsets.UTF_8) }.fold(
        onSuccess = { SafOperationResult.Ok(it) },
        onFailure = { SafOperationResult.Err(it.message ?: "Gagal membaca file penyimpanan") },
      )
    }

  override suspend fun writeText(
    relativePath: String,
    content: String,
    overwrite: Boolean,
  ): SafOperationResult<String> =
    withContext(Dispatchers.IO) {
      if (!hasAllFilesAccess()) {
        return@withContext SafOperationResult.Err(NO_PERMISSION_MESSAGE)
      }
      val target =
        resolveSafeFile(relativePath, allowRoot = false)
          ?: return@withContext SafOperationResult.Err("Path file tidak valid: $relativePath")
      if (target.isDirectory) {
        return@withContext SafOperationResult.Err("Target adalah folder: $relativePath")
      }
      if (target.exists() && !overwrite) {
        return@withContext SafOperationResult.Err("File sudah ada dan overwrite=false")
      }
      runCatching {
        target.parentFile?.mkdirs()
        val bytes = content.toByteArray(Charsets.UTF_8)
        target.writeBytes(bytes)
        "Tersimpan di penyimpanan: ${relativePath.trim()} (${bytes.size} byte)"
      }.fold(
        onSuccess = { SafOperationResult.Ok(it) },
        onFailure = { SafOperationResult.Err(it.message ?: "Gagal menulis file penyimpanan") },
      )
    }

  private fun resolveSafeFile(relativePath: String, allowRoot: Boolean): File? {
    val segments = SafPathValidator.parseRelativeSegments(relativePath) ?: return null
    if (!allowRoot && segments.isEmpty()) return null
    val root = rootDirProvider().canonicalFile
    val candidate = segments.fold(root) { acc, seg -> File(acc, seg) }.canonicalFile
    val rootPath = root.toPath()
    val candPath = candidate.toPath()
    if (!candPath.startsWith(rootPath)) return null
    return candidate
  }

  companion object {
    const val NO_PERMISSION_MESSAGE =
      "Izin Akses Semua File belum aktif. Buka Pengaturan → Akses sistem → Akses semua file untuk mengaktifkannya."
  }
}
