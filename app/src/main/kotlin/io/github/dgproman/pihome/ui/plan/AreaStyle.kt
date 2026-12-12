package io.github.dgproman.pihome.ui.plan

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * An area's fill: the surface, tinted by its kind. A kind this app does not
 * know is drawn as "other", and kept as it is.
 */
@Composable
internal fun areaFill(kind: String): Color {
    val tint =
        when (kind) {
            "room" -> Color(0xFF5B8DEF)
            "kitchen" -> Color(0xFFE8A33D)
            "bedroom" -> Color(0xFF9C7FE0)
            "bathroom" -> Color(0xFF3DB8C8)
            "hall" -> Color(0xFFB08968)
            "garage" -> Color(0xFF8A8F98)
            "yard" -> Color(0xFF9DBF5A)
            "terrace" -> Color(0xFFD98E6A)
            "garden" -> Color(0xFF4CAF6E)
            else -> Color(0xFFA0A4AB)
        }
    return lerp(MaterialTheme.colorScheme.surfaceContainer, tint, TINT)
}

private const val TINT = 0.22f
