package io.github.hafefrock.mcpbase

import android.text.InputType
import io.github.hafefrock.mcpbase.apps.SensitiveScreenGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveScreenGuardTest {
  @Test
  fun bankPackagesAreDetected() {
    assertTrue(SensitiveScreenGuard.isBankPackage("id.bmri.livin"))
    assertTrue(SensitiveScreenGuard.isBankPackage("id.co.bri.brimo"))
    assertTrue(SensitiveScreenGuard.isBankPackage("src.com.bni"))
    assertTrue(SensitiveScreenGuard.isBankPackage("com.bca"))
    assertTrue(SensitiveScreenGuard.isBankPackage("com.contoh.mobilebanking"))
  }

  @Test
  fun bankDetectedFromLabel() {
    assertTrue(SensitiveScreenGuard.isBankPackage("com.contoh.app", "Bank Contoh"))
    assertTrue(SensitiveScreenGuard.isBankPackage("com.contoh.app", "Livin' by Mandiri"))
  }

  @Test
  fun ordinaryAppsAreNotBanks() {
    assertFalse(SensitiveScreenGuard.isBankPackage("com.android.chrome", "Chrome"))
    assertFalse(SensitiveScreenGuard.isBankPackage("com.whatsapp", "WhatsApp"))
    assertFalse(SensitiveScreenGuard.isBankPackage(null, null))
    assertFalse(SensitiveScreenGuard.isBankPackage("com.contoh.bridge", "Bridge"))
  }

  @Test
  fun credentialAppsAreSensitive() {
    assertTrue(SensitiveScreenGuard.isSensitiveApp("com.google.android.apps.authenticator2"))
    assertTrue(SensitiveScreenGuard.isSensitiveApp("com.example.bitwarden"))
    assertTrue(SensitiveScreenGuard.isSensitiveApp("com.example.app", "Password Manager"))
    assertFalse(SensitiveScreenGuard.isSensitiveApp("com.android.chrome", "Chrome"))
  }

  @Test
  fun passwordInputTypesAreDetected() {
    assertTrue(
      SensitiveScreenGuard.isPasswordInputType(
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
      )
    )
    assertTrue(
      SensitiveScreenGuard.isPasswordInputType(
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
      )
    )
    assertTrue(
      SensitiveScreenGuard.isPasswordInputType(
        InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
      )
    )
    assertFalse(SensitiveScreenGuard.isPasswordInputType(InputType.TYPE_CLASS_TEXT))
    assertFalse(
      SensitiveScreenGuard.isPasswordInputType(
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
      )
    )
  }

  @Test
  fun sensitiveInputMetadataIsDetected() {
    assertTrue(SensitiveScreenGuard.isSensitiveInputMetadata(InputType.TYPE_CLASS_TEXT, "OTP code", null, null))
    assertTrue(SensitiveScreenGuard.isSensitiveInputMetadata(InputType.TYPE_CLASS_NUMBER, null, "CVV", null))
    assertTrue(SensitiveScreenGuard.isSensitiveInputMetadata(InputType.TYPE_CLASS_NUMBER, null, null, "payment_pin"))
    assertTrue(SensitiveScreenGuard.isSensitiveInputMetadata(InputType.TYPE_CLASS_TEXT, "verification code", null, null))
    assertFalse(SensitiveScreenGuard.isSensitiveInputMetadata(InputType.TYPE_CLASS_TEXT, "Search", null, "search_box"))
  }
}
