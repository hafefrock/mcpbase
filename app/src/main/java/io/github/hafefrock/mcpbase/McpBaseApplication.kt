package io.github.hafefrock.mcpbase

import android.app.Application
import io.github.hafefrock.mcpbase.tunnel.AndroidSecurityProviders

class McpBaseApplication : Application() {
  lateinit var container: McpBaseContainer
    private set

  override fun onCreate() {
    super.onCreate()
    AndroidSecurityProviders.ensureFullBouncyCastle()
    container = McpBaseContainer(this)
  }
}
