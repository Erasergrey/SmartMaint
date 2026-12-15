package cl.inacap.smartmaint

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import android.os.Handler
import android.os.Looper
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread

// Bluetooth clasico (SPP) con el ESP32 ya emparejado. Reconecta solo cada 3 s si se corta.
// Los permisos se piden en MainActivity antes de llamar a iniciar().
@SuppressLint("MissingPermission")
class BtCliente(
    private val adapter: BluetoothAdapter?,
    private val alRecibir: (String) -> Unit,
    private val alCambiarEstado: (String, Boolean) -> Unit,
) {
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var activo = false
    private val ui = Handler(Looper.getMainLooper())

    fun iniciar() {
        if (activo) return
        activo = true
        thread(isDaemon = true, name = "bt-smartmaint") { bucle() }
    }

    fun detener() {
        activo = false
        runCatching { socket?.close() }
    }

    // Llamar fuera del hilo principal. Devuelve false si no hay conexion.
    fun enviar(linea: String): Boolean = try {
        val salida = socket?.outputStream ?: throw IOException("sin conexion")
        salida.write((linea + "\n").toByteArray())
        salida.flush()
        true
    } catch (e: IOException) {
        false
    }

    private fun bucle() {
        while (activo) {
            try {
                if (adapter == null || !adapter.isEnabled) throw IOException("Bluetooth apagado")
                val equipo = adapter.bondedDevices.firstOrNull { it.name == NOMBRE_ESP32 }
                    ?: throw IOException("Empareja $NOMBRE_ESP32 en Ajustes > Bluetooth")
                estado("Conectando...", false)
                val s = equipo.createRfcommSocketToServiceRecord(SPP)
                socket = s
                s.connect()
                estado("Conectado a $NOMBRE_ESP32", true)
                s.inputStream.bufferedReader().forEachLine { linea ->
                    val limpia = linea.trim()
                    if (limpia.isNotEmpty()) ui.post { alRecibir(limpia) }
                }
                throw IOException("enlace cerrado")
            } catch (e: Exception) {
                estado("Sin conexion (${e.message}). Reintentando...", false)
            }
            runCatching { socket?.close() }
            socket = null
            if (activo) Thread.sleep(3000)
        }
        estado("Desconectado", false)
    }

    private fun estado(texto: String, conectado: Boolean) = ui.post { alCambiarEstado(texto, conectado) }

    companion object {
        const val NOMBRE_ESP32 = "SmartMaint-ESP32"
        val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
