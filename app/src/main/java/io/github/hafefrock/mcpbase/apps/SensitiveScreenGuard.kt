package io.github.hafefrock.mcpbase.apps

import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Aturan penyamaran untuk tool Screen: aplikasi finansial/credential dan field rahasia.
 * Daftar ini sengaja konservatif agar operasi pada aplikasi biasa tetap dapat digunakan.
 */
object SensitiveScreenGuard {
  const val PASSWORD_MASK = "[DISAMARKAN: kolom sandi]"
  const val BANK_MESSAGE = "Layar aplikasi bank disamarkan demi keamanan. Aksi ini ditolak."
  const val PASSWORD_INPUT_MESSAGE = "Kolom sandi tidak boleh diisi lewat AI. Aksi ini ditolak."
  const val SENSITIVE_APP_MESSAGE = "Layar aplikasi sensitif disamarkan demi keamanan. Aksi ini ditolak."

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

  private val sensitiveSegments =
    setOf(
      "authenticator", "authenticator2", "authy", "bitwarden", "keepass", "1password",
      "lastpass", "dashlane", "duo",
    )

  private val sensitiveLabels =
    listOf("authenticator", "password manager", "bitwarden", "1password", "lastpass", "keepass", "authy")

  private val bankWord = Regex("\\bbank\\b")
  private val sensitiveInputHint =
    Regex(
      "(?:^|[^a-z0-9])(?:otp|one[- ]time|verification|security|passcode|pin|cvv|cvc)(?:$|[^a-z0-9])",
      RegexOption.IGNORE_CASE,
    )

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

  fun isSensitiveApp(packageName: String?, label: String? = null): Boolean {
    if (isBankPackage(packageName, label)) return true
    val pkg = packageName?.trim()?.lowercase().orEmpty()
    if (pkg.split('.').any { it in sensitiveSegments }) return true
    val name = label?.trim()?.lowercase().orEmpty()
    return sensitiveLabels.any { name.contains(it) }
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

  fun isSensitiveInputMetadata(
    inputType: Int,
    hintText: String?,
    contentDescription: String?,
    viewId: String?,
  ): Boolean {
    if (isPasswordInputType(inputType)) return true
    return listOf(hintText, contentDescription, viewId).any { value ->
      value?.let(sensitiveInputHint::containsMatchIn) == true
    }
  }

  fun isSensitiveInputNode(node: AccessibilityNodeInfo): Boolean =
    isPasswordNode(node) ||
      isSensitiveInputMetadata(
        inputType = node.inputType,
        hintText = node.hintText?.toString(),
        contentDescription = node.contentDescription?.toString(),
        viewId = node.viewIdResourceName,
      )
}
