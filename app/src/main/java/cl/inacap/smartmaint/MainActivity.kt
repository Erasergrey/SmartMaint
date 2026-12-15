package cl.inacap.smartmaint

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import cl.inacap.smartmaint.ui.theme.Acento
import cl.inacap.smartmaint.ui.theme.Peligro
import cl.inacap.smartmaint.ui.theme.SmartMaintTheme
import cl.inacap.smartmaint.ui.theme.Superficie2
import cl.inacap.smartmaint.ui.theme.TextoSuave
import cl.inacap.smartmaint.ui.theme.colorEstado
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

enum class Pantalla { LOGIN, PANEL, HISTORIAL }

class MainActivity : ComponentActivity() {
    private lateinit var db: Db
    private var bt: BtCliente? = null
    private val envios = Executors.newSingleThreadExecutor()

    private var pantalla by mutableStateOf(Pantalla.LOGIN)
    private var conexion by mutableStateOf("Desconectado")
    private var conectado by mutableStateOf(false)
    private var ultima by mutableStateOf<Lectura?>(null)
    private var respuesta by mutableStateOf("")
    private val recientes = mutableStateListOf<Double>()  // temperaturas para el grafico

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = Db(this)
        recientes.addAll(db.lecturas(MAX_GRAFICO).mapNotNull { it.temp }.reversed())
        enableEdgeToEdge()
        setContent {
            SmartMaintTheme {
                Scaffold(modifier = Modifier.fillMaxSize(), containerColor = MaterialTheme.colorScheme.background) { padding ->
                    Column(Modifier.padding(padding).padding(horizontal = 20.dp, vertical = 16.dp)) {
                        // Control de acceso: el panel y el Bluetooth solo existen despues del login.
                        AnimatedContent(pantalla, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(200)) }, label = "pantalla") { p ->
                            when (p) {
                                Pantalla.LOGIN -> Login()
                                Pantalla.PANEL -> Panel()
                                Pantalla.HISTORIAL -> Historial()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        bt?.detener()
        envios.shutdown()
        super.onDestroy()
    }

    private fun conectarBluetooth() {
        if (bt != null) return
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        bt = BtCliente(adapter, ::alRecibir) { texto, ok ->
            conexion = texto
            conectado = ok
            if (ok) enviarPendientes()
        }.also { it.iniciar() }
    }

    private fun cerrarSesion() {
        bt?.detener()
        bt = null
        conectado = false
        conexion = "Desconectado"
        pantalla = Pantalla.LOGIN
    }

    private fun alRecibir(linea: String) {
        val cuerpo = Protocolo.verificar(linea)
        if (cuerpo == null) {
            respuesta = "Linea descartada: checksum invalido"
            return
        }
        val lectura = Protocolo.lectura(cuerpo, System.currentTimeMillis())
        if (lectura != null) {
            db.guardarLectura(lectura)
            ultima = lectura
            lectura.temp?.let {
                recientes.add(it)
                if (recientes.size > MAX_GRAFICO) recientes.removeAt(0)
            }
        } else {
            respuesta = cuerpo  // OK;... o ERR;...
        }
    }

    // Sin conexion el comando queda guardado y se envia al reconectar.
    private fun enviarComando(linea: String) {
        envios.execute {
            val ok = bt?.enviar(linea) == true
            if (!ok) db.guardarPendiente(linea)
            runOnUiThread {
                respuesta = if (ok) "Enviado, esperando confirmacion..." else "Sin conexion: comando guardado"
            }
        }
    }

    private fun enviarPendientes() {
        envios.execute {
            for ((id, linea) in db.pendientes()) {
                if (bt?.enviar(linea) != true) break
                db.borrarPendiente(id)
            }
        }
    }

    @Composable
    private fun Login() {
        var usuario by remember { mutableStateOf("") }
        var clave by remember { mutableStateOf("") }
        var mensaje by remember { mutableStateOf("") }
        val primerUso = remember { !db.hayUsuarios() }

        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(72.dp).background(Acento.copy(alpha = 0.15f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Text("SM", color = Acento, fontSize = 26.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.height(16.dp))
            Text("SmartMaint", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text("Monitoreo de temperatura", color = TextoSuave)
            Spacer(Modifier.height(28.dp))
            Tarjeta {
                Text(
                    if (primerUso) "Primer uso: crea el usuario administrador" else "Inicia sesion",
                    style = MaterialTheme.typography.titleMedium,
                )
                OutlinedTextField(
                    usuario, { usuario = it.trim() }, label = { Text("Usuario") }, singleLine = true,
                    shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    clave, { clave = it }, label = { Text("Clave") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        mensaje = when {
                            usuario.isEmpty() || clave.length < 6 -> "Usuario y clave de al menos 6 caracteres"
                            primerUso && !db.registrar(usuario, clave.toCharArray()) -> "No se pudo crear el usuario"
                            !db.validar(usuario, clave.toCharArray()) -> "Usuario o clave incorrectos"
                            else -> { clave = ""; pantalla = Pantalla.PANEL; "" }
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                ) { Text(if (primerUso) "Crear y entrar" else "Entrar", fontWeight = FontWeight.SemiBold) }
                if (mensaje.isNotEmpty()) Text(mensaje, color = Peligro)
            }
        }
    }

    @Composable
    private fun Panel() {
        val permiso = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Manifest.permission.BLUETOOTH_CONNECT else null
        val pedir = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) conectarBluetooth() else conexion = "Sin permiso de Bluetooth"
        }
        LaunchedEffect(Unit) {
            if (permiso == null || ContextCompat.checkSelfPermission(this@MainActivity, permiso) == PackageManager.PERMISSION_GRANTED) {
                conectarBluetooth()
            } else {
                pedir.launch(permiso)
            }
        }
        var umbral by remember { mutableStateOf("26.0") }
        val l = ultima
        val colorNivel by animateColorAsState(colorEstado(l?.estado), label = "nivel")

        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("SmartMaint", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = ::cerrarSesion) { Text("Salir", color = TextoSuave) }
            }
            Pildora(conexion, if (conectado) Acento else Peligro, pulso = conectado)

            // Lectura principal: el color cambia con el nivel de alerta.
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = colorNivel.copy(alpha = 0.12f)),
            ) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Medidor(l?.temp, colorNivel)
                    Pildora(l?.estado ?: "SIN DATOS", colorNivel, pulso = l?.estado == "CRITICO")
                }
            }

            Tarjeta {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Ultimas lecturas", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (recientes.isNotEmpty()) {
                        Text("min %.1f  max %.1f".format(recientes.min(), recientes.max()), color = TextoSuave, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Grafico(recientes, colorNivel)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Dato("Humedad", l?.hum?.let { "%.0f %%".format(it) } ?: "--", Modifier.weight(1f))
                Dato("Buzzer", l?.modo?.replace("MANUAL_", "") ?: "--", Modifier.weight(1f))
            }

            Tarjeta {
                Text("Umbral de precaucion", style = MaterialTheme.typography.titleMedium)
                Text("Advertencia +1 C, critico +2.5 C", color = TextoSuave, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        umbral, { umbral = it }, suffix = { Text("°C") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            val t = umbral.replace(',', '.').toDoubleOrNull()
                            if (t == null || t < 15 || t > 45) respuesta = "Umbral entre 15 y 45 C"
                            else enviarComando(Protocolo.umbral(t))
                        },
                        shape = RoundedCornerShape(12.dp), modifier = Modifier.height(56.dp),
                    ) { Text("Enviar") }
                }
            }

            Tarjeta {
                Text("Control del buzzer", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("ON", "OFF", "AUTO").forEach { v ->
                        val activo = l?.modo?.endsWith(v) == true
                        val mod = Modifier.weight(1f).height(48.dp)
                        if (activo) {
                            Button(onClick = { enviarComando(Protocolo.comando("BUZZER", v)) }, shape = RoundedCornerShape(12.dp), modifier = mod) { Text(v) }
                        } else {
                            OutlinedButton(onClick = { enviarComando(Protocolo.comando("BUZZER", v)) }, shape = RoundedCornerShape(12.dp), modifier = mod) { Text(v) }
                        }
                    }
                }
            }

            if (respuesta.isNotEmpty()) {
                val error = respuesta.startsWith("ERR") || respuesta.startsWith("Sin") || respuesta.startsWith("Linea") || respuesta.startsWith("Umbral")
                Pildora(respuesta, if (error) Peligro else Acento)
            }

            Button(
                onClick = { pantalla = Pantalla.HISTORIAL },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
                modifier = Modifier.fillMaxWidth().height(50.dp),
            ) { Text("Ver historial") }
        }
    }

    @Composable
    private fun Historial() {
        val datos = remember { db.lecturas() }
        val hora = remember { SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault()) }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { pantalla = Pantalla.PANEL }) { Text("< Volver") }
                Text("Historial", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("${datos.size}", color = TextoSuave)
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(datos) { l ->
                    val c = colorEstado(l.estado)
                    Row(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(14.dp)).padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(10.dp).background(c, CircleShape))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(l.estado, color = c, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                            Text(hora.format(Date(l.ts)), color = TextoSuave, style = MaterialTheme.typography.bodySmall)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${l.temp ?: "--"}°C", fontWeight = FontWeight.SemiBold)
                            Text("${l.hum ?: "--"} %", color = TextoSuave, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Tarjeta(contenido: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { contenido() }
    }
}

@Composable
private fun Dato(titulo: String, valor: String, modifier: Modifier) {
    Column(modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(20.dp)).padding(18.dp)) {
        Text(titulo, color = TextoSuave, style = MaterialTheme.typography.bodySmall)
        Text(valor, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    }
}

private const val MAX_GRAFICO = 40
private const val ESCALA_MIN = 15.0  // rango del medidor, igual al rango valido del umbral
private const val ESCALA_MAX = 45.0

// Arco de 270 grados que se llena segun la temperatura, con animacion al cambiar.
@Composable
private fun Medidor(temp: Double?, color: Color) {
    val objetivo = (((temp ?: ESCALA_MIN) - ESCALA_MIN) / (ESCALA_MAX - ESCALA_MIN)).coerceIn(0.0, 1.0).toFloat()
    val fraccion by animateFloatAsState(objetivo, tween(900), label = "medidor")
    Box(Modifier.size(210.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val grosor = 16.dp.toPx()
            val trazo = Stroke(grosor, cap = StrokeCap.Round)
            val esquina = Offset(grosor / 2, grosor / 2)
            val area = Size(size.width - grosor, size.height - grosor)
            drawArc(Superficie2, 135f, 270f, false, esquina, area, style = trazo)
            if (temp != null) drawArc(color, 135f, 270f * fraccion, false, esquina, area, style = trazo)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(temp?.let { "%.1f".format(it) } ?: "--", fontSize = 56.sp, fontWeight = FontWeight.Light, color = color)
            Text("°C", color = TextoSuave)
        }
    }
}

// Linea de las ultimas temperaturas con relleno degradado.
@Composable
private fun Grafico(valores: List<Double>, color: Color) {
    if (valores.size < 2) {
        Text("Esperando lecturas...", color = TextoSuave, style = MaterialTheme.typography.bodySmall)
        return
    }
    Canvas(Modifier.fillMaxWidth().height(90.dp)) {
        val min = valores.min() - 0.5
        val max = valores.max() + 0.5
        val linea = Path()
        valores.forEachIndexed { i, v ->
            val x = size.width * i / (valores.size - 1)
            val y = (size.height * (1 - (v - min) / (max - min))).toFloat()
            if (i == 0) linea.moveTo(x, y) else linea.lineTo(x, y)
        }
        val relleno = Path().apply {
            addPath(linea)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }
        drawPath(relleno, Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), Color.Transparent)))
        drawPath(linea, color, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun Pildora(texto: String, color: Color, pulso: Boolean = false) {
    val latido by rememberInfiniteTransition(label = "latido").animateFloat(
        0.25f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "alfa",
    )
    Row(
        Modifier.background(color.copy(alpha = 0.15f), RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).alpha(if (pulso) latido else 1f).background(color, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(texto, color = color, style = MaterialTheme.typography.labelLarge)
    }
}
