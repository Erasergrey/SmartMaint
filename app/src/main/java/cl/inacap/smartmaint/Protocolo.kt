package cl.inacap.smartmaint

import java.util.Locale

data class Lectura(
    val seq: Int,
    val temp: Double?,
    val hum: Double?,
    val estado: String,
    val modo: String,
    val ts: Long,
)

// Mismo formato que SmartMaint_BT.ino: <cuerpo>*HH, HH = XOR de los caracteres del cuerpo.
object Protocolo {
    // Codigo de acceso de los comandos; debe coincidir con PIN_COMANDOS del ESP32.
    const val PIN = "1234"

    fun checksum(cuerpo: String): Int = cuerpo.fold(0) { acc, c -> acc xor c.code } and 0xFF

    fun firmar(cuerpo: String): String = cuerpo + "*" + "%02X".format(checksum(cuerpo))

    // Devuelve el cuerpo si el checksum es correcto, o null si la linea llego danada.
    fun verificar(linea: String): String? {
        val i = linea.lastIndexOf('*')
        if (i < 0 || linea.length != i + 3) return null
        val cuerpo = linea.substring(0, i)
        return if (linea.substring(i + 1).toIntOrNull(16) == checksum(cuerpo)) cuerpo else null
    }

    fun comando(cmd: String, valor: String): String = firmar("C;$PIN;$cmd;$valor")

    fun umbral(grados: Double): String = comando("UMBRAL", String.format(Locale.US, "%.1f", grados))

    // L;<seq>;<temp>;<hum>;<estado>;<modo>
    fun lectura(cuerpo: String, ts: Long): Lectura? {
        val p = cuerpo.split(';')
        if (p.size != 6 || p[0] != "L") return null
        return Lectura(p[1].toIntOrNull() ?: return null, p[2].toDoubleOrNull(), p[3].toDoubleOrNull(), p[4], p[5], ts)
    }
}
