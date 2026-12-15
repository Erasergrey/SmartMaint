package cl.inacap.smartmaint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Valores esperados calculados aparte con el mismo XOR que usa el ESP32.
class ProtocoloTest {
    @Test
    fun firmaComandos() {
        assertEquals("C;1234;UMBRAL;26.0*63", Protocolo.umbral(26.0))
        assertEquals("C;1234;BUZZER;ON*7D", Protocolo.comando("BUZZER", "ON"))
    }

    @Test
    fun leeLecturaValida() {
        val cuerpo = Protocolo.verificar("L;12;24.1;53.5;NORMAL;AUTO*6C")!!
        val l = Protocolo.lectura(cuerpo, 0)!!
        assertEquals(12, l.seq)
        assertEquals(24.1, l.temp!!, 0.001)
        assertEquals("NORMAL", l.estado)
    }

    @Test
    fun descartaLineaDanada() {
        assertNull(Protocolo.verificar("L;12;29.1;53.5;NORMAL;AUTO*6C"))
        assertNull(Protocolo.verificar("sin checksum"))
    }

    @Test
    fun errorDeSensorSinNumeros() {
        val l = Protocolo.lectura("L;3;nan;nan;ERROR_SENSOR;AUTO", 0)!!
        assertNull(l.temp)
    }
}
