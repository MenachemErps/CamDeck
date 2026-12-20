package app.camdeck.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal fun detectionKind(label: String, person: Boolean): String? = when {
    person -> "Person"
    else -> when (label.substringBefore(' ').lowercase()) {
        "person" -> "Person"
        "vehicle", "car", "truck" -> "Vehicle"
        "animal", "dog", "cat" -> "Animal"
        else -> null
    }
}

@Composable
internal fun DetectionMark(label: String, person: Boolean) {
    val kind = detectionKind(label, person) ?: return
    if (kind == "Person") {
        Icon(Icons.Filled.Person, label, Modifier.size(14.dp), tint = Color.White)
        return
    }
    Canvas(Modifier.size(14.dp).semantics { contentDescription = label }) {
        val u = size.minDimension / 24f
        fun dot(x: Int, y: Int, radius: Float) =
            drawCircle(Color.White, radius * u, Offset(x * u, y * u))
        if (kind == "Animal") {
            dot(4, 10, 2.5f)
            dot(9, 5, 2.5f)
            dot(15, 5, 2.5f)
            dot(20, 10, 2.5f)
            dot(12, 16, 5.8f)
        } else {
            drawRoundRect(Color.White, Offset(1*u, 10*u), Size(22*u, 7*u), CornerRadius(2*u))
            drawRoundRect(Color.White, Offset(5*u, 5*u), Size(14*u, 7*u), CornerRadius(3*u))
            dot(6, 18, 2.5f)
            dot(18, 18, 2.5f)
        }
    }
}
