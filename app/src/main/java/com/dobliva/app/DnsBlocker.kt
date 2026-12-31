package com.dobliva.app

import android.content.Context
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Bloqueador DNS real de Dobliva.
 *
 * El motor net-merge no ofrece hook DNS, así que TunProxy intercepta los
 * paquetes UDP al puerto 53 antes de entregarlos al motor y los pasa aquí:
 * dominio en listas -> respuesta 0.0.0.0 / :: ; si no, se reenvía la consulta
 * a 1.1.1.1 (respaldo 8.8.8.8) por un socket protegido fuera de la VPN.
 * La lista blanca manda sobre las listas. No ve DNS cifrado (DoH/DoT) de las
 * apps: eso lo declara la interfaz.
 */
object DnsBlocker {

    val LISTAS = listOf(
        Triple("StevenBlack", "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts", "dns_stevenblack.txt"),
        Triple("AdGuard", "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt", "dns_adguard.txt"),
        Triple("EasyList", "https://easylist.to/easylist/easylist.txt", "dns_easylist.txt")
    )

    @Volatile private var domains: Set<String> = emptySet()
    @Volatile private var loaded = false

    fun enabled(ctx: Context) = Prefs.bool(ctx, "dns_on", true)

    private fun selected(ctx: Context) = LISTAS.filter { Prefs.bool(ctx, "lista_${it.first}", true) }

    /** Carga las listas guardadas; descarga si faltan o tienen más de un día. */
    fun ensureLists(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        thread {
            if (!loaded) loadFromCache(app)
            val stale = selected(app).any { (_, _, file) ->
                val f = File(app.filesDir, file)
                !f.exists() || System.currentTimeMillis() - f.lastModified() > 24 * 3600_000L
            }
            if (force || stale) updateLists(app)
        }
    }

    private fun loadFromCache(ctx: Context) {
        val set = HashSet<String>()
        var newest = 0L
        for ((_, _, file) in selected(ctx)) {
            val f = File(ctx.filesDir, file)
            if (f.exists()) {
                runCatching { set.addAll(parse(f.readText())) }
                newest = maxOf(newest, f.lastModified())
            }
        }
        domains = set
        loaded = true
        DnsBus.domains = set.size
        DnsBus.updated = if (newest > 0) fmtDate(newest) else "sin descargar"
        restoreCounter(ctx)
    }

    fun updateLists(ctx: Context) {
        val app = ctx.applicationContext
        if (DnsBus.updating) return
        DnsBus.updating = true
        DnsBus.status = "Descargando listas…"
        thread {
            var ok = 0
            var fail = ""
            for ((name, url, file) in selected(app)) {
                try {
                    val text = URL(url).openStream().bufferedReader().use { it.readText() }
                    if (parse(text).size < 100) throw IllegalStateException("lista vacía")
                    File(app.filesDir, file).writeText(text)
                    ok++
                } catch (e: Exception) {
                    fail = "$name: ${e.message}"
                }
            }
            loadFromCache(app)
            DnsBus.updating = false
            DnsBus.status = when {
                ok == 0 -> "No se pudieron descargar las listas. $fail"
                fail.isNotEmpty() -> "Listas actualizadas, menos una. $fail"
                else -> "Listas al día: ${DnsBus.domains} dominios."
            }
        }
    }

    /** Dominios de un archivo hosts o de reglas tipo ||dominio^ (AdGuard/EasyList). */
    fun parse(text: String): Set<String> {
        val out = HashSet<String>()
        val domainRe = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")
        for (raw in text.lineSequence()) {
            var line = raw.trim().lowercase()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("!") ||
                line.startsWith("@@") || line.startsWith("[")
            ) continue
            line = line.substringBefore("#").trim()
            val candidate: String? = when {
                line.startsWith("||") -> line.removePrefix("||")
                    .substringBefore("^").substringBefore("/").substringBefore(":")
                    .substringBefore("$").trim()
                else -> {
                    val parts = line.split(Regex("\\s+"))
                    when {
                        parts.size >= 2 && (parts[0] == "0.0.0.0" || parts[0] == "127.0.0.1") -> parts[1]
                        parts.size == 1 -> parts[0]
                        else -> null
                    }
                }
            }
            val d = candidate?.removePrefix("*.")?.trim('.') ?: continue
            if (d != "localhost" && domainRe.matches(d)) out.add(d)
        }
        return out
    }

    private fun suffixMatch(domain: String, set: Set<String>): Boolean {
        var d = domain
        while (true) {
            if (d in set) return true
            val i = d.indexOf('.')
            if (i < 0) return false
            d = d.substring(i + 1)
        }
    }

    fun isBlocked(ctx: Context, domain: String): Boolean {
        val white = Prefs.str(ctx, "lista_blanca").lines()
            .map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
        if (suffixMatch(domain, white)) return false
        return suffixMatch(domain, domains)
    }

    private fun restoreCounter(ctx: Context) {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        DnsBus.blockedToday =
            if (Prefs.str(ctx, "dns_count_date") == today) Prefs.int(ctx, "dns_count") else 0
    }

    private fun countBlocked(ctx: Context) {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        if (Prefs.str(ctx, "dns_count_date") != today) {
            Prefs.setStr(ctx, "dns_count_date", today)
            Prefs.setInt(ctx, "dns_count", 0)
            DnsBus.blockedToday = 0
        }
        DnsBus.blockedToday += 1
        Prefs.setInt(ctx, "dns_count", DnsBus.blockedToday)
    }

    private fun log(domain: String, blocked: Boolean) {
        val hora = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        DnsBus.log = (listOf(DnsLogEntry(domain, hora, blocked)) + DnsBus.log).take(100)
    }

    /**
     * Procesa una consulta DNS (payload UDP). Devuelve el payload de respuesta.
     * protect marca el socket saliente para que no entre en la propia VPN.
     */
    fun handleQuery(ctx: Context, query: ByteArray, protect: (DatagramSocket) -> Boolean): ByteArray {
        val (domain, qtype, questionEnd) = parseQuestion(query)
            ?: return servfail(query)
        if (isBlocked(ctx, domain)) {
            countBlocked(ctx)
            log(domain, true)
            return blockedResponse(query, qtype, questionEnd)
        }
        val resp = forward(query, protect)
        log(domain, false)
        return resp ?: servfail(query)
    }

    private fun forward(query: ByteArray, protect: (DatagramSocket) -> Boolean): ByteArray? {
        for (server in listOf("1.1.1.1", "8.8.8.8")) {
            try {
                DatagramSocket().use { sock ->
                    protect(sock)
                    sock.soTimeout = 3000
                    val addr = InetAddress.getByName(server)
                    sock.send(DatagramPacket(query, query.size, addr, 53))
                    val buf = ByteArray(4096)
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    return buf.copyOf(pkt.length)
                }
            } catch (e: Exception) {
                // prueba el siguiente servidor
            }
        }
        return null
    }

    /** Devuelve (dominio, qtype, fin de la pregunta) o null si no se entiende. */
    private fun parseQuestion(q: ByteArray): Triple<String, Int, Int>? {
        if (q.size < 12) return null
        val qd = ((q[4].toInt() and 0xFF) shl 8) or (q[5].toInt() and 0xFF)
        if (qd < 1) return null
        var i = 12
        val labels = mutableListOf<String>()
        while (i < q.size) {
            val len = q[i].toInt() and 0xFF
            if (len == 0) { i++; break }
            if (len and 0xC0 != 0 || i + 1 + len > q.size) return null
            labels.add(String(q, i + 1, len, Charsets.US_ASCII).lowercase())
            i += 1 + len
        }
        if (i + 4 > q.size || labels.isEmpty()) return null
        val qtype = ((q[i].toInt() and 0xFF) shl 8) or (q[i + 1].toInt() and 0xFF)
        return Triple(labels.joinToString("."), qtype, i + 4)
    }

    private fun header(query: ByteArray, flags: Int, answers: Int): ByteArray {
        val out = ByteArray(12)
        out[0] = query[0]; out[1] = query[1]
        out[2] = (flags shr 8).toByte(); out[3] = flags.toByte()
        out[5] = 1 // QDCOUNT
        out[7] = answers.toByte() // ANCOUNT
        return out
    }

    private fun blockedResponse(query: ByteArray, qtype: Int, questionEnd: Int): ByteArray {
        val question = query.copyOfRange(12, questionEnd)
        val rdata: ByteArray? = when (qtype) {
            1 -> byteArrayOf(0, 0, 0, 0) // A -> 0.0.0.0
            28 -> ByteArray(16) // AAAA -> ::
            else -> null
        }
        if (rdata == null) return header(query, 0x8180, 0) + question
        val answer = byteArrayOf(
            0xC0.toByte(), 0x0C,
            (qtype shr 8).toByte(), qtype.toByte(),
            0, 1, // clase IN
            0, 0, 0, 60, // TTL
            (rdata.size shr 8).toByte(), rdata.size.toByte()
        ) + rdata
        return header(query, 0x8180, 1) + question + answer
    }

    private fun servfail(query: ByteArray): ByteArray {
        if (query.size < 12) return query
        val parsed = parseQuestion(query)
        val question = if (parsed != null) query.copyOfRange(12, parsed.third) else ByteArray(0)
        return header(query, 0x8182, 0) + question
    }

    private fun fmtDate(ms: Long): String =
        SimpleDateFormat("d MMM yyyy HH:mm", Locale("es")).format(Date(ms))
}
