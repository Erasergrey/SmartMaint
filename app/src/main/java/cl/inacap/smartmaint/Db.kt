package cl.inacap.smartmaint

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

// SQLite local: usuarios (clave como hash PBKDF2 + salt), lecturas y comandos pendientes.
class Db(context: Context) : SQLiteOpenHelper(context, "smartmaint.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE usuarios (usuario TEXT PRIMARY KEY, salt TEXT NOT NULL, hash TEXT NOT NULL)")
        db.execSQL(
            "CREATE TABLE lecturas (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, seq INTEGER, " +
                "temp REAL, hum REAL, estado TEXT NOT NULL, modo TEXT NOT NULL)"
        )
        db.execSQL("CREATE TABLE pendientes (id INTEGER PRIMARY KEY AUTOINCREMENT, linea TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun hayUsuarios(): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM usuarios LIMIT 1", null).use { it.moveToFirst() }

    // Solo se permite registrar el primer usuario: despues, nadie sin cuenta puede crear una.
    fun registrar(usuario: String, clave: CharArray): Boolean {
        if (hayUsuarios()) return false
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val valores = ContentValues().apply {
            put("usuario", usuario)
            put("salt", b64(salt))
            put("hash", b64(hash(clave, salt)))
        }
        return writableDatabase.insert("usuarios", null, valores) != -1L
    }

    fun validar(usuario: String, clave: CharArray): Boolean =
        readableDatabase.rawQuery("SELECT salt, hash FROM usuarios WHERE usuario = ?", arrayOf(usuario)).use {
            if (!it.moveToFirst()) return false
            val salt = Base64.getDecoder().decode(it.getString(0))
            val guardado = Base64.getDecoder().decode(it.getString(1))
            MessageDigest.isEqual(hash(clave, salt), guardado)
        }

    fun guardarLectura(l: Lectura) {
        writableDatabase.insert("lecturas", null, ContentValues().apply {
            put("ts", l.ts)
            put("seq", l.seq)
            put("temp", l.temp)
            put("hum", l.hum)
            put("estado", l.estado)
            put("modo", l.modo)
        })
    }

    fun lecturas(limite: Int = 200): List<Lectura> =
        readableDatabase.rawQuery(
            "SELECT seq, temp, hum, estado, modo, ts FROM lecturas ORDER BY id DESC LIMIT $limite", null
        ).use {
            buildList {
                while (it.moveToNext()) add(
                    Lectura(
                        it.getInt(0),
                        if (it.isNull(1)) null else it.getDouble(1),
                        if (it.isNull(2)) null else it.getDouble(2),
                        it.getString(3), it.getString(4), it.getLong(5)
                    )
                )
            }
        }

    fun guardarPendiente(linea: String) {
        writableDatabase.insert("pendientes", null, ContentValues().apply { put("linea", linea) })
    }

    fun pendientes(): List<Pair<Long, String>> =
        readableDatabase.rawQuery("SELECT id, linea FROM pendientes ORDER BY id", null).use {
            buildList { while (it.moveToNext()) add(it.getLong(0) to it.getString(1)) }
        }

    fun borrarPendiente(id: Long) {
        writableDatabase.delete("pendientes", "id = ?", arrayOf(id.toString()))
    }

    private fun hash(clave: CharArray, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(clave, salt, 60_000, 256)).encoded

    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
}
