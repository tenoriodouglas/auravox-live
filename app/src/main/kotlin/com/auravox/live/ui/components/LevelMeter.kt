package com.auravox.live.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.auravox.live.ui.theme.LiveColors

/** Horizontal meter: RMS bar plus a peak marker, scaled over [floorDb, 0] dBFS. */
@Composable
fun LevelMeter(rmsDb: Float, peakDb: Float, description: String, modifier: Modifier = Modifier, floorDb: Float = -60f) {
    fun frac(db: Float) = ((db - floorDb) / -floorDb).coerceIn(0f, 1f)
    Canvas(
        modifier
            .fillMaxWidth()
            .height(14.dp)
            .semantics { contentDescription = description }
    ) {
        val radius = CornerRadius(size.height / 2)
        drawRoundRect(LiveColors.SurfaceHigh, cornerRadius = radius)
        drawRoundRect(
            brush = Brush.horizontalGradient(
                0f to LiveColors.Ok,
                0.75f to LiveColors.Warn,
                1f to LiveColors.Live,
                endX = size.width
            ),
            size = Size(size.width * frac(rmsDb), size.height),
            cornerRadius = radius
        )
        val x = size.width * frac(peakDb)
        drawLine(LiveColors.OnSurface, Offset(x, 0f), Offset(x, size.height), strokeWidth = 3.dp.toPx())
    }
}
