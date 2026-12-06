package io.github.hafefrock.mcpbase.apps

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class ScreenNodeInfo(
  val index: Int,
  val className: String,
  val text: String?,
  val contentDescription: String?,
  val viewId: String?,
  val bounds: List<Int>,
  val isClickable: Boolean,
  val isEditable: Boolean,
  val isScrollable: Boolean,
)

data class ScreenDump(
  val packageName: String,
  val nodes: List<ScreenNodeInfo>,
  val truncated: Boolean,
)

sealed class ScreenReadResult {
  data class Ok(val dump: ScreenDump) : ScreenReadResult()

  data class Err(val message: String) : ScreenReadResult()
}

sealed class ScreenActionResult {
  data class Ok(val message: String) : ScreenActionResult()

  data class Err(val message: String) : ScreenActionResult()
}

interface ScreenControlBridge {
  val isConnected: StateFlow<Boolean>

  fun isServiceConnected(): Boolean

  suspend fun readScreen(maxNodes: Int = 120): ScreenReadResult

  suspend fun tap(target: String? = null, x: Float? = null, y: Float? = null): ScreenActionResult

  suspend fun inputText(text: String, target: String? = null): ScreenActionResult

  suspend fun scroll(direction: String): ScreenActionResult

  suspend fun globalAction(action: String): ScreenActionResult

  suspend fun openApp(appQuery: String): ScreenActionResult
}

class McpAccessibilityService : AccessibilityService() {
  override fun onServiceConnected() {
    super.onServiceConnected()
    activeServiceRef.set(this)
    _isConnected.value = true
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    // Screen state is queried on-demand via rootInActiveWindow when MCP tools are called.
  }

  override fun onInterrupt() = Unit

  override fun onUnbind(intent: Intent?): Boolean {
    activeServiceRef.compareAndSet(this, null)
    _isConnected.value = false
    return super.onUnbind(intent)
  }

  override fun onDestroy() {
    activeServiceRef.compareAndSet(this, null)
    _isConnected.value = false
    super.onDestroy()
  }

  suspend fun performTapGesture(x: Float, y: Float): Boolean =
    withContext(Dispatchers.Main) {
      val path = Path().apply { moveTo(x.coerceAtLeast(0f), y.coerceAtLeast(0f)) }
      val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
      val gesture = GestureDescription.Builder().addStroke(stroke).build()
      dispatchGestureSuspend(gesture)
    }

  suspend fun performSwipeGesture(direction: String): Boolean =
    withContext(Dispatchers.Main) {
      val metrics = resources.displayMetrics
      val w = metrics.widthPixels.toFloat().coerceAtLeast(100f)
      val h = metrics.heightPixels.toFloat().coerceAtLeast(100f)
      val cx = w * 0.5f
      val cy = h * 0.5f

      val (startX, startY, endX, endY) =
        when (direction.lowercase()) {
          "down" -> listOf(cx, h * 0.72f, cx, h * 0.28f)
          "up" -> listOf(cx, h * 0.28f, cx, h * 0.72f)
          "right" -> listOf(w * 0.8f, cy, w * 0.2f, cy)
          "left" -> listOf(w * 0.2f, cy, w * 0.8f, cy)
          else -> return@withContext false
        }

      val path = Path().apply {
        moveTo(startX, startY)
        lineTo(endX, endY)
      }
      val stroke = GestureDescription.StrokeDescription(path, 0L, 280L)
      val gesture = GestureDescription.Builder().addStroke(stroke).build()
      dispatchGestureSuspend(gesture)
    }

  private suspend fun dispatchGestureSuspend(gesture: GestureDescription): Boolean {
    return withTimeoutOrNull(3_000L) {
      suspendCancellableCoroutine { cont ->
        val dispatched =
          dispatchGesture(
            gesture,
            object : GestureResultCallback() {
              override fun onCompleted(gestureDescription: GestureDescription?) {
                if (cont.isActive) cont.resume(true)
              }

              override fun onCancelled(gestureDescription: GestureDescription?) {
                if (cont.isActive) cont.resume(false)
              }
            },
            null,
          )
        if (!dispatched && cont.isActive) {
          cont.resume(false)
        }
      }
    } ?: false
  }

  companion object {
    private val activeServiceRef = AtomicReference<McpAccessibilityService?>(null)
    private val _isConnected = MutableStateFlow(false)
    val isConnectedFlow: StateFlow<Boolean> = _isConnected.asStateFlow()

    fun currentService(): McpAccessibilityService? = activeServiceRef.get()
  }
}

class AndroidScreenControlBridge(
  context: Context,
) : ScreenControlBridge {
  private val appContext = context.applicationContext
  override val isConnected: StateFlow<Boolean> = McpAccessibilityService.isConnectedFlow

  override fun isServiceConnected(): Boolean = McpAccessibilityService.currentService() != null

  @Suppress("DEPRECATION")
  private fun isSensitiveApp(packageName: String?): Boolean {
    if (packageName.isNullOrBlank()) return false
    val label =
      runCatching {
          val pm = appContext.packageManager
          pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        }
        .getOrNull()
    return SensitiveScreenGuard.isSensitiveApp(packageName, label)
  }

  override suspend fun readScreen(maxNodes: Int): ScreenReadResult =
    withContext(Dispatchers.Main) {
      val service =
        McpAccessibilityService.currentService()
          ?: return@withContext ScreenReadResult.Err(NOT_CONNECTED_MESSAGE)
      val root =
        service.rootInActiveWindow
          ?: return@withContext ScreenReadResult.Err("Tidak ada jendela aktif yang dapat dibaca.")
      if (isSensitiveApp(root.packageName?.toString())) {
        return@withContext ScreenReadResult.Err(SensitiveScreenGuard.SENSITIVE_APP_MESSAGE)
      }

      val nodes = mutableListOf<ScreenNodeInfo>()
      var truncated = false
      val bounds = Rect()

      fun visit(node: AccessibilityNodeInfo?) {
        if (node == null) return
        if (nodes.size >= maxNodes) {
          truncated = true
          return
        }
        val isPassword = SensitiveScreenGuard.isSensitiveInputNode(node)
        val text =
          if (isPassword) {
            SensitiveScreenGuard.PASSWORD_MASK
          } else {
            node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
          }
        val desc =
          if (isPassword) {
            null
          } else {
            node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
          }
        val viewId = node.viewIdResourceName?.trim()?.takeIf { it.isNotEmpty() }
        val interactive = node.isClickable || node.isEditable || node.isScrollable

        if (node.isVisibleToUser && (text != null || desc != null || interactive)) {
          node.getBoundsInScreen(bounds)
          nodes.add(
            ScreenNodeInfo(
              index = nodes.size,
              className = node.className?.toString()?.substringAfterLast('.') ?: "View",
              text = text,
              contentDescription = desc,
              viewId = viewId,
              bounds = listOf(bounds.left, bounds.top, bounds.right, bounds.bottom),
              isClickable = node.isClickable,
              isEditable = node.isEditable,
              isScrollable = node.isScrollable,
            )
          )
        }
        for (i in 0 until node.childCount) {
          if (nodes.size >= maxNodes) {
            truncated = true
            break
          }
          visit(node.getChild(i))
        }
      }

      visit(root)
      val pkg = root.packageName?.toString().orEmpty().ifBlank { "unknown" }
      ScreenReadResult.Ok(ScreenDump(packageName = pkg, nodes = nodes, truncated = truncated))
    }

  override suspend fun tap(target: String?, x: Float?, y: Float?): ScreenActionResult =
    withContext(Dispatchers.Main) {
      val service =
        McpAccessibilityService.currentService()
          ?: return@withContext ScreenActionResult.Err(NOT_CONNECTED_MESSAGE)
      if (isSensitiveApp(service.rootInActiveWindow?.packageName?.toString())) {
        return@withContext ScreenActionResult.Err(SensitiveScreenGuard.SENSITIVE_APP_MESSAGE)
      }

      if (x != null && y != null) {
        val ok = service.performTapGesture(x, y)
        return@withContext if (ok) {
          ScreenActionResult.Ok("Ketuk koordinat (${x.toInt()}, ${y.toInt()}) berhasil.")
        } else {
          ScreenActionResult.Err("Gagal menjalankan gestur ketuk di koordinat (${x.toInt()}, ${y.toInt()}).")
        }
      }

      val query =
        target?.trim()?.takeIf { it.isNotEmpty() }
          ?: return@withContext ScreenActionResult.Err("Berikan parameter 'target' atau koordinat 'x' dan 'y'.")
      val root =
        service.rootInActiveWindow
          ?: return@withContext ScreenActionResult.Err("Tidak ada jendela aktif.")

      val match =
        findBestMatchingNode(root, query)
          ?: return@withContext ScreenActionResult.Err("Elemen '$query' tidak ditemukan di layar.")

      val clickableNode = findClickableAncestor(match)
      if (clickableNode != null && clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
        return@withContext ScreenActionResult.Ok("Mengetuk elemen '$query'.")
      }

      val rect = Rect()
      match.getBoundsInScreen(rect)
      if (!rect.isEmpty && service.performTapGesture(rect.exactCenterX(), rect.exactCenterY())) {
        return@withContext ScreenActionResult.Ok(
          "Mengetuk elemen '$query' di (${rect.centerX()}, ${rect.centerY()})."
        )
      }
      ScreenActionResult.Err("Elemen '$query' ditemukan tetapi tidak dapat diklik.")
    }

  override suspend fun inputText(text: String, target: String?): ScreenActionResult =
    withContext(Dispatchers.Main) {
      val service =
        McpAccessibilityService.currentService()
          ?: return@withContext ScreenActionResult.Err(NOT_CONNECTED_MESSAGE)
      val root =
        service.rootInActiveWindow
          ?: return@withContext ScreenActionResult.Err("Tidak ada jendela aktif.")
      if (isSensitiveApp(root.packageName?.toString())) {
        return@withContext ScreenActionResult.Err(SensitiveScreenGuard.SENSITIVE_APP_MESSAGE)
      }

      val editableNode =
        if (!target.isNullOrBlank()) {
          val candidate = findBestMatchingNode(root, target.trim())
          if (candidate != null && candidate.isEditable) {
            candidate
          } else {
            findFirstEditableNode(candidate) ?: findFirstEditableNode(root)
          }
        } else {
          root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
            ?: findFirstEditableNode(root)
        }
          ?: return@withContext ScreenActionResult.Err(
            "Tidak ada kolom input teks yang ditemukan di layar."
          )
      if (SensitiveScreenGuard.isSensitiveInputNode(editableNode)) {
        return@withContext ScreenActionResult.Err(SensitiveScreenGuard.PASSWORD_INPUT_MESSAGE)
      }

      editableNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
      val args =
        Bundle().apply {
          putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
      val ok = editableNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
      if (ok) {
        ScreenActionResult.Ok("Teks (${text.length} karakter) berhasil diisi.")
      } else {
        ScreenActionResult.Err("Gagal mengisi teks pada kolom input.")
      }
    }

  override suspend fun scroll(direction: String): ScreenActionResult =
    withContext(Dispatchers.Main) {
      val service =
        McpAccessibilityService.currentService()
          ?: return@withContext ScreenActionResult.Err(NOT_CONNECTED_MESSAGE)
      val normalized = direction.trim().lowercase()
      if (normalized !in setOf("up", "down", "left", "right")) {
        return@withContext ScreenActionResult.Err("Arah gulir harus 'up', 'down', 'left', atau 'right'.")
      }

      val root = service.rootInActiveWindow
      if (isSensitiveApp(root?.packageName?.toString())) {
        return@withContext ScreenActionResult.Err(SensitiveScreenGuard.SENSITIVE_APP_MESSAGE)
      }
      if (root != null && (normalized == "down" || normalized == "up")) {
        val scrollable = findFirstScrollableNode(root)
        val action =
          if (normalized == "down") {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
          } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
          }
        if (scrollable != null && scrollable.performAction(action)) {
          return@withContext ScreenActionResult.Ok("Menggulir ke $normalized.")
        }
      }

      val swiped = service.performSwipeGesture(normalized)
      if (swiped) {
        ScreenActionResult.Ok("Menggulir layar ke $normalized.")
      } else {
        ScreenActionResult.Err("Gagal menggulir layar ke $normalized.")
      }
    }

  override suspend fun globalAction(action: String): ScreenActionResult =
    withContext(Dispatchers.Main) {
      val service =
        McpAccessibilityService.currentService()
          ?: return@withContext ScreenActionResult.Err(NOT_CONNECTED_MESSAGE)
      val actionId =
        when (action.trim().lowercase()) {
          "back" -> AccessibilityService.GLOBAL_ACTION_BACK
          "home" -> AccessibilityService.GLOBAL_ACTION_HOME
          "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
          "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
          "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
          else ->
            return@withContext ScreenActionResult.Err(
              "Aksi global tidak dikenal. Pilih: back, home, recents, notifications, quick_settings."
            )
        }
      if (service.performGlobalAction(actionId)) {
        ScreenActionResult.Ok("Aksi global '$action' dijalankan.")
      } else {
        ScreenActionResult.Err("Gagal menjalankan aksi global '$action'.")
      }
    }

  override suspend fun openApp(appQuery: String): ScreenActionResult =
    withContext(Dispatchers.IO) {
      val query =
        appQuery.trim().takeIf { it.isNotEmpty() }
          ?: return@withContext ScreenActionResult.Err("Parameter 'app' wajib diisi.")
      val pm = appContext.packageManager

      // First try direct package name
      pm.getLaunchIntentForPackage(query)?.let { directIntent ->
        if (isSensitiveApp(query)) {
          return@withContext ScreenActionResult.Err(SensitiveScreenGuard.SENSITIVE_APP_MESSAGE)
        }
        directIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appContext.startActivity(directIntent)
        return@withContext ScreenActionResult.Ok("Membuka aplikasi '$query'.")
      }

      // Search launcher activities matching app label or package
      val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
      val resolveInfos =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
          @Suppress("DEPRECATION")
          pm.queryIntentActivities(launcherIntent, 0)
        }

      val exact =
        resolveInfos.firstOrNull { info ->
          val label = info.loadLabel(pm).toString()
          label.equals(query, ignoreCase = true) ||
            info.activityInfo.packageName.equals(query, ignoreCase = true)
        }
      val partial =
        exact
          ?: resolveInfos.firstOrNull { info ->
            val label = info.loadLabel(pm).toString()
            label.contains(query, ignoreCase = true) ||
              info.activityInfo.packageName.contains(query, ignoreCase = true)
          }

      if (partial == null) {
        return@withContext ScreenActionResult.Err("Aplikasi '$query' tidak ditemukan.")
      }

      val targetPkg = partial.activityInfo.packageName
      if (SensitiveScreenGuard.isSensitiveApp(targetPkg, partial.loadLabel(pm).toString())) {
        return@withContext ScreenActionResult.Err(SensitiveScreenGuard.SENSITIVE_APP_MESSAGE)
      }
      val launchIntent =
        pm.getLaunchIntentForPackage(targetPkg)?.apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return@withContext ScreenActionResult.Err("Aplikasi '$targetPkg' tidak bisa diluncurkan.")

      appContext.startActivity(launchIntent)
      val appLabel = partial.loadLabel(pm).toString()
      ScreenActionResult.Ok("Membuka $appLabel ($targetPkg).")
    }

  private fun findBestMatchingNode(
    root: AccessibilityNodeInfo,
    query: String,
  ): AccessibilityNodeInfo? {
    val allNodes = mutableListOf<AccessibilityNodeInfo>()
    fun collect(node: AccessibilityNodeInfo?) {
      if (node == null) return
      if (node.isVisibleToUser) {
        allNodes.add(node)
      }
      for (i in 0 until node.childCount) {
        collect(node.getChild(i))
      }
    }
    collect(root)

    // Priority 1: exact viewId match
    allNodes.firstOrNull { node ->
      val vid = node.viewIdResourceName ?: return@firstOrNull false
      vid.equals(query, ignoreCase = true) || vid.endsWith("/$query", ignoreCase = true)
    }?.let { return it }

    // Priority 2: exact text or contentDescription match
    allNodes.firstOrNull { node ->
      node.text?.toString()?.trim()?.equals(query, ignoreCase = true) == true ||
        node.contentDescription?.toString()?.trim()?.equals(query, ignoreCase = true) == true
    }?.let { return it }

    // Priority 3: substring match
    return allNodes.firstOrNull { node ->
      node.text?.toString()?.contains(query, ignoreCase = true) == true ||
        node.contentDescription?.toString()?.contains(query, ignoreCase = true) == true
    }
  }

  private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    var current: AccessibilityNodeInfo? = node
    var depth = 0
    while (current != null && depth < 5) {
      if (current.isClickable) return current
      current = current.parent
      depth++
    }
    return null
  }

  private fun findFirstEditableNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
    if (root == null) return null
    if (root.isVisibleToUser && root.isEditable) return root
    for (i in 0 until root.childCount) {
      findFirstEditableNode(root.getChild(i))?.let { return it }
    }
    return null
  }

  private fun findFirstScrollableNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
    if (root == null) return null
    if (root.isVisibleToUser && root.isScrollable) return root
    for (i in 0 until root.childCount) {
      findFirstScrollableNode(root.getChild(i))?.let { return it }
    }
    return null
  }

  companion object {
    const val NOT_CONNECTED_MESSAGE =
      "Layanan Aksesibilitas McpBase belum aktif. Buka Pengaturan → Akses sistem → Aksesibilitas (Layar) untuk mengaktifkannya."
  }
}
