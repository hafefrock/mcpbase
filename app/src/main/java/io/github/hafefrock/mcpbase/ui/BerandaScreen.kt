package io.github.hafefrock.mcpbase.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hafefrock.mcpbase.R
import io.github.hafefrock.mcpbase.server.ServerStatus
import io.github.hafefrock.mcpbase.tunnel.TunnelState
import io.github.hafefrock.mcpbase.ui.theme.AppTheme
import io.github.hafefrock.mcpbase.ui.theme.CyberShapes
import io.github.hafefrock.mcpbase.ui.theme.JetBrainsMonoFontFamily
import io.github.hafefrock.mcpbase.ui.theme.LocalAppTheme
import io.github.hafefrock.mcpbase.ui.theme.cyberReticleFrame
import io.github.hafefrock.mcpbase.ui.theme.themeAtmosphereBackground
import io.github.hafefrock.mcpbase.ui.theme.themeCardAccents

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BerandaScreen(
  uiState: McpBaseUiState,
  onTogglePower: (Boolean) -> Unit,
  onCopyPublicUrl: (String) -> Unit,
  onCopyPreset: (ClientSetupPreset) -> Unit,
  onTestConnection: () -> Unit,
) {
  val colorScheme = MaterialTheme.colorScheme
  val theme = LocalAppTheme.current
  val isCyberpunk = theme == AppTheme.CYBERPUNK
  val isHacker = theme == AppTheme.HACKER
  val isStylized = isCyberpunk || isHacker
  var showSetupSheet by remember { mutableStateOf(false) }

  val isServerActive =
    uiState.serverState.status == ServerStatus.RUNNING ||
      uiState.serverState.status == ServerStatus.STARTING

  val activeToolCount = remember(uiState.apps) {
    uiState.apps.filter { it.isActive }.sumOf { it.tools.size }
  }

  val statusTitle =
    when (uiState.serverState.status) {
      ServerStatus.RUNNING -> stringResource(R.string.beranda_status_running)
      ServerStatus.STARTING -> stringResource(R.string.beranda_status_starting)
      ServerStatus.STOPPED -> stringResource(R.string.beranda_status_stopped)
      ServerStatus.ERROR -> stringResource(R.string.beranda_status_error)
    }

  val statusSubtitle =
    when {
      uiState.serverState.status == ServerStatus.ERROR ->
        uiState.serverState.errorMessage ?: stringResource(R.string.beranda_sub_stopped)
      !isServerActive -> stringResource(R.string.beranda_sub_stopped)
      uiState.tunnelState is TunnelState.Running -> stringResource(R.string.beranda_sub_connected)
      uiState.tunnelState is TunnelState.Starting -> stringResource(R.string.beranda_sub_connecting)
      uiState.tunnelState is TunnelState.Error -> stringResource(R.string.beranda_sub_tunnel_error)
      else -> stringResource(R.string.beranda_sub_local)
    }

  val publicUrl = (uiState.tunnelState as? TunnelState.Running)?.publicUrl
  val displayUrl =
    publicUrl?.removePrefix("https://")?.removePrefix("http://")
      ?: stringResource(R.string.beranda_no_public_url)

  val powerFill by
    animateColorAsState(
      targetValue = if (isServerActive) colorScheme.primaryContainer else colorScheme.surface,
      animationSpec = spring(),
      label = "powerFill",
    )
  val powerBorder by
    animateColorAsState(
      targetValue =
        when {
          uiState.serverState.status == ServerStatus.ERROR -> colorScheme.error
          isServerActive -> colorScheme.primary
          else -> colorScheme.outline
        },
      animationSpec = spring(),
      label = "powerBorder",
    )
  val powerIconTint by
    animateColorAsState(
      targetValue =
        when {
          uiState.serverState.status == ServerStatus.ERROR -> colorScheme.error
          isServerActive -> colorScheme.primary
          else -> colorScheme.onSurfaceVariant
        },
      animationSpec = spring(),
      label = "powerIconTint",
    )

  val hudRotation =
    if (isCyberpunk && isServerActive) {
      val transition = rememberInfiniteTransition(label = "cyberHudRotation")
      val animated by
        transition.animateFloat(
          initialValue = 0f,
          targetValue = 360f,
          animationSpec =
            infiniteRepeatable(
              animation = tween(durationMillis = 8000, easing = LinearEasing),
              repeatMode = RepeatMode.Restart,
            ),
          label = "hudAngle",
        )
      animated
    } else {
      0f
    }

  val matrixPhase =
    if (isHacker) {
      val transition = rememberInfiniteTransition(label = "hackerMatrixRain")
      val animated by
        transition.animateFloat(
          initialValue = 0f,
          targetValue = 1.25f,
          animationSpec =
            infiniteRepeatable(
              animation = tween(durationMillis = 5500, easing = LinearEasing),
              repeatMode = RepeatMode.Restart,
            ),
          label = "matrixPhase",
        )
      animated
    } else {
      0.25f
    }

  val cursorVisible =
    if (isHacker) {
      val transition = rememberInfiniteTransition(label = "hackerCursor")
      val blink by
        transition.animateFloat(
          initialValue = 0f,
          targetValue = 1f,
          animationSpec =
            infiniteRepeatable(
              animation = tween(durationMillis = 550, easing = LinearEasing),
              repeatMode = RepeatMode.Reverse,
            ),
          label = "cursorBlink",
        )
      blink >= 0.45f
    } else {
      false
    }

  BoxWithConstraints(
    modifier =
      Modifier.fillMaxSize().themeAtmosphereBackground(
        theme = theme,
        colorScheme = colorScheme,
        activeBoost = isServerActive,
        matrixPhase = matrixPhase,
      ),
    contentAlignment = Alignment.Center,
  ) {
    // Layar awal tidak boleh bisa digulir: pada layar pendek, ukuran dan jarak dikecilkan.
    val compact = maxHeight < 700.dp
    Column(
      modifier =
        Modifier.fillMaxSize()
          .widthIn(max = 560.dp)
          .padding(horizontal = 24.dp, vertical = if (compact) 8.dp else 20.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.SpaceBetween,
    ) {
      when (theme) {
        AppTheme.DEFAULT ->
          Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleMedium,
            color = colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
          )
        AppTheme.CYBERPUNK ->
          CyberTelemetryHeader(
            port = uiState.serverState.port,
            activeTools = activeToolCount,
            isServerActive = isServerActive,
          )
        AppTheme.HACKER ->
          HackerTerminalHeader(
            port = uiState.serverState.port,
            activeTools = activeToolCount,
            isServerActive = isServerActive,
            cursorVisible = cursorVisible,
          )
      }

      Spacer(modifier = Modifier.height(if (compact) 8.dp else 24.dp))

      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth(),
      ) {
        when (theme) {
          AppTheme.DEFAULT ->
            Surface(
              onClick = { onTogglePower(!isServerActive) },
              shape = CircleShape,
              color = powerFill,
              border = BorderStroke(1.5.dp, powerBorder),
              modifier = Modifier.size(if (compact) 128.dp else 180.dp).testTag("power_toggle_button"),
            ) {
              Box(contentAlignment = Alignment.Center) {
                Icon(
                  imageVector = Icons.Rounded.PowerSettingsNew,
                  contentDescription = stringResource(R.string.cd_power_button),
                  tint = powerIconTint,
                  modifier = Modifier.size(64.dp),
                )
              }
            }

          AppTheme.CYBERPUNK ->
            Box(
              contentAlignment = Alignment.Center,
              modifier =
                Modifier.size(if (compact) 160.dp else 214.dp).cyberReticleFrame(
                  enabled = true,
                  primaryColor = powerBorder,
                  secondaryColor = colorScheme.secondary,
                  rotationDegrees = hudRotation,
                  isActive = isServerActive,
                ),
            ) {
              Surface(
                onClick = { onTogglePower(!isServerActive) },
                shape = CutCornerShape(42.dp),
                color = powerFill,
                border = BorderStroke(2.dp, powerBorder),
                modifier = Modifier.size(if (compact) 120.dp else 164.dp).testTag("power_toggle_button"),
              ) {
                Box(contentAlignment = Alignment.Center) {
                  Icon(
                    imageVector = Icons.Rounded.PowerSettingsNew,
                    contentDescription = stringResource(R.string.cd_power_button),
                    tint = powerIconTint,
                    modifier = Modifier.size(58.dp),
                  )
                }
              }
            }

          AppTheme.HACKER ->
            Surface(
              onClick = { onTogglePower(!isServerActive) },
              shape = RoundedCornerShape(3.dp),
              color = powerFill,
              border = BorderStroke(1.5.dp, powerBorder),
              modifier = Modifier.width(if (compact) 190.dp else 216.dp)
                .height(if (compact) 120.dp else 164.dp)
                .testTag("power_toggle_button"),
            ) {
              Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
              ) {
                Row(
                  modifier =
                    Modifier.fillMaxWidth()
                      .background(colorScheme.surfaceVariant)
                      .padding(horizontal = 10.dp, vertical = 6.dp),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text(
                    text = "mcpd.service",
                    style =
                      MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                      ),
                    color = colorScheme.onSurfaceVariant,
                  )
                  Text(
                    text = if (isServerActive) "[UP]" else "[DOWN]",
                    style =
                      MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                      ),
                    color = if (isServerActive) colorScheme.primary else colorScheme.onSurfaceVariant,
                  )
                }

                Box(
                  modifier = Modifier.fillMaxWidth().weight(1f),
                  contentAlignment = Alignment.Center,
                ) {
                  Icon(
                    imageVector = Icons.Rounded.PowerSettingsNew,
                    contentDescription = stringResource(R.string.cd_power_button),
                    tint = powerIconTint,
                    modifier = Modifier.size(52.dp),
                  )
                }

                val cmdText = if (isServerActive) "$ kill -TERM mcpd" else "$ ./mcpd --daemon"
                val cursorSuffix = if (cursorVisible) "_" else " "
                Text(
                  text = "$cmdText$cursorSuffix",
                  style =
                    MaterialTheme.typography.labelSmall.copy(
                      fontFamily = JetBrainsMonoFontFamily,
                    ),
                  color = if (isServerActive) colorScheme.primary else colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                )
              }
            }
        }

        Spacer(modifier = Modifier.height(if (compact) 14.dp else 28.dp))

        val formattedStatusTitle =
          when (theme) {
            AppTheme.DEFAULT -> statusTitle
            AppTheme.CYBERPUNK -> "// ${statusTitle.uppercase()}"
            AppTheme.HACKER -> "[ ${statusTitle.uppercase()} ]"
          }
        Text(
          text = formattedStatusTitle,
          style =
            if (isStylized) {
              MaterialTheme.typography.headlineMedium.copy(
                fontFamily = JetBrainsMonoFontFamily,
                letterSpacing = 1.6.sp,
              )
            } else {
              MaterialTheme.typography.headlineLarge
            },
          color = if (isStylized && isServerActive) colorScheme.primary else colorScheme.onSurface,
          textAlign = TextAlign.Center,
          modifier = Modifier.testTag("beranda_status_text"),
        )

        Spacer(modifier = Modifier.height(6.dp))

        val formattedSubtitle =
          when (theme) {
            AppTheme.DEFAULT -> statusSubtitle
            AppTheme.CYBERPUNK -> "> $statusSubtitle"
            AppTheme.HACKER -> "$ $statusSubtitle"
          }
        Text(
          text = formattedSubtitle,
          style =
            if (isStylized) {
              MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily)
            } else {
              MaterialTheme.typography.bodyMedium
            },
          color = colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          textAlign = TextAlign.Center,
          modifier = Modifier.testTag("beranda_subtitle_text"),
        )

        Spacer(modifier = Modifier.height(if (compact) 14.dp else 28.dp))

        val pillShape = CyberShapes.pill(theme)
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .heightIn(min = 56.dp)
              .clip(pillShape)
              .background(colorScheme.surface)
              .border(1.dp, colorScheme.outline, pillShape)
              .themeCardAccents(
                theme = theme,
                primaryAccent = colorScheme.primary,
                secondaryAccent = colorScheme.secondary,
              )
              .padding(start = 20.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = if (isHacker && publicUrl != null) "url> $displayUrl" else displayUrl,
            style =
              MaterialTheme.typography.bodyMedium.copy(
                fontFamily =
                  if (publicUrl != null || isStylized) {
                    JetBrainsMonoFontFamily
                  } else {
                    MaterialTheme.typography.bodyMedium.fontFamily
                  },
              ),
            color = if (publicUrl != null) colorScheme.onSurface else colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 8.dp).testTag("public_url_pill_text"),
          )

          IconButton(
            onClick = { publicUrl?.let(onCopyPublicUrl) },
            enabled = publicUrl != null,
            modifier =
              Modifier.minimumInteractiveComponentSize()
                .size(44.dp)
                .clip(
                  when (theme) {
                    AppTheme.DEFAULT -> CircleShape
                    AppTheme.CYBERPUNK -> CutCornerShape(8.dp)
                    AppTheme.HACKER -> RoundedCornerShape(2.dp)
                  },
                )
                .background(colorScheme.surfaceVariant)
                .testTag("copy_public_url_button"),
          ) {
            Icon(
              imageVector = Icons.Rounded.ContentCopy,
              contentDescription = stringResource(R.string.cd_copy_url),
              tint =
                if (publicUrl != null) {
                  if (isStylized) colorScheme.primary else colorScheme.onSurface
                } else {
                  colorScheme.onSurfaceVariant
                },
              modifier = Modifier.size(18.dp),
            )
          }
        }

        Spacer(modifier = Modifier.height(16.dp))

        val setupLabel = stringResource(R.string.beranda_copy_setup_button)
        Button(
          onClick = { showSetupSheet = true },
          shape = CyberShapes.button(theme),
          colors =
            ButtonDefaults.buttonColors(
              containerColor = colorScheme.primary,
              contentColor = colorScheme.onPrimary,
            ),
          modifier = Modifier.fillMaxWidth().height(54.dp).testTag("copy_setup_button"),
        ) {
          Text(
            text =
              when (theme) {
                AppTheme.DEFAULT -> setupLabel
                AppTheme.CYBERPUNK -> "> ${setupLabel.uppercase()}"
                AppTheme.HACKER -> "$ ./${setupLabel.lowercase().replace(' ', '_')}"
              },
            style =
              if (isStylized) {
                MaterialTheme.typography.labelLarge.copy(
                  fontFamily = JetBrainsMonoFontFamily,
                  letterSpacing = 1.sp,
                )
              } else {
                MaterialTheme.typography.labelLarge
              },
            fontWeight = FontWeight.SemiBold,
          )
        }

        Spacer(modifier = Modifier.height(10.dp))

        val testLabel = stringResource(R.string.beranda_test_connection)
        TextButton(
          onClick = onTestConnection,
          shape = CyberShapes.button(theme),
          modifier = Modifier.heightIn(min = 48.dp).testTag("test_connection_button"),
        ) {
          Text(
            text =
              when (theme) {
                AppTheme.DEFAULT -> testLabel
                AppTheme.CYBERPUNK -> "[ ${testLabel.uppercase()} ]"
                AppTheme.HACKER -> "[ ./${testLabel.lowercase().replace(' ', '_')} ]"
              },
            style =
              if (isStylized) {
                MaterialTheme.typography.bodyMedium.copy(
                  fontFamily = JetBrainsMonoFontFamily,
                  letterSpacing = 0.8.sp,
                )
              } else {
                MaterialTheme.typography.bodyMedium
              },
            color =
              when (theme) {
                AppTheme.DEFAULT -> colorScheme.onSurfaceVariant
                AppTheme.CYBERPUNK -> colorScheme.secondary
                AppTheme.HACKER -> colorScheme.primary
              },
          )
        }

        AnimatedVisibility(visible = uiState.connectionTestResult != null) {
          val testResult = uiState.connectionTestResult
          val (text, color) =
            when (testResult) {
              ConnectionTestResult.Testing ->
                stringResource(R.string.beranda_testing_connection) to colorScheme.onSurfaceVariant
              is ConnectionTestResult.Success ->
                "OK · ${testResult.toolCount} tools aktif" to colorScheme.primary
              is ConnectionTestResult.Failure -> testResult.message to colorScheme.error
              null -> "" to colorScheme.onSurfaceVariant
            }
          Text(
            text = text,
            style =
              if (isStylized) {
                MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily)
              } else {
                MaterialTheme.typography.bodySmall
              },
            color = color,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp).testTag("test_connection_result"),
          )
        }
      }

      Spacer(modifier = Modifier.height(16.dp))
    }
  }

  if (showSetupSheet) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
      onDismissRequest = { showSetupSheet = false },
      sheetState = sheetState,
      shape = CyberShapes.sheet(theme),
      containerColor = colorScheme.surface,
      contentColor = colorScheme.onSurface,
      dragHandle = {
        BottomSheetDefaults.DragHandle(
          color = if (isStylized) colorScheme.primary.copy(alpha = 0.6f) else colorScheme.outline,
        )
      },
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
      ) {
        val sheetTitle = stringResource(R.string.sheet_title)
        Text(
          text =
            when (theme) {
              AppTheme.DEFAULT -> sheetTitle
              AppTheme.CYBERPUNK -> "// ${sheetTitle.uppercase()}"
              AppTheme.HACKER -> "# $sheetTitle"
            },
          style =
            if (isStylized) {
              MaterialTheme.typography.titleMedium.copy(
                fontFamily = JetBrainsMonoFontFamily,
                letterSpacing = 1.sp,
              )
            } else {
              MaterialTheme.typography.titleLarge
            },
          color = if (isStylized) colorScheme.primary else colorScheme.onSurface,
          modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )

        Spacer(modifier = Modifier.height(4.dp))

        PresetRow(
          title = stringResource(R.string.sheet_claude_title),
          subtitle = stringResource(R.string.sheet_claude_desc),
          tag = "preset_claude_row",
          theme = theme,
          onClick = {
            onCopyPreset(ClientSetupPreset.CLAUDE)
            showSetupSheet = false
          },
        )
        HorizontalDivider(
          color = colorScheme.outline,
          modifier = Modifier.padding(horizontal = 24.dp),
        )

        PresetRow(
          title = stringResource(R.string.sheet_chatgpt_title),
          subtitle = stringResource(R.string.sheet_chatgpt_desc),
          tag = "preset_chatgpt_row",
          theme = theme,
          onClick = {
            onCopyPreset(ClientSetupPreset.CHATGPT)
            showSetupSheet = false
          },
        )
        HorizontalDivider(
          color = colorScheme.outline,
          modifier = Modifier.padding(horizontal = 24.dp),
        )

        PresetRow(
          title = stringResource(R.string.sheet_gemini_title),
          subtitle = stringResource(R.string.sheet_gemini_desc),
          tag = "preset_gemini_row",
          theme = theme,
          onClick = {
            onCopyPreset(ClientSetupPreset.GEMINI)
            showSetupSheet = false
          },
        )
        HorizontalDivider(
          color = colorScheme.outline,
          modifier = Modifier.padding(horizontal = 24.dp),
        )

        PresetRow(
          title = stringResource(R.string.sheet_json_title),
          subtitle = stringResource(R.string.sheet_json_desc),
          tag = "preset_json_row",
          theme = theme,
          onClick = {
            onCopyPreset(ClientSetupPreset.GENERIC_JSON)
            showSetupSheet = false
          },
        )

        Spacer(modifier = Modifier.height(16.dp))

        Text(
          text = stringResource(R.string.sheet_footer_note),
          style = MaterialTheme.typography.bodySmall,
          color = colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 24.dp),
        )
      }
    }
  }
}

@Composable
private fun CyberTelemetryHeader(
  port: Int,
  activeTools: Int,
  isServerActive: Boolean,
) {
  val colorScheme = MaterialTheme.colorScheme
  val shape = CutCornerShape(topStart = 10.dp, bottomEnd = 10.dp, topEnd = 2.dp, bottomStart = 2.dp)
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clip(shape)
        .background(colorScheme.surface)
        .border(1.dp, colorScheme.outline, shape)
        .padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Box(
        modifier =
          Modifier.size(8.dp)
            .clip(CutCornerShape(2.dp))
            .background(if (isServerActive) colorScheme.primary else colorScheme.secondary),
      )
      Spacer(modifier = Modifier.width(8.dp))
      Text(
        text = "SYS // ${stringResource(R.string.app_name).uppercase()}",
        style =
          MaterialTheme.typography.labelMedium.copy(
            fontFamily = JetBrainsMonoFontFamily,
            letterSpacing = 1.sp,
          ),
        color = colorScheme.onSurface,
      )
    }

    Text(
      text = "PORT:$port · TOOLS:$activeTools",
      style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
      color = if (isServerActive) colorScheme.primary else colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun HackerTerminalHeader(
  port: Int,
  activeTools: Int,
  isServerActive: Boolean,
  cursorVisible: Boolean,
) {
  val colorScheme = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(3.dp)
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clip(shape)
        .background(colorScheme.surface)
        .border(1.dp, colorScheme.outline, shape)
        .padding(horizontal = 12.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = "root@mcpbase:~#${if (cursorVisible) "_" else " "}",
      style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
      color = colorScheme.primary,
    )
    Text(
      text = "127.0.0.1:$port | tools=$activeTools",
      style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
      color = if (isServerActive) colorScheme.secondary else colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun PresetRow(
  title: String,
  subtitle: String,
  tag: String,
  theme: AppTheme,
  onClick: () -> Unit,
) {
  val colorScheme = MaterialTheme.colorScheme
  val isStylized = theme != AppTheme.DEFAULT
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .heightIn(min = 64.dp)
        .clickable(onClick = onClick)
        .padding(horizontal = 24.dp, vertical = 12.dp)
        .testTag(tag),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    if (theme == AppTheme.CYBERPUNK) {
      Box(
        modifier =
          Modifier.width(3.dp)
            .height(30.dp)
            .background(colorScheme.secondary),
      )
      Spacer(modifier = Modifier.width(12.dp))
    } else if (theme == AppTheme.HACKER) {
      Text(
        text = ">",
        style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFontFamily),
        color = colorScheme.primary,
      )
      Spacer(modifier = Modifier.width(10.dp))
    }
    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
      Text(
        text =
          when (theme) {
            AppTheme.DEFAULT -> title
            AppTheme.CYBERPUNK -> title.uppercase()
            AppTheme.HACKER -> title.lowercase()
          },
        style =
          if (isStylized) {
            MaterialTheme.typography.titleMedium.copy(
              fontFamily = JetBrainsMonoFontFamily,
              letterSpacing = 0.6.sp,
            )
          } else {
            MaterialTheme.typography.titleMedium
          },
        color = colorScheme.onSurface,
      )
      Spacer(modifier = Modifier.height(2.dp))
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = colorScheme.onSurfaceVariant,
      )
    }
    Icon(
      imageVector = Icons.Rounded.ContentCopy,
      contentDescription = stringResource(R.string.cd_copy_preset),
      tint = if (isStylized) colorScheme.primary else colorScheme.onSurfaceVariant,
      modifier = Modifier.size(20.dp),
    )
  }
}
