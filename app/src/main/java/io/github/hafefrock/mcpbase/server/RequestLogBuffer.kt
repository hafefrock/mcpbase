package io.github.hafefrock.mcpbase.server

import io.github.hafefrock.mcpbase.auth.TokenGenerator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class RequestLogEntry(
  val method: String,
  val maskedPath: String,
  val status: Int,
  val durationMs: Long,
  val timestampMs: Long = System.currentTimeMillis(),
)

class RequestLogBuffer(
  private val capacity: Int = DEFAULT_CAPACITY,
) {
  init {
    require(capacity > 0) { "Capacity must be positive" }
  }

  private val lock = Any()
  private val deque = ArrayDeque<RequestLogEntry>(capacity)
  private val _entriesFlow = MutableStateFlow<List<RequestLogEntry>>(emptyList())
  val entriesFlow: StateFlow<List<RequestLogEntry>> = _entriesFlow.asStateFlow()

  fun record(method: String, rawPath: String, status: Int, durationMs: Long) {
    val entry =
      RequestLogEntry(
        method = method,
        maskedPath = TokenGenerator.maskPath(rawPath),
        status = status,
        durationMs = durationMs.coerceAtLeast(0L),
      )
    synchronized(lock) {
      if (deque.size >= capacity) {
        deque.removeFirst()
      }
      deque.addLast(entry)
      _entriesFlow.value = deque.toList()
    }
  }

  fun entries(): List<RequestLogEntry> = synchronized(lock) { deque.toList() }

  companion object {
    const val DEFAULT_CAPACITY = 200
  }
}
