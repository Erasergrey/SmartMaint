# SmartMaint Mini: app Android + ESP32

Evaluación EVA2 (Evaluación 13), Aplicaciones Móviles para IoT (TI3V42), INACAP.

## 1. Integrantes y problema

**Integrante** (trabajo individual)
- Mario Fuenzalida Riffo

**Problema.** En mantenimiento preventivo conviene vigilar la temperatura cerca de un equipo
(tablero, motor, rack) para detectar sobrecalentamiento antes de una falla. En la EVA1
construimos un prototipo con ESP32 y sensor DHT11 que enciende LEDs y un buzzer según la
temperatura. Ahora una **app Android** reemplaza al segundo microcontrolador: muestra las
lecturas, las guarda, permite consultarlas y controla el dispositivo a distancia de forma segura.

**Dispositivos**

| Dispositivo | Función |
|---|---|
| ESP32 DevKit V1 (30 pines) | Lee el sensor, decide el nivel de alerta, controla las salidas y se comunica por Bluetooth |
| DHT11 (GPIO15) | Temperatura y humedad |
| LED verde (GPIO18) y LED rojo (GPIO19), con 220 ohm | Indicación local del nivel |
| Buzzer activo (GPIO23) | Actuador: alarma en nivel CRITICO o manual desde la app |
| Celular Android 8.0 o superior | App SmartMaint |

**Niveles (modo automático)**

| Nivel | Desde | LED verde | LED rojo | Buzzer |
|---|---|---|---|---|
| NORMAL | menos de 23.5 C | ON | OFF | OFF |
| PRECAUCION | 23.5 C | ON | ON | OFF |
| ADVERTENCIA | 24.5 C | OFF | ON | OFF |
| CRITICO | 26 C | OFF | ON | ON |
| ERROR_SENSOR | lectura inválida | OFF | ON | OFF |

**Por qué este rango:** el caso de uso es una sala de servidores o data center, que opera
normalmente entre 20 y 26 C (dentro del rango recomendado por ASHRAE, 18 a 27 C). Sobre 26 C
es crítico; PRECAUCION y ADVERTENCIA avisan antes, para alcanzar a revisar la climatización.
Fuente del rango recomendado: ASHRAE TC 9.9, *Thermal Guidelines for Data Processing Environments*
(5.ª ed., 2021), resumido en [TechTarget](https://searchdatacenter.techtarget.com/tip/Use-ASHRAE-guidelines-to-get-server-temperature-right)
y en la [presentación de ASHRAE en LBNL](https://datacenters.lbl.gov/sites/default/files/ASHRAE%20Thermal%20Guidelines_%20SVLG%202015.pdf).

Histéresis de 1 C al bajar de nivel. El comando `UMBRAL` mueve los tres umbrales juntos
(PRECAUCION = valor, ADVERTENCIA = valor + 1, CRITICO = valor + 2.5). El valor por defecto es 23.5;
si el ESP32 se reinicia, vuelve a 23.5.

**Mockup de la UI** (pantallas, navegación e interacción con el ESP32; versión HTML en [`docs/mockup.html`](docs/mockup.html)):

![Mockup de la UI](docs/mockup.png)

## 2. Estructura del repositorio

La raíz del repositorio es el proyecto de Android Studio (se abre directo con File > Open).

```
SmartMaint_BT/SmartMaint_BT.ino   sketch del ESP32
app/src/main/java/cl/inacap/smartmaint/
  MainActivity.kt   pantallas: login, panel (medidor y gráfico), historial
  BtCliente.kt      conexión Bluetooth y reconexión automática
  Protocolo.kt      formato de mensajes y checksum
  Db.kt             SQLite: usuarios, lecturas, comandos pendientes
app/src/test/.../ExampleUnitTest.kt   pruebas del protocolo
```

## 3. Herramientas y bibliotecas

| Herramienta / biblioteca | Dónde | Por qué |
|---|---|---|
| Android Studio + Kotlin | App | Exigido por la evaluación; Kotlin es el lenguaje oficial de Android |
| Jetpack Compose (Material 3) | App | Viene en la plantilla de Android Studio; las pantallas quedan en código, sin XML |
| SQLite (`SQLiteOpenHelper` de Android) | App | Base local incluida en Android, sin dependencias extra; funciona sin internet |
| `javax.crypto` (PBKDF2) y `SecureRandom` | App | Incluidos en Android; permiten guardar la clave como hash con salt |
| API Bluetooth de Android (RFCOMM / SPP) | App | Incluida en Android; comunicación serial con el ESP32 |
| Arduino IDE + core `esp32` 4.0.0 de Espressif | ESP32 | Entorno usado en la EVA1 |
| `BluetoothSerial` (incluida en el core esp32) | ESP32 | Puerto serie sobre Bluetooth clásico |
| `DHT sensor library for ESPx` 1.19 (`DHTesp.h`) | ESP32 | Lectura del DHT11 con detección de errores (`getStatusString()`) |
| JUnit 4 | App | Pruebas del checksum y del formato de mensajes |

La app no agrega dependencias externas: todo lo anterior viene con Android o con la plantilla.

## 4. Conexión inalámbrica: Bluetooth clásico (SPP)

Elegimos **Bluetooth clásico con el perfil SPP** (puerto serie) en vez de WiFi o MQTT:

- **Distancia:** el uso es local, junto al equipo (unos 10 m), dentro del alcance de Bluetooth.
- **Estabilidad:** conexión directa celular-ESP32, sin router, sin internet y sin broker. Menos puntos de falla en la sala.
- **Consumo:** no necesita mantener asociación WiFi ni conexión a un servidor.
- **Comunicación serial en ambos sentidos:** SPP es un puerto serie, como pide la rúbrica.
- **Seguridad:** el celular debe estar emparejado con el ESP32 antes de conectarse.

Limitación: el ESP32 acepta un solo celular conectado a la vez. La app funciona en cualquier
Android 8.0 o superior que esté emparejado con el ESP32.

## 5. Formato de los mensajes

Texto ASCII, un mensaje por línea (termina en `\n`):

```
<cuerpo>*HH
```

`HH` es el **checksum**: XOR de todos los caracteres del cuerpo, en hexadecimal de 2 dígitos.
Si no coincide, el mensaje se descarta (`ERR;CHECKSUM` en el ESP32, "checksum inválido" en la app).

| Dirección | Mensaje | Significado |
|---|---|---|
| ESP32 a app | `L;<seq>;<temp>;<hum>;<estado>;<modo>*HH` | Lectura |
| app a ESP32 | `C;<pin>;UMBRAL;<grados>*HH` | Nuevo umbral de PRECAUCION (15 a 45 C) |
| app a ESP32 | `C;<pin>;BUZZER;ON\|OFF\|AUTO*HH` | Control manual del actuador |
| ESP32 a app | `OK;<cmd>;<valor>*HH` | Comando aceptado |
| ESP32 a app | `ERR;<motivo>*HH` | Rechazado: `FORMATO`, `CHECKSUM`, `PIN`, `VALOR` o `COMANDO` |

**Ejemplo de lectura**
```
L;12;24.1;53.5;NORMAL;AUTO*6C
```
Lectura número 12: 24.1 C, 53.5 % de humedad, estado NORMAL, buzzer en modo automático.

**Ejemplo de comando y respuesta**
```
app   -> ESP32:  C;1234;UMBRAL;23.5*63
ESP32 -> app:    OK;UMBRAL;23.5*1B
```

Si el sensor falla: `L;<seq>;nan;nan;ERROR_SENSOR;AUTO*HH`.

## 6. Medidas de seguridad (ISO 27400)

| Medida | Dónde está en el código |
|---|---|
| **Credenciales cifradas:** la clave se guarda como hash PBKDF2-HMAC-SHA256 (60.000 iteraciones) con salt aleatorio de 16 bytes, nunca en texto plano | `Db.kt`: `registrar()`, `hash()` |
| **Comparación segura** del hash (tiempo constante) | `Db.kt`: `validar()` usa `MessageDigest.isEqual` |
| **Registro cerrado:** solo se puede crear el primer usuario; después nadie sin cuenta puede crear otra | `Db.kt`: `registrar()` (`if (hayUsuarios()) return false`) |
| **Control de acceso:** sin login no se muestra el panel ni se abre la conexión Bluetooth | `MainActivity.kt`: `when (pantalla)` en `onCreate()`, `conectarBluetooth()` solo se llama desde `Panel()` |
| **Cierre de sesión** que corta la conexión | `MainActivity.kt`: `cerrarSesion()` |
| **Código de acceso en cada comando:** el ESP32 rechaza comandos sin el PIN correcto | `SmartMaint_BT.ino`: `procesarComando()` (`ERR;PIN`); `Protocolo.kt`: `comando()` |
| **Validación de cada comando** antes de obedecerlo: formato, checksum, PIN, nombre y rango del valor; confirmación con `OK` | `SmartMaint_BT.ino`: `procesarComando()` |
| **Integridad de datos:** checksum en todos los mensajes, en ambos sentidos | `Protocolo.kt`: `verificar()`, `firmar()`; `SmartMaint_BT.ino`: `checksum()`, `conChecksum()` |
| **Entrada acotada:** líneas de más de 64 caracteres se descartan | `SmartMaint_BT.ino`: `leerBluetooth()` |
| **Conexión solo con equipo emparejado** | `BtCliente.kt`: `bucle()` busca en `bondedDevices` |
| **Permisos mínimos:** solo `BLUETOOTH_CONNECT` (Android 12+) o `BLUETOOTH` (Android 11 o menos); sin ubicación ni escaneo | `AndroidManifest.xml` |
| **Protección de datos personales:** las credenciales nunca viajan por Bluetooth; respaldo en la nube desactivado | `AndroidManifest.xml`: `android:allowBackup="false"` |

**Pendiente conocido:** el PIN de comandos (`1234`) está escrito en `SmartMaint_BT.ino`
(`PIN_COMANDOS`) y en `Protocolo.kt` (`PIN`). Cambiarlo en ambos antes de la demo. El
emparejamiento Bluetooth es del tipo "Just Works", sin clave.

## 7. Comunicación, contingencia y sincronización

| Requisito | Cómo se cumple | Dónde |
|---|---|---|
| Comunicación en ambos sentidos | Lecturas ESP32 a app; comandos app a ESP32 con respuesta `OK`/`ERR` | `leerSensor()`, `procesarComando()`; `MainActivity.alRecibir()` |
| Reconexión automática | Si se corta el enlace, la app reintenta cada 3 s sin intervención | `BtCliente.kt`: `bucle()` |
| Almacenamiento temporal en el ESP32 | Sin app conectada, guarda hasta 40 lecturas y las envía al reconectar | `SmartMaint_BT.ino`: `guardarPendiente()`, `enviarPendientes()` |
| Almacenamiento temporal en la app | Comandos enviados sin conexión quedan en la tabla `pendientes` y se envían al reconectar | `MainActivity.kt`: `enviarComando()`, `enviarPendientes()` |
| Plan de contingencia | Si se pierde la app, el ESP32 sigue en modo automático y el buzzer manual vuelve a `AUTO` | `SmartMaint_BT.ino`: `revisarConexion()` |
| Falla del sensor | Estado `ERROR_SENSOR`, LED rojo y diagnóstico en el monitor serie | `SmartMaint_BT.ino`: `leerSensor()` |

## 8. Compatibilidad

- `minSdk = 26` (Android 8.0) y `targetSdk = 37`.
- Permisos de Bluetooth separados por versión: `BLUETOOTH` hasta Android 11 y `BLUETOOTH_CONNECT` en tiempo de ejecución desde Android 12.
- Probado en dos dispositivos: **Samsung Galaxy A16** (Android 16, One UI 8.5) y **Huawei P20 Pro** (CLT-L09, Android 10 / API 29, EMUI 12). El Huawei usa el permiso `BLUETOOTH` (Android 11 o menos) y el Samsung `BLUETOOTH_CONNECT` (Android 12 o más): la app cubre los dos sistemas de permisos.

## 9. Consumo de energía

Estimación con valores de hojas técnicas (no medido con instrumento).

**Consumo por componente**

| Componente | Condición | Corriente | Fuente |
|---|---|---|---|
| ESP32 | Bluetooth transmitiendo (0 dBm) | ~130 mA | Hoja técnica ESP32 (Espressif), tabla de consumo por modos |
| ESP32 | Bluetooth recibiendo | ~95 a 100 mA | Hoja técnica ESP32 |
| ESP32 | CPU activa, radio apagada (modem-sleep, 240 MHz) | 30 a 68 mA | Hoja técnica ESP32 |
| DHT11 | Midiendo / en reposo | 0,5 a 2,5 mA / 100 a 150 µA | Hoja técnica DHT11 (las revisiones de Aosong varían: 0,3 mA / 60 µA) |
| LED verde o rojo | Encendido, 220 ohm | ~6 mA | Cálculo: (3,3 V - 2 V) / 220 ohm |
| Buzzer activo 12 mm | Sonando | 25 a 30 mA (a 5 V; menos a 3,3 V) | Hojas de distribuidores del TMB12A05 |

**Consumo total por estado** (alimentado por USB a 5 V)

| Estado | Corriente estimada | Potencia (x 5 V) |
|---|---|---|
| NORMAL, app conectada (ESP32 + DHT11 + LED verde) | ~100 a 140 mA | ~0,5 a 0,7 W |
| PRECAUCION (+ LED rojo) | ~106 a 146 mA | ~0,5 a 0,7 W |
| CRITICO (LED rojo + buzzer) | ~130 a 170 mA | ~0,65 a 0,85 W |

No incluye el regulador de 3,3 V ni el conversor USB-serial de la placa, que suman algunos mA.
Funcionando 24 horas en NORMAL: unos 0,6 W x 24 h = **~14 Wh por día**.

**Conclusiones**
- El **radio Bluetooth del ESP32 es más del 85 % del consumo**. El sensor es despreciable (menos de 2 %).
- El buzzer y el LED rojo solo consumen en alarma, que es un estado excepcional.
- Cualquier cargador de celular de 5 V y 1 A alcanza con holgura (el peor caso usa menos del 20 %).
- **Medidas ya aplicadas:** el sensor se lee cada 2,5 s (no en un ciclo continuo); no se usa WiFi; el buzzer suena solo en CRITICO.
- **Mejora posible (no aplicada):** bajar la CPU a 80 MHz con `setCpuFrequencyMhz(80)`; el modo de sueño no sirve aquí porque cortaría la conexión Bluetooth.

**Celular**
- Bluetooth clásico consume menos que mantener WiFi y una conexión a internet o a un broker MQTT.
- La app no escanea dispositivos (usa el ya emparejado), no usa GPS ni internet.
- La conexión solo está activa con la sesión iniciada; al cerrar sesión se corta.
- El consumo real se puede revisar en Ajustes > Batería del celular.

Fuentes: [Hoja técnica ESP32](https://www.espressif.com/sites/default/files/documentation/esp32_datasheet_en.pdf),
[Hoja técnica DHT11](https://www.components101.com/sensors/dht11-temperature-sensor),
[Buzzer TMB12A05](https://lcsc.com/product-detail/Buzzers_YUEXIN-TMB12A05_C781860.html).

## 10. Cómo ejecutar

**ESP32**
1. Arduino IDE con el core `esp32` de Espressif y la biblioteca `DHT sensor library for ESPx`.
2. Abrir `SmartMaint_BT/SmartMaint_BT.ino`, placa **ESP32 Dev Module**, y subir.
3. Monitor serie a 115200 baudios.

**App**
1. En el celular, emparejar `SmartMaint-ESP32` en Ajustes > Bluetooth.
2. Abrir la carpeta del repositorio en Android Studio, conectar el celular con depuración USB y presionar **Run**.
3. Primer uso: crear el usuario administrador (clave de 6 caracteres o más) y aceptar el permiso de Bluetooth.

**Pruebas del protocolo**
```
gradlew testDebugUnitTest
```

## 11. Pruebas realizadas y errores corregidos

| Prueba | Resultado esperado | Resultado | Corrección |
|---|---|---|---|
| Pruebas unitarias del protocolo (`ProtocoloTest`): firma, lectura válida, línea dañada, lectura `nan` | 4 pruebas OK | OK | - |
| Login con clave de menos de 6 caracteres | Rechazo con mensaje | OK ([captura](docs/pruebas/02_clave_corta.jpg)) | - |
| Login con clave incorrecta | "Usuario o clave incorrectos" | OK ([captura](docs/pruebas/01_clave_incorrecta.jpg)) | - |
| Crear un segundo usuario | No permitido: con un usuario creado solo aparece "Inicia sesion" | OK | - |
| Lecturas ESP32 a app (`L;...*HH`) | Llegan cada 2,5 s con checksum válido | OK | - |
| Comando escrito a mano desde una terminal Bluetooth | `OK` | `ERR;CHECKSUM` | El teclado alteraba el texto; los comandos se envían desde la app, nunca escritos a mano |
| Comando con espacio al final | `OK` | `ERR;FORMATO` | El ESP32 ahora aplica `trim()` a cada línea (`leerBluetooth()`) |
| Comando `BUZZER;ON` y `BUZZER;AUTO` | Buzzer suena / vuelve a automático, respuesta `OK` | OK | - |
| Comando con PIN incorrecto (`C;9999;BUZZER;ON*79` desde terminal Bluetooth) | `ERR;PIN*29`, el buzzer no suena | OK | - |
| Umbral fuera de rango (50) | La app lo rechaza antes de enviar: "Umbral entre 15 y 45 C" | OK ([captura](docs/pruebas/06_umbral_fuera_de_rango.jpg)) | - |
| Desconectar el ESP32 con la app abierta | "Reintentando" y reconexión sola al volver la energía | OK ([antes](docs/pruebas/04_reconexion_reintentando.jpg), [después](docs/pruebas/05_reconexion_conectado.jpg)) | - |
| Comando enviado sin conexión | "Sin conexion: comando guardado"; se envía solo al reconectar | OK ([captura](docs/pruebas/03_comando_sin_conexion.jpg)) | - |
| Contingencia: buzzer en ON y la app cierra sesión | El ESP32 vuelve a `AUTO`, el buzzer se apaga y sigue el monitoreo local | OK | - |
| App instalada en dos celulares (Samsung Galaxy A16 y Huawei P20 Pro) | Funciona igual en ambos | OK | - |
