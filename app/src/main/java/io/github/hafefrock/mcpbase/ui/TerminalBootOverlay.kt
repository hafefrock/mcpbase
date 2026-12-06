package io.github.hafefrock.mcpbase.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hafefrock.mcpbase.ui.theme.HackerAccent
import io.github.hafefrock.mcpbase.ui.theme.HackerBackground
import io.github.hafefrock.mcpbase.ui.theme.HackerDivider
import io.github.hafefrock.mcpbase.ui.theme.HackerSecondaryAccent
import io.github.hafefrock.mcpbase.ui.theme.HackerSurface
import io.github.hafefrock.mcpbase.ui.theme.HackerTextMuted
import io.github.hafefrock.mcpbase.ui.theme.HackerTextPrimary
import io.github.hafefrock.mcpbase.ui.theme.JetBrainsMonoFontFamily

private val MATRIX_GLYPHS =
  listOf("0", "1", "A", "F", "7", "9", "#", "$", ">", "/", "_", ":", "X", "K", "M", "=")

@Composable
fun TerminalBootOverlay(
  port: Int,
  onFinished: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val progress = remember { Animatable(0f) }
  val textMeasurer = rememberTextMeasurer()
  val glyphStyle = remember {
    TextStyle(
      fontFamily = JetBrainsMonoFontFamily,
      fontWeight = FontWeight.Medium,
      fontSize = 14.sp,
    )
  }
  val measuredGlyphs = remember(textMeasurer, glyphStyle) {
    MATRIX_GLYPHS.map { glyph -> textMeasurer.measure(glyph, style = glyphStyle) }
  }

  LaunchedEffect(Unit) {
    progress.animateTo(
      targetValue = 1f,
      animationSpec = tween(durationMillis = 1650, easing = LinearEasing),
    )
    onFinished()
  }

  val p = progress.value
  val cursorOn = ((p * 12f).toInt() % 2) == 0

  Box(
    modifier =
      modifier
        .fillMaxSize()
        .background(HackerBackground)
        .clickable(
          interactionSource = remember { MutableInteractionSource() },
          indication = null,
          onClick = onFinished,
        )
        .testTag("terminal_boot_overlay"),
  ) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      val colWidth = 20.dp.toPx()
      val rowPitch = 18.dp.toPx()
      val colCount = (size.width / colWidth).toInt().coerceAtLeast(1)
      val tick = (p * 20f).toInt()

      // Subtle CRT phosphor vignette
      drawCircle(
        brush =
          Brush.radialGradient(
            colors =
              listOf(
                HackerAccent.copy(alpha = 0.10f),
                Color.Transparent,
              ),
            center = Offset(size.width * 0.5f, size.height * 0.4f),
            radius = size.maxDimension * 0.6f,
          ),
        radius = size.maxDimension * 0.6f,
        center = Offset(size.width * 0.5f, size.height * 0.4f),
      )

      for (col in 0 until colCount) {
        val x = col * colWidth + 3.dp.toPx()
        val speed = 1.05f + (col % 4) * 0.32f
        val seedOffset = ((col * 43) % 100) / 100f
        val headY = (((p * speed) + seedOffset) % 1.35f) * size.height
        val trailLength = 10 + (col % 6)

        for (t in 0 until trailLength) {
          val y = headY - t * rowPitch
          if (y in -rowPitch..size.height) {
            val rowIndex = (y / rowPitch).toInt().coerceAtLeast(0)
            val glyphIndex = (col * 13 + rowIndex * 7 + tick) % measuredGlyphs.size
            val layout = measuredGlyphs[glyphIndex]
            val fade = (trailLength - t).toFloat() / trailLength.toFloat()
            val glyphColor =
              when (t) {
                0 -> HackerTextPrimary.copy(alpha = 0.95f)
                1,
                2 -> HackerAccent.copy(alpha = 0.85f * fade)
                else -> HackerAccent.copy(alpha = (0.55f * fade).coerceAtLeast(0.06f))
              }
            drawText(
              textLayoutResult = layout,
              color = glyphColor,
              topLeft = Offset(x, y),
            )
          }
        }
      }

      // Fine CRT scanlines
      val scanPitch = 3.dp.toPx()
      var sy = 0f
      val scanColor = Color.Black.copy(alpha = 0.28f)
      while (sy <= size.height) {
        drawLine(scanColor, Offset(0f, sy), Offset(size.width, sy), strokeWidth = 1f)
        sy += scanPitch
      }
    }

    Surface(
      color = HackerSurface.copy(alpha = 0.92f),
      shape = RoundedCornerShape(3.dp),
      border = BorderStroke(1.dp, HackerDivider),
      modifier =
        Modifier.align(Alignment.BottomCenter)
          .windowInsetsPadding(WindowInsets.safeDrawing)
          .padding(horizontal = 20.dp, vertical = 24.dp)
          .widthIn(max = 520.dp)
          .fillMaxWidth(),
    ) {
      Column(
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "root@mcpbase:~# ./boot --daemon",
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
            color = HackerAccent,
          )
          Text(
            text = "${(p * 100).toInt().coerceIn(0, 100)}%",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = HackerSecondaryAccent,
          )
        }
        Spacer(modifier = Modifier.height(2.dp))
        if (p >= 0.18f) {
          Text(
            text = "> init kernel_bridge ......... [OK]",
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = HackerTextMuted,
          )
        }
        if (p >= 0.45f) {
          Text(
            text = "> bind 127.0.0.1:$port ........ [OK]",
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = HackerTextMuted,
          )
        }
        if (p >= 0.72f) {
          Text(
            text = "> terminal session ready${if (cursorOn) "_" else " "}",
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = HackerTextPrimary,
          )
        }
      }
    }
  }
}
