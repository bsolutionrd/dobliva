package com.dobliva.app

import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONObject
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread

/**
 * Firewall por app de Dobliva.
 *
 * Dos capas reales:
 * 1) Dentro del túnel (TunProxy): bloquear en ambas redes descarta todo el
 *    tráfico de la app; bloquear en una red descarta cuando esa es la única
 *    presente; «solo primer plano» en ambas descarta en segundo plano.
 * 2) Con Shizuku (shell sin root): `cmd netpolicy` pone la app en la lista
 *    negra de datos en segundo plano cuando la regla de datos no es Permitir,
 *    y `cmd appops` corta el fondo cuando ambas redes son «solo primer plano».
 *    Cada comando se verifica por su código de salida y el error real se
 *    muestra en pantalla; si Samsung lo rechaza, se dice.
 */
object Firewall {

    enum class ShizukuState(val label: String) {
        NO_INSTALADO("Shizuku no está instalado"),
        NO_CORRIENDO("Shizuku instalado, pero no está corriendo"),
        SIN_PERMISO("Shizuku corriendo, falta autorizar a Dobliva"),
        AUTORIZADO("Shizuku autorizado")
    }

    fun rules(ctx: Context): Map<String, Int> = parseRules(Prefs.str(ctx, "fw_rules"))

    fun saveRules(ctx: Context, rules: Map<String, Int>) =
        Prefs.setStr(ctx, "fw_rules", encodeRules(rules))

    fun shizukuState(ctx: Context): ShizukuState {
        val installed = runCatching {
            ctx.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
        }.isSuccess
        if (!installed) return ShizukuState.NO_INSTALADO
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) return ShizukuState.NO_CORRIENDO
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        return if (granted) ShizukuState.AUTORIZADO else ShizukuState.SIN_PERMISO
    }

    fun requestPermission() {
        runCatching { Shizuku.requestPermission(1001) }
    }

    private data class CmdResult(val code: Int, val out: String)

    private fun shell(cmd: String): CmdResult {
        return try {
            val proc = Shizuku.newProcess(arrayOf("sh", "-c", cmd), null, null)
            val out = StringBuilder()
            val t = thread {
                runCatching {
                    proc.inputStream.bufferedReader().forEachLine { out.appendLine(it) }
                    proc.errorStream.bufferedReader().forEachLine { out.appendLine(it) }
                }
            }
            val code = proc.waitFor()
            t.join(2000)
            CmdResult(code, out.toString().trim())
        } catch (e: Exception) {
            CmdResult(-1, e.message ?: "error desconocido")
        }
    }

    /**
     * Aplica las reglas guardadas vía Shizuku. Devuelve el resumen por el
     * callback en el hilo principal de la UI (FwBus).
     */
    fun applyWithShizuku(ctx: Context) {
        val app = ctx.applicationContext
        val state = shizukuState(app)
        FwBus.state = state.label
        if (state != ShizukuState.AUTORIZADO) {
            FwBus.lastResult = when (state) {
                ShizukuState.NO_INSTALADO ->
                    "Instala Shizuku y actívalo (depuración inalámbrica) para reforzar el bloqueo de datos. " +
                        "El bloqueo dentro de Dobliva ya funciona con la VPN encendida."
                ShizukuState.NO_CORRIENDO ->
                    "Abre Shizuku y actívalo; luego vuelve aquí. El bloqueo dentro de Dobliva ya funciona con la VPN encendida."
                else -> "Toca «Autorizar en Shizuku» y acepta en la ventana de Shizuku."
            }
            return
        }
        FwBus.applying = true
        thread {
            val rules = rules(app)
            val pkgs = rules.keys.map { it.substringBefore("|") }.distinct()
            var ok = 0
            val errors = mutableListOf<String>()
            for (pkg in pkgs) {
                val uid = runCatching {
                    app.packageManager.getApplicationInfo(pkg, 0).uid
                }.getOrNull() ?: continue
                val wifi = rules["$pkg|wifi"] ?: 0
                val datos = rules["$pkg|datos"] ?: 0
                val cmds = mutableListOf<String>()
                // Datos: no Permitir -> lista negra de fondo en redes medidas.
                cmds += if (datos == 0) "cmd netpolicy remove restrict-background-blacklist $uid"
                        else "cmd netpolicy add restrict-background-blacklist $uid"
                // Ambas «solo primer plano» -> sin fondo en ninguna red.
                cmds += if (wifi == 1 && datos == 1)
                    "cmd appops set --uid $pkg RUN_ANY_IN_BACKGROUND ignore"
                else
                    "cmd appops set --uid $pkg RUN_ANY_IN_BACKGROUND default"
                var pkgOk = true
                for (cmd in cmds) {
                    val r = shell(cmd)
                    if (r.code != 0) {
                        pkgOk = false
                        errors += "$pkg: ${r.out.ifBlank { "código ${r.code}" }}"
                    }
                }
                if (pkgOk) ok++
            }
            FwBus.applying = false
            FwBus.lastResult = when {
                pkgs.isEmpty() -> "No hay reglas que aplicar todavía."
                errors.isEmpty() -> "Reglas aplicadas con Shizuku en $ok app(s)."
                else -> "Aplicadas en $ok app(s). Falló: ${errors.joinToString(" · ")}"
            }
        }
    }

    fun exportJson(ctx: Context): String {
        val obj = JSONObject()
        for ((k, v) in rules(ctx)) obj.put(k, v)
        return obj.toString(2)
    }

    fun importJson(ctx: Context, text: String): String {
        return try {
            val obj = JSONObject(text)
            val map = mutableMapOf<String, Int>()
            for (k in obj.keys()) {
                val v = obj.optInt(k, 0)
                if (k.contains("|") && v in 0..2) map[k] = v
            }
            if (map.isEmpty()) return "El texto no trae reglas válidas."
            saveRules(ctx, map)
            "Importadas ${map.size} reglas."
        } catch (e: Exception) {
            "No se pudo importar: ${e.message}"
        }
    }
}

fun parseRules(s: String): Map<String, Int> =
    s.split(";").mapNotNull {
        val p = it.split("=")
        if (p.size == 2) p[0] to (p[1].toIntOrNull() ?: 0) else null
    }.toMap()

fun encodeRules(m: Map<String, Int>): String =
    m.entries.filter { it.value != 0 }.joinToString(";") { "${it.key}=${it.value}" }
