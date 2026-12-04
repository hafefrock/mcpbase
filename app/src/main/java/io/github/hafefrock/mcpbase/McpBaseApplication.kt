package io.github.hafefrock.mcpbase

import android.app.Application

class McpBaseApplication : Application() {
  lateinit var container: McpBaseContainer
    private set

  override fun onCreate() {
    super.onCreate()
    container = McpBaseContainer(this)
  }
}
