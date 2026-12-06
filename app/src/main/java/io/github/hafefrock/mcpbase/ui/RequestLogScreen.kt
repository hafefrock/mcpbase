package io.github.hafefrock.mcpbase.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hafefrock.mcpbase.R
import io.github.hafefrock.mcpbase.server.RequestLogEntry
import io.github.hafefrock.mcpbase.server.RequestOutcome
import io.github.hafefrock.mcpbase.ui.theme.AppTheme
import io.github.hafefrock.mcpbase.ui.theme.CyberShapes
import io.github.hafefrock.mcpbase.ui.theme.JetBrainsMonoFontFamily
import io.github.hafefrock.mcpbase.ui.theme.LocalAppTheme
import io.github.hafefrock.mcpbase.ui.theme.themeAtmosphereBackground
import io.github.hafefrock.mcpbase.ui.theme.themeCardAccents

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RequestLogScreen(
  logs: List<RequestLogEntry>,
  onBack: () -> Unit,
) {
  BackHandler(onBack = onBack)
  val colorScheme = MaterialTheme.colorScheme
  val theme = LocalAppTheme.current
  val isCyberpunk = theme == AppTheme.CYBERPUNK
  val isHacker = theme == AppTheme.HACKER
  val isStylized = isCyberpunk || isHacker

  Scaffold(
    containerColor = colorScheme.background,
    topBar = {
      TopAppBar(
        colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = if (isStylized) colorScheme.surface else colorScheme.background,
            titleContentColor = if (isStylized) colorScheme.primary else colorScheme.onSurface,
            navigationIconContentColor = colorScheme.onSurface,
          ),
        title = {
          val logTitle = stringResource(R.string.log_screen_title)
          Text(
            text =
              when (theme) {
                AppTheme.DEFAULT -> logTitle
                AppTheme.CYBERPUNK -> "// ${logTitle.uppercase()}"
                AppTheme.HACKER -> "# ${logTitle.lowercase()}"
              },
            style =
              if (isStylized) {
                MaterialTheme.typography.titleLarge.copy(
                  fontFamily = JetBrainsMonoFontFamily,
                  letterSpacing = if (isCyberpunk) 1.sp else 0.6.sp,
                )
              } else {
                MaterialTheme.typography.titleLarge
              },
          )
        },
        navigationIcon = {
          IconButton(
            onClick = onBack,
            modifier = Modifier.minimumInteractiveComponentSize().testTag("log_back_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
              contentDescription = stringResource(R.string.cd_back),
            )
          }
        },
      )
    },
  ) { innerPadding ->
    Box(
      modifier =
        Modifier.fillMaxSize()
          .padding(innerPadding)
          .themeAtmosphereBackground(theme = theme, colorScheme = colorScheme),
      contentAlignment = Alignment.TopCenter,
    ) {
      if (logs.isEmpty()) {
        Box(
          modifier = Modifier.fillMaxSize().padding(24.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = stringResource(R.string.log_empty_message),
            style =
              if (isHacker) {
                MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily)
              } else {
                MaterialTheme.typography.bodyMedium
              },
            color = colorScheme.onSurfaceVariant,
          )
        }
      } else {
        LazyColumn(
          modifier = Modifier.fillMaxSize().widthIn(max = 600.dp),
          contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(logs) { entry ->
            Surface(
              color = colorScheme.surface,
              shape = CyberShapes.card(theme),
              border = BorderStroke(1.dp, colorScheme.outline),
              modifier =
                Modifier.fillMaxWidth().themeCardAccents(
                  theme = theme,
                  primaryAccent = colorScheme.primary,
                  secondaryAccent = colorScheme.secondary,
                ),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                  Text(
                    text = "${entry.method} ${entry.maskedPath}",
                    style =
                      MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                      ),
                    color = colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Spacer(modifier = Modifier.height(2.dp))
                  Text(
                    text =
                      "${entry.durationMs} ms · " +
                        stringResource(
                          when (entry.outcome) {
                            RequestOutcome.SUCCESS -> R.string.request_log_outcome_success
                            RequestOutcome.ERROR -> R.string.request_log_outcome_error
                            RequestOutcome.TIMEOUT -> R.string.request_log_outcome_timeout
                          }
                        ),
                    style =
                      if (isStylized) {
                        MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily)
                      } else {
                        MaterialTheme.typography.bodySmall
                      },
                    color = colorScheme.onSurfaceVariant,
                  )
                }

                val statusColor =
                  if (entry.outcome == RequestOutcome.SUCCESS && entry.status in 200..299) {
                    colorScheme.primary
                  } else {
                    colorScheme.error
                  }
                Text(
                  text = entry.status.toString(),
                  style =
                    MaterialTheme.typography.labelLarge.copy(
                      fontFamily = JetBrainsMonoFontFamily,
                    ),
                  color = statusColor,
                )
              }
            }
          }
        }
      }
    }
  }
}
