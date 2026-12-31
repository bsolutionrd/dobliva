package com.dobliva.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class Mode(val label: String, val desc: String) {
    EQUILIBRIO("Equilibrio inteligente", "Reparte según la velocidad real de cada red."),
    VELOCIDAD("Velocidad máxima", "Usa las dos redes a fondo, sin límites."),
    RESPALDO("Respaldo automático", "Wi-Fi manda; los datos solo entran si el Wi-Fi cae o va lento.")
}

data class NetUi(
    val name: String,
    val present: Boolean = false,
    val state: String = "sin red",
    val mbpsDown: Double = 0.0,
    val mbpsUp: Double = 0.0,
    val weight: Double = 0.0,
    val pingMs: Long = -1,
    val ip: String = "—"
)

object EngineBus {
    var running by mutableStateOf(false)
    var starting by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var wifi by mutableStateOf(NetUi("Wi-Fi"))
    var datos by mutableStateOf(NetUi("Datos móviles"))
    var mode by mutableStateOf(Mode.EQUILIBRIO)
    var dark by mutableStateOf(false)
    var dataUsedTodayGb by mutableStateOf(0.0)
    var dataCut by mutableStateOf(false)
}

data class DnsLogEntry(val domain: String, val hora: String, val blocked: Boolean)

object DnsBus {
    var blockedToday by mutableStateOf(0)
    var log by mutableStateOf<List<DnsLogEntry>>(emptyList())
    var domains by mutableStateOf(0)
    var updated by mutableStateOf("sin descargar")
    var updating by mutableStateOf(false)
    var status by mutableStateOf("")
}

object FwBus {
    var state by mutableStateOf("")
    var lastResult by mutableStateOf("")
    var applying by mutableStateOf(false)
}

object Prefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("dobliva", Context.MODE_PRIVATE)
    fun mode(ctx: Context): Mode =
        runCatching { Mode.valueOf(p(ctx).getString("mode", Mode.EQUILIBRIO.name)!!) }.getOrDefault(Mode.EQUILIBRIO)
    fun setMode(ctx: Context, m: Mode) = p(ctx).edit().putString("mode", m.name).apply()
    fun bool(ctx: Context, k: String, def: Boolean = false) = p(ctx).getBoolean(k, def)
    fun setBool(ctx: Context, k: String, v: Boolean) = p(ctx).edit().putBoolean(k, v).apply()
    fun str(ctx: Context, k: String, def: String = "") = p(ctx).getString(k, def) ?: def
    fun setStr(ctx: Context, k: String, v: String) = p(ctx).edit().putString(k, v).apply()
    fun int(ctx: Context, k: String, def: Int = 0) = p(ctx).getInt(k, def)
    fun setInt(ctx: Context, k: String, v: Int) = p(ctx).edit().putInt(k, v).apply()
    fun long(ctx: Context, k: String, def: Long = 0) = p(ctx).getLong(k, def)
    fun setLong(ctx: Context, k: String, v: Long) = p(ctx).edit().putLong(k, v).apply()
}
