package cl.inacap.smartmaint.ui.theme

import androidx.compose.ui.graphics.Color

// Tema oscuro tipo panel industrial
val Fondo = Color(0xFF0F1419)
val Superficie = Color(0xFF1A2129)
val Superficie2 = Color(0xFF232C36)
val Acento = Color(0xFF2EC4B6)
val SobreAcento = Color(0xFF00201C)
val Texto = Color(0xFFE6EDF3)
val TextoSuave = Color(0xFF8B98A5)
val Peligro = Color(0xFFFF6B6B)

// Un color por nivel de alerta
val EstadoNormal = Color(0xFF3DDC84)
val EstadoPrecaucion = Color(0xFFFFC145)
val EstadoAdvertencia = Color(0xFFFF8C42)
val EstadoCritico = Color(0xFFFF4D4D)
val EstadoError = Color(0xFF8B98A5)

fun colorEstado(estado: String?): Color = when (estado) {
    "NORMAL" -> EstadoNormal
    "PRECAUCION" -> EstadoPrecaucion
    "ADVERTENCIA" -> EstadoAdvertencia
    "CRITICO" -> EstadoCritico
    else -> EstadoError
}
