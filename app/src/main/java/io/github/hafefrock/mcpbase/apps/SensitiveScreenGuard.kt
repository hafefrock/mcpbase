package io.github.hafefrock.mcpbase.apps

import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Aturan penyamaran untuk tool Screen: hanya kolom sandi dan aplikasi bank.
 * Tambahkan nama yang terlewat di [bankSegments] atau [bankLabels].
 */
object SensitiveScreenGuard {
  const val PASSWORD_MASK = "[DISAMARKAN: kolom sandi]"
  const val BANK_MESSAGE = "Layar aplikasi bank disamarkan demi keamanan. Aksi ini ditolak."
  const val PASSWORD_INPUT_MESSAGE = "Kolom sandi tidak boleh diisi lewat AI. Aksi ini ditolak."

  // Cocok jika salah satu segmen nama paket (dipisah titik) sama persis dengan isi daftar ini.
  private val bankSegments =
    setOf(
      "bca", "bcadigital", "bri", "brimo", "bni", "bmri", "mandiri", "livin", "bsm", "bsi",
      "btn", "btpn", "jenius", "cimb", "cimbniaga", "octo", "jago", "permata", "danamon",
      "ocbc", "nisp", "maybank", "panin", "seabank",
    )

  // Cocok jika nama aplikasi (label) mengandung salah satu dari ini, atau kata utuh "bank".
  private val bankLabels =
    listOf("livin", "brimo", "bca mobile", "m-bca", "bni mobile", "bsi mobile", "octo mobile", "jenius")

  private val bankWord = Regex("\\bbank\\b")

  fun isBankPackage(packageName: String?, label: String? = null): Boolean {
    val pkg = packageName?.trim()?.lowercase().orEmpty()
    if (pkg.isNotEmpty()) {
      if (pkg.contains("bank")) return true
      if (pkg.split('.').any { it in bankSegments }) return true
    }
    val name = label?.trim()?.lowercase().orEmpty()
    if (name.isNotEmpty()) {
      if (bankWord.containsMatchIn(name)) return true
      if (bankLabels.any { name.contains(it) }) return true
    }
    return false
  }

  fun isPasswordInputType(inputType: Int): Boolean {
    val cls = inputType and InputType.TYPE_MASK_CLASS
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    return when (cls) {
      InputType.TYPE_CLASS_TEXT ->
        variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
          variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
          variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
      InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
      else -> false
    }
  }

  fun isPasswordNode(node: AccessibilityNodeInfo): Boolean =
    node.isPassword || isPasswordInputType(node.inputType)
}
