package io.github.hafefrock.mcpbase.ui.theme

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

val DefaultAppShapes =
  Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
  )

val CyberpunkAppShapes =
  Shapes(
    extraSmall = CutCornerShape(4.dp),
    small = CutCornerShape(8.dp),
    medium = CutCornerShape(topStart = 14.dp, topEnd = 4.dp, bottomEnd = 14.dp, bottomStart = 4.dp),
    large = CutCornerShape(topStart = 18.dp, topEnd = 6.dp, bottomEnd = 18.dp, bottomStart = 6.dp),
    extraLarge = CutCornerShape(14.dp),
  )

val HackerAppShapes =
  Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(2.dp),
    medium = RoundedCornerShape(3.dp),
    large = RoundedCornerShape(4.dp),
    extraLarge = RoundedCornerShape(3.dp),
  )

object CyberShapes {
  fun card(theme: AppTheme): Shape =
    when (theme) {
      AppTheme.DEFAULT -> RoundedCornerShape(16.dp)
      AppTheme.CYBERPUNK ->
        CutCornerShape(topStart = 14.dp, topEnd = 4.dp, bottomEnd = 14.dp, bottomStart = 4.dp)
      AppTheme.HACKER -> RoundedCornerShape(3.dp)
    }

  fun button(theme: AppTheme): Shape =
    when (theme) {
      AppTheme.DEFAULT -> RoundedCornerShape(28.dp)
      AppTheme.CYBERPUNK ->
        CutCornerShape(topStart = 14.dp, topEnd = 4.dp, bottomEnd = 14.dp, bottomStart = 4.dp)
      AppTheme.HACKER -> RoundedCornerShape(3.dp)
    }

  fun pill(theme: AppTheme): Shape =
    when (theme) {
      AppTheme.DEFAULT -> RoundedCornerShape(28.dp)
      AppTheme.CYBERPUNK ->
        CutCornerShape(topStart = 12.dp, topEnd = 4.dp, bottomEnd = 12.dp, bottomStart = 4.dp)
      AppTheme.HACKER -> RoundedCornerShape(3.dp)
    }

  fun sheet(theme: AppTheme): Shape =
    when (theme) {
      AppTheme.DEFAULT -> RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
      AppTheme.CYBERPUNK -> CutCornerShape(topStart = 22.dp, topEnd = 22.dp)
      AppTheme.HACKER -> RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)
    }
}

fun Modifier.themeAtmosphereBackground(
  theme: AppTheme,
  colorScheme: ColorScheme,
  activeBoost: Boolean = false,
  matrixPhase: Float = 0.25f,
): Modifier =
  when (theme) {
    AppTheme.DEFAULT -> this
    AppTheme.CYBERPUNK -> cyberGridBackground(enabled = true, colorScheme = colorScheme, activeBoost = activeBoost)
    AppTheme.HACKER ->
      hackerMatrixBackground(
        colorScheme = colorScheme,
        activeBoost = activeBoost,
        matrixPhase = matrixPhase,
      )
  }

fun Modifier.cyberGridBackground(
  enabled: Boolean,
  colorScheme: ColorScheme,
  activeBoost: Boolean = false,
): Modifier {
  if (!enabled) return this
  return this.drawBehind {
    val stepPx = 28.dp.toPx()
    val scanlineStepPx = 4.dp.toPx()
    val gridColor = colorScheme.outline.copy(alpha = 0.24f)
    val scanlineColor = Color.Black.copy(alpha = 0.16f)

    var x = 0f
    while (x <= size.width) {
      drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
      x += stepPx
    }

    var y = 0f
    while (y <= size.height) {
      drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
      y += stepPx
    }

    var sy = 0f
    while (sy <= size.height) {
      drawLine(scanlineColor, Offset(0f, sy), Offset(size.width, sy), strokeWidth = 1.2f)
      sy += scanlineStepPx
    }

    val center = Offset(size.width * 0.5f, size.height * 0.34f)
    drawCircle(
      brush =
        Brush.radialGradient(
          colors =
            listOf(
              colorScheme.primary.copy(alpha = if (activeBoost) 0.22f else 0.10f),
              colorScheme.secondary.copy(alpha = 0.09f),
              Color.Transparent,
            ),
          center = center,
          radius = size.minDimension * 0.68f,
        ),
      radius = size.minDimension * 0.68f,
      center = center,
    )
  }
}

fun Modifier.hackerMatrixBackground(
  colorScheme: ColorScheme,
  activeBoost: Boolean = false,
  matrixPhase: Float = 0.25f,
): Modifier {
  return this.drawBehind {
    val colStep = 22.dp.toPx()
    val cellW = 3.dp.toPx()
    val cellH = 7.dp.toPx()
    val cellPitch = 11.dp.toPx()
    val scanlineStepPx = 3.dp.toPx()

    // Phosphor matrix rain columns
    val colCount = (size.width / colStep).toInt().coerceAtLeast(1)
    for (col in 0 until colCount) {
      val x = col * colStep + 6.dp.toPx()
      val speedFactor = 1f + (col % 3) * 0.5f
      val offsetSeed = ((col * 37) % 100) / 100f
      val headProgress = (matrixPhase * speedFactor + offsetSeed) % 1.25f
      val headY = headProgress * size.height
      val trailCount = 6 + (col % 4)
      for (t in 0 until trailCount) {
        val y = headY - t * cellPitch
        if (y in -cellH..size.height) {
          val fade = ((trailCount - t).toFloat() / trailCount.toFloat())
          val baseAlpha = if (activeBoost) 0.22f else 0.12f
          val dropColor =
            if (t == 0) {
              colorScheme.onBackground.copy(alpha = baseAlpha * 1.25f)
            } else {
              colorScheme.primary.copy(alpha = baseAlpha * fade * 0.85f)
            }
          drawRect(
            color = dropColor,
            topLeft = Offset(x, y),
            size = Size(cellW, cellH),
          )
        }
      }
    }

    // Fine CRT scanlines
    var sy = 0f
    val scanColor = Color.Black.copy(alpha = 0.22f)
    while (sy <= size.height) {
      drawLine(scanColor, Offset(0f, sy), Offset(size.width, sy), strokeWidth = 1f)
      sy += scanlineStepPx
    }

    // Soft phosphor CRT glow
    val center = Offset(size.width * 0.5f, size.height * 0.34f)
    drawCircle(
      brush =
        Brush.radialGradient(
          colors =
            listOf(
              colorScheme.primary.copy(alpha = if (activeBoost) 0.14f else 0.06f),
              Color.Transparent,
            ),
          center = center,
          radius = size.minDimension * 0.65f,
        ),
      radius = size.minDimension * 0.65f,
      center = center,
    )
  }
}

fun Modifier.themeCardAccents(
  theme: AppTheme,
  primaryAccent: Color,
  secondaryAccent: Color,
): Modifier =
  when (theme) {
    AppTheme.DEFAULT -> this
    AppTheme.CYBERPUNK -> cyberCircuitAccents(true, primaryAccent, secondaryAccent)
    AppTheme.HACKER -> hackerTerminalAccents(primaryAccent)
  }

fun Modifier.cyberCircuitAccents(
  enabled: Boolean,
  primaryAccent: Color,
  secondaryAccent: Color,
): Modifier {
  if (!enabled) return this
  return this.drawBehind {
    val inset = 4.dp.toPx()
    val bracketLen = 12.dp.toPx()
    val strokePx = 1.5.dp.toPx()

    drawRoundRect(
      color = primaryAccent.copy(alpha = 0.14f),
      topLeft = Offset(inset, inset),
      size =
        Size(
          (size.width - inset * 2).coerceAtLeast(0f),
          (size.height - inset * 2).coerceAtLeast(0f),
        ),
      cornerRadius = CornerRadius(2.dp.toPx()),
      style = Stroke(width = 1f),
    )

    drawLine(primaryAccent.copy(alpha = 0.85f), Offset(0f, bracketLen), Offset(0f, 0f), strokePx)
    drawLine(primaryAccent.copy(alpha = 0.85f), Offset(0f, 0f), Offset(bracketLen, 0f), strokePx)

    drawLine(
      secondaryAccent.copy(alpha = 0.85f),
      Offset(size.width - bracketLen, size.height),
      Offset(size.width, size.height),
      strokePx,
    )
    drawLine(
      secondaryAccent.copy(alpha = 0.85f),
      Offset(size.width, size.height),
      Offset(size.width, size.height - bracketLen),
      strokePx,
    )
  }
}

fun Modifier.hackerTerminalAccents(
  primaryAccent: Color,
): Modifier {
  return this.drawBehind {
    // Crisp top phosphor terminal highlight bar + subtle corner crosshair pixels
    drawLine(
      color = primaryAccent.copy(alpha = 0.65f),
      start = Offset(0f, 0f),
      end = Offset(size.width, 0f),
      strokeWidth = 1.5.dp.toPx(),
    )
    val dot = 3.dp.toPx()
    drawRect(color = primaryAccent, topLeft = Offset(0f, 0f), size = Size(dot, dot))
    drawRect(
      color = primaryAccent,
      topLeft = Offset((size.width - dot).coerceAtLeast(0f), 0f),
      size = Size(dot, dot),
    )
  }
}

fun Modifier.cyberReticleFrame(
  enabled: Boolean,
  primaryColor: Color,
  secondaryColor: Color,
  rotationDegrees: Float,
  isActive: Boolean,
): Modifier {
  if (!enabled) return this
  return this.drawBehind {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val outerRadius = (size.minDimension / 2f) - 2.dp.toPx()
    val dashLen = 14.dp.toPx()
    val gapLen = 8.dp.toPx()

    val arcStart = rotationDegrees
    drawArc(
      color = primaryColor.copy(alpha = if (isActive) 0.72f else 0.25f),
      startAngle = arcStart,
      sweepAngle = 210f,
      useCenter = false,
      topLeft = Offset(cx - outerRadius, cy - outerRadius),
      size = Size(outerRadius * 2, outerRadius * 2),
      style =
        Stroke(
          width = 2.dp.toPx(),
          pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashLen, gapLen), 0f),
        ),
    )

    drawArc(
      color = secondaryColor.copy(alpha = if (isActive) 0.65f else 0.22f),
      startAngle = arcStart + 225f,
      sweepAngle = 115f,
      useCenter = false,
      topLeft = Offset(cx - outerRadius, cy - outerRadius),
      size = Size(outerRadius * 2, outerRadius * 2),
      style =
        Stroke(
          width = 2.dp.toPx(),
          pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashLen * 0.7f, gapLen), 0f),
        ),
    )

    val bracket = 16.dp.toPx()
    val pad = 4.dp.toPx()
    val stroke = 2.dp.toPx()
    val bracketColor = if (isActive) primaryColor else secondaryColor.copy(alpha = 0.55f)

    drawLine(bracketColor, Offset(pad, pad + bracket), Offset(pad, pad), stroke)
    drawLine(bracketColor, Offset(pad, pad), Offset(pad + bracket, pad), stroke)
    drawLine(bracketColor, Offset(size.width - pad - bracket, pad), Offset(size.width - pad, pad), stroke)
    drawLine(bracketColor, Offset(size.width - pad, pad), Offset(size.width - pad, pad + bracket), stroke)
    drawLine(bracketColor, Offset(pad, size.height - pad - bracket), Offset(pad, size.height - pad), stroke)
    drawLine(bracketColor, Offset(pad, size.height - pad), Offset(pad + bracket, size.height - pad), stroke)
    drawLine(bracketColor, Offset(size.width - pad - bracket, size.height - pad), Offset(size.width - pad, size.height - pad), stroke)
    drawLine(bracketColor, Offset(size.width - pad, size.height - pad), Offset(size.width - pad, size.height - pad - bracket), stroke)
  }
}
