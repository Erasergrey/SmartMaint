package cl.inacap.smartmaint.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

// Siempre oscuro y con colores propios: se lee bien en la demo y no depende del fondo del celular.
private val Esquema = darkColorScheme(
    primary = Acento,
    onPrimary = SobreAcento,
    secondary = Acento,
    background = Fondo,
    onBackground = Texto,
    surface = Superficie,
    onSurface = Texto,
    surfaceVariant = Superficie2,
    onSurfaceVariant = TextoSuave,
    surfaceContainer = Superficie,
    surfaceContainerHigh = Superficie2,
    surfaceContainerHighest = Superficie2,
    outline = Superficie2,
    error = Peligro,
)

@Composable
fun SmartMaintTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Esquema, typography = Typography, content = content)
}
