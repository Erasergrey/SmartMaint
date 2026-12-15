/*
  SmartMaint Mini BT - EVA2 (Aplicacion Android + Microcontrolador) INACAP
  ESP32 DevKit V1 + DHT11 + LED verde/rojo + buzzer activo + Bluetooth clasico (SPP)
  Autor: Mario Fuenzalida Riffo

  Protocolo (una linea por mensaje, terminada en '\n'):
    ESP32 -> app  L;<seq>;<temp>;<hum>;<estado>;<modo>*HH   lectura
                  OK;<cmd>;<valor>*HH                       comando aceptado
                  ERR;<motivo>*HH                           comando rechazado
    app -> ESP32  C;<pin>;UMBRAL;<grados>*HH                nuevo umbral PRECAUCION
                  C;<pin>;BUZZER;ON|OFF|AUTO*HH             control manual del actuador
  HH = XOR de todos los caracteres antes de '*', en hexadecimal (2 digitos).
*/
#include <Arduino.h>
#include <DHTesp.h>
#include <BluetoothSerial.h>

constexpr uint8_t PIN_DHT = 15;
constexpr uint8_t PIN_LED_VERDE = 18;
constexpr uint8_t PIN_LED_ROJO = 19;
constexpr uint8_t PIN_BUZZER = 23;
constexpr float HISTERESIS = 1.0f;
constexpr unsigned long INTERVALO_LECTURA_MS = 2500;
const char* NOMBRE_BT = "SmartMaint-ESP32";
// Codigo de acceso de los comandos. Cambiarlo antes de la demo y no subirlo al repositorio.
const char* PIN_COMANDOS = "1234";
constexpr float UMBRAL_MIN = 15.0f;
constexpr float UMBRAL_MAX = 45.0f;

struct Nivel {
  const char* nombre;
  float umbral;
  bool ledVerde;
  bool ledRojo;
  bool buzzer;
};

// Umbrales iniciales para sala de servidores / data center (operacion normal 20 a 26 C):
// critico desde 26 C, con dos avisos previos. El comando UMBRAL los mueve juntos (+1 y +2.5).
Nivel NIVELES[] = {
  { "NORMAL",      -100.0f, true,  false, false },
  { "PRECAUCION",    23.5f, true,  true,  false },
  { "ADVERTENCIA",   24.5f, false, true,  false },
  { "CRITICO",       26.0f, false, true,  true  },
};
const int CANTIDAD_NIVELES = sizeof(NIVELES) / sizeof(NIVELES[0]);
const Nivel NIVEL_ERROR = { "ERROR_SENSOR", 0.0f, false, true, false };

enum ModoBuzzer { AUTO, MANUAL_ON, MANUAL_OFF };

DHTesp dht;
BluetoothSerial bt;
unsigned long ultimaLectura = 0;
int nivelActual = -1;
ModoBuzzer modoBuzzer = AUTO;
uint32_t secuencia = 0;
bool clienteConectado = false;
String entrada;

// Lecturas guardadas mientras no hay app conectada; se envian al reconectar.
constexpr int TAM_BUFFER = 40;
String pendientes[TAM_BUFFER];
int inicioBuffer = 0;
int cantidadBuffer = 0;

uint8_t checksum(const String& s) {
  uint8_t cs = 0;
  for (size_t i = 0; i < s.length(); i++) cs ^= (uint8_t)s[i];
  return cs;
}

String conChecksum(const String& cuerpo) {
  char hex[4];
  snprintf(hex, sizeof(hex), "%02X", checksum(cuerpo));
  return cuerpo + "*" + hex;
}

void enviar(const String& cuerpo) {
  String linea = conChecksum(cuerpo);
  Serial.println("BT> " + linea);
  if (bt.hasClient()) bt.println(linea);
}

void guardarPendiente(const String& linea) {
  int pos = (inicioBuffer + cantidadBuffer) % TAM_BUFFER;
  pendientes[pos] = linea;
  if (cantidadBuffer < TAM_BUFFER) {
    cantidadBuffer++;
  } else {
    inicioBuffer = (inicioBuffer + 1) % TAM_BUFFER;  // lleno: se descarta la mas antigua
  }
}

void enviarPendientes() {
  while (cantidadBuffer > 0 && bt.hasClient()) {
    bt.println(pendientes[inicioBuffer]);
    inicioBuffer = (inicioBuffer + 1) % TAM_BUFFER;
    cantidadBuffer--;
  }
}

int calcularNivel(float t, int anterior) {
  int nuevo = 0;
  for (int i = 0; i < CANTIDAD_NIVELES; i++) {
    if (t >= NIVELES[i].umbral) nuevo = i;
  }
  for (int i = anterior; i > nuevo; i--) {
    if (t >= NIVELES[i].umbral - HISTERESIS) return i;
  }
  return nuevo;
}

const Nivel& nivelEnUso() {
  return nivelActual < 0 ? NIVEL_ERROR : NIVELES[nivelActual];
}

bool buzzerEncendido() {
  if (modoBuzzer == MANUAL_ON) return true;
  if (modoBuzzer == MANUAL_OFF) return false;
  return nivelEnUso().buzzer;
}

const char* nombreModo() {
  if (modoBuzzer == MANUAL_ON) return "MANUAL_ON";
  if (modoBuzzer == MANUAL_OFF) return "MANUAL_OFF";
  return "AUTO";
}

void aplicarSalidas() {
  const Nivel& n = nivelEnUso();
  digitalWrite(PIN_LED_VERDE, n.ledVerde ? HIGH : LOW);
  digitalWrite(PIN_LED_ROJO, n.ledRojo ? HIGH : LOW);
  digitalWrite(PIN_BUZZER, buzzerEncendido() ? HIGH : LOW);  // buzzer activo: HIGH fijo
}

void fijarUmbral(float precaucion) {
  NIVELES[1].umbral = precaucion;
  NIVELES[2].umbral = precaucion + 1.0f;
  NIVELES[3].umbral = precaucion + 2.5f;
}

// Valida formato, checksum, codigo de acceso y valor antes de obedecer.
void procesarComando(const String& linea) {
  Serial.println("BT< [" + linea + "]");  // muestra exactamente lo recibido, para diagnosticar
  int asterisco = linea.lastIndexOf('*');
  if (asterisco < 0 || linea.length() != (unsigned)asterisco + 3) { enviar("ERR;FORMATO"); return; }
  String cuerpo = linea.substring(0, asterisco);
  uint8_t esperado = (uint8_t)strtol(linea.substring(asterisco + 1).c_str(), nullptr, 16);
  if (checksum(cuerpo) != esperado) { enviar("ERR;CHECKSUM"); return; }

  // cuerpo = C;<pin>;<cmd>;<valor>
  int p1 = cuerpo.indexOf(';');
  int p2 = cuerpo.indexOf(';', p1 + 1);
  int p3 = cuerpo.indexOf(';', p2 + 1);
  if (p1 < 0 || p2 < 0 || p3 < 0 || cuerpo.substring(0, p1) != "C") { enviar("ERR;FORMATO"); return; }
  String pin = cuerpo.substring(p1 + 1, p2);
  String cmd = cuerpo.substring(p2 + 1, p3);
  String valor = cuerpo.substring(p3 + 1);
  if (pin != PIN_COMANDOS) { enviar("ERR;PIN"); return; }

  if (cmd == "UMBRAL") {
    char* fin;
    float t = strtof(valor.c_str(), &fin);
    if (*fin != '\0' || valor.length() == 0 || t < UMBRAL_MIN || t > UMBRAL_MAX) { enviar("ERR;VALOR"); return; }
    fijarUmbral(t);
    nivelActual = nivelActual < 0 ? -1 : 0;  // se recalcula con la proxima lectura
    enviar("OK;UMBRAL;" + String(t, 1));
  } else if (cmd == "BUZZER") {
    if (valor == "ON") modoBuzzer = MANUAL_ON;
    else if (valor == "OFF") modoBuzzer = MANUAL_OFF;
    else if (valor == "AUTO") modoBuzzer = AUTO;
    else { enviar("ERR;VALOR"); return; }
    aplicarSalidas();
    enviar("OK;BUZZER;" + valor);
  } else {
    enviar("ERR;COMANDO");
  }
}

void leerBluetooth() {
  while (bt.available()) {
    char c = (char)bt.read();
    if (c == '\r') continue;
    if (c == '\n') {
      entrada.trim();  // el teclado o la app pueden agregar espacios al inicio o al final
      if (entrada.length() > 0) procesarComando(entrada);
      entrada = "";
    } else if (entrada.length() < 64) {
      entrada += c;
    } else {
      entrada = "";  // linea demasiado larga: se descarta
    }
  }
}

void revisarConexion() {
  bool ahora = bt.hasClient();
  if (ahora && !clienteConectado) {
    Serial.println("App conectada. Enviando lecturas pendientes: " + String(cantidadBuffer));
    enviarPendientes();
  } else if (!ahora && clienteConectado) {
    // Contingencia: sin app, el control manual no puede quedar activo.
    modoBuzzer = AUTO;
    aplicarSalidas();
    Serial.println("App desconectada. Modo AUTO; lecturas se guardan hasta reconectar.");
  }
  clienteConectado = ahora;
}

void leerSensor() {
  TempAndHumidity dato = dht.getTempAndHumidity();
  bool valido = !(isnan(dato.temperature) || isnan(dato.humidity));
  nivelActual = valido ? calcularNivel(dato.temperature, nivelActual) : -1;
  aplicarSalidas();

  String cuerpo = "L;" + String(++secuencia) + ";" +
                  (valido ? String(dato.temperature, 1) : String("nan")) + ";" +
                  (valido ? String(dato.humidity, 1) : String("nan")) + ";" +
                  nivelEnUso().nombre + ";" + nombreModo();
  if (!valido) {
    Serial.print("ERROR DHT: ");
    Serial.println(dht.getStatusString());
  }
  if (bt.hasClient()) {
    enviar(cuerpo);
  } else {
    String linea = conChecksum(cuerpo);
    Serial.println("(sin app) " + linea);
    guardarPendiente(linea);
  }
}

void setup() {
  Serial.begin(115200);
  pinMode(PIN_LED_VERDE, OUTPUT);
  pinMode(PIN_LED_ROJO, OUTPUT);
  pinMode(PIN_BUZZER, OUTPUT);
  aplicarSalidas();
  dht.setup(PIN_DHT, DHTesp::DHT11);
  bt.begin(NOMBRE_BT);
  Serial.println("=== SmartMaint Mini BT / EVA2 ===");
  Serial.println(String("Bluetooth: ") + NOMBRE_BT);
}

void loop() {
  revisarConexion();
  leerBluetooth();
  unsigned long ahora = millis();
  if (ultimaLectura != 0 && ahora - ultimaLectura < INTERVALO_LECTURA_MS) return;
  ultimaLectura = ahora;
  leerSensor();
}
