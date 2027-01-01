package com.dobliva.app

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.FileDescriptor
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Puente de paquetes entre el TUN de Android y el motor net-merge.
 *
 * El motor no tiene hook DNS ni reglas por app, así que los paquetes pasan
 * primero por aquí: UDP al puerto 53 va al bloqueador DNS y los paquetes de
 * apps bloqueadas por el firewall se descartan. El resto se entrega al motor
 * por un socketpair SOCK_DGRAM, que conserva el límite de cada paquete.
 */
class TunProxy(
    private val ctx: Context,
    private val tunFd: FileDescriptor,
    private val engineFd: FileDescriptor,
    private val protect: (DatagramSocket) -> Boolean,
    private val wifiPresent: () -> Boolean,
    private val datosPresent: () -> Boolean
) {
    @Volatile private var running = false
    private val dnsPool = Executors.newFixedThreadPool(4)
    private val tunLock = Any()
    private val engineLock = Any()
    private val connectivity by lazy { ctx.getSystemService(ConnectivityManager::class.java) }
    private val uidCache = HashMap<String, Int>()
    private var fgCacheAt = 0L
    private var fgPkgs: Set<String> = emptySet()

    fun start() {
        running = true
        thread(name = "tun-in") { pump(fromTun = true) }
        thread(name = "tun-out") { pump(fromTun = false) }
    }

    fun stop() {
        running = false
        dnsPool.shutdownNow()
        runCatching { Os.close(engineFd) }
    }

    private fun pump(fromTun: Boolean) {
        val buf = ByteArray(16384)
        val src = if (fromTun) tunFd else engineFd
        while (running) {
            val n = try {
                Os.read(src, buf, 0, buf.size)
            } catch (e: ErrnoException) {
                if (running) Thread.sleep(50)
                continue
            } catch (e: Exception) {
                break
            }
            if (n <= 0) {
                if (!running) break
                continue
            }
            val packet = buf.copyOf(n)
            if (fromTun) onOutbound(packet) else writeTun(packet)
        }
    }

    private fun writeTun(packet: ByteArray) {
        synchronized(tunLock) {
            runCatching { Os.write(tunFd, packet, 0, packet.size) }
        }
    }

    private fun writeEngine(packet: ByteArray) {
        synchronized(engineLock) {
            runCatching { Os.write(engineFd, packet, 0, packet.size) }
        }
    }

    private data class Flow(
        val version: Int, val proto: Int,
        val src: ByteArray, val dst: ByteArray,
        val srcPort: Int, val dstPort: Int,
        val payloadOff: Int, val payloadLen: Int
    )

    private fun parse(p: ByteArray): Flow? {
        if (p.isEmpty()) return null
        return when (p[0].toInt() shr 4) {
            4 -> {
                if (p.size < 20) return null
                val ihl = (p[0].toInt() and 0x0F) * 4
                if (ihl < 20 || p.size < ihl + 8) return null
                val proto = p[9].toInt() and 0xFF
                if (proto != 6 && proto != 17) return Flow(4, proto, p.copyOfRange(12, 16), p.copyOfRange(16, 20), 0, 0, ihl, p.size - ihl)
                val total = ((p[2].toInt() and 0xFF) shl 8) or (p[3].toInt() and 0xFF)
                val end = if (total in ihl..p.size) total else p.size
                val udpLen = if (proto == 17 && end >= ihl + 8)
                    ((p[ihl + 4].toInt() and 0xFF) shl 8) or (p[ihl + 5].toInt() and 0xFF) else 0
                val payloadEnd = if (proto == 17 && udpLen >= 8 && ihl + udpLen <= end) ihl + udpLen else end
                Flow(
                    4, proto, p.copyOfRange(12, 16), p.copyOfRange(16, 20),
                    ((p[ihl].toInt() and 0xFF) shl 8) or (p[ihl + 1].toInt() and 0xFF),
                    ((p[ihl + 2].toInt() and 0xFF) shl 8) or (p[ihl + 3].toInt() and 0xFF),
                    ihl + 8, maxOf(0, payloadEnd - ihl - 8)
                )
            }
            6 -> {
                if (p.size < 48) return null
                var next = p[6].toInt() and 0xFF
                var off = 40
                // Salta cabeceras de extensión conocidas.
                while (next in intArrayOf(0, 43, 60) && off + 2 <= p.size) {
                    val len = ((p[off + 1].toInt() and 0xFF) + 1) * 8
                    next = p[off].toInt() and 0xFF
                    off += len
                }
                if ((next != 6 && next != 17) || p.size < off + 8) {
                    return Flow(6, next, p.copyOfRange(8, 24), p.copyOfRange(24, 40), 0, 0, off, p.size - off)
                }
                Flow(
                    6, next, p.copyOfRange(8, 24), p.copyOfRange(24, 40),
                    ((p[off].toInt() and 0xFF) shl 8) or (p[off + 1].toInt() and 0xFF),
                    ((p[off + 2].toInt() and 0xFF) shl 8) or (p[off + 3].toInt() and 0xFF),
                    off + 8, maxOf(0, p.size - off - 8)
                )
            }
            else -> null
        }
    }

    private fun onOutbound(packet: ByteArray) {
        val flow = parse(packet)
        if (flow == null) { writeEngine(packet); return }

        // 1) DNS: UDP puerto 53 con el bloqueador encendido.
        if (flow.proto == 17 && flow.dstPort == 53 && DnsBlocker.enabled(ctx)) {
            val query = packet.copyOfRange(flow.payloadOff, flow.payloadOff + flow.payloadLen)
            dnsPool.execute {
                val resp = runCatching { DnsBlocker.handleQuery(ctx, query, protect) }.getOrNull()
                if (resp != null && running) writeTun(buildResponse(flow, resp))
            }
            return
        }

        // 2) Firewall por app.
        if ((flow.proto == 6 || flow.proto == 17) && firewallDrops(flow)) return

        writeEngine(packet)
    }

    private fun ownerUid(flow: Flow): Int {
        val key = "${flow.proto}|${flow.src.joinToString(".")}|${flow.srcPort}|${flow.dst.joinToString(".")}|${flow.dstPort}"
        uidCache[key]?.let { return it }
        val uid = try {
            if (android.os.Build.VERSION.SDK_INT < 29) return -1
            connectivity.getConnectionOwnerUid(
                flow.proto,
                InetSocketAddress(InetAddress.getByAddress(flow.src), flow.srcPort),
                InetSocketAddress(InetAddress.getByAddress(flow.dst), flow.dstPort)
            )
        } catch (e: Exception) { -1 }
        if (uidCache.size > 2000) uidCache.clear()
        uidCache[key] = uid
        return uid
    }

    private fun foregroundPkgs(): Set<String> {
        val now = System.currentTimeMillis()
        if (now - fgCacheAt < 2000) return fgPkgs
        fgCacheAt = now
        fgPkgs = try {
            val am = ctx.getSystemService(ActivityManager::class.java)
            am.runningAppProcesses
                ?.filter { it.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE }
                ?.flatMap { it.pkgList.toList() }?.toSet() ?: emptySet()
        } catch (e: Exception) { emptySet() }
        return fgPkgs
    }

    /**
     * Reglas: 0 Permitir, 1 Solo primer plano, 2 Bloquear, por red.
     * Bloquear en ambas redes descarta todo. Bloquear en una sola descarta
     * cuando esa es la única red presente (con ambas, el motor elige la red
     * por conexión y la parte de datos la refuerza Shizuku/netpolicy).
     */
    private fun firewallDrops(flow: Flow): Boolean {
        val rules = Firewall.rules(ctx)
        if (rules.isEmpty()) return false
        val uid = ownerUid(flow)
        if (uid < 0) return false
        val pkgs = ctx.packageManager.getPackagesForUid(uid)?.toList() ?: return false
        val pkg = pkgs.firstOrNull { rules.containsKey("$it|wifi") || rules.containsKey("$it|datos") }
            ?: return false
        val wifi = rules["$pkg|wifi"] ?: 0
        val datos = rules["$pkg|datos"] ?: 0
        if (wifi == 0 && datos == 0) return false
        val fg = pkg in foregroundPkgs()
        return when {
            wifi == 2 && datos == 2 -> true
            wifi == 1 && datos == 1 -> !fg
            wifi == 2 && !datosPresent() -> true
            datos == 2 && !wifiPresent() -> true
            wifi == 1 && !datosPresent() -> !fg
            datos == 1 && !wifiPresent() -> !fg
            else -> false
        }
    }

    private fun buildResponse(flow: Flow, payload: ByteArray): ByteArray {
        return if (flow.version == 4) {
            val total = 20 + 8 + payload.size
            val p = ByteArray(total)
            p[0] = 0x45
            p[2] = (total shr 8).toByte(); p[3] = total.toByte()
            p[6] = 0x40 // DF
            p[8] = 64 // TTL
            p[9] = 17
            flow.dst.copyInto(p, 12)
            flow.src.copyInto(p, 16)
            val ipSum = checksum(p, 0, 20)
            p[10] = (ipSum shr 8).toByte(); p[11] = ipSum.toByte()
            putUdp(p, 20, flow.dstPort, flow.srcPort, payload)
            val udpSum = udpChecksum(flow.dst, flow.src, p, 20, 8 + payload.size)
            p[26] = (udpSum shr 8).toByte(); p[27] = udpSum.toByte()
            p
        } else {
            val total = 40 + 8 + payload.size
            val p = ByteArray(total)
            p[0] = 0x60
            val plen = 8 + payload.size
            p[4] = (plen shr 8).toByte(); p[5] = plen.toByte()
            p[6] = 17
            p[7] = 64
            flow.dst.copyInto(p, 8)
            flow.src.copyInto(p, 24)
            putUdp(p, 40, flow.dstPort, flow.srcPort, payload)
            val udpSum = udpChecksum(flow.dst, flow.src, p, 40, plen)
            p[46] = (udpSum shr 8).toByte(); p[47] = udpSum.toByte()
            p
        }
    }

    private fun putUdp(p: ByteArray, off: Int, srcPort: Int, dstPort: Int, payload: ByteArray) {
        p[off] = (srcPort shr 8).toByte(); p[off + 1] = srcPort.toByte()
        p[off + 2] = (dstPort shr 8).toByte(); p[off + 3] = dstPort.toByte()
        val len = 8 + payload.size
        p[off + 4] = (len shr 8).toByte(); p[off + 5] = len.toByte()
        payload.copyInto(p, off + 8)
    }

    private fun checksum(data: ByteArray, off: Int, len: Int): Int {
        var sum = 0L
        var i = off
        while (i + 1 < off + len) {
            sum += ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < off + len) sum += (data[i].toInt() and 0xFF) shl 8
        while (sum shr 16 != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
        return (sum.inv() and 0xFFFF).toInt()
    }

    private fun udpChecksum(src: ByteArray, dst: ByteArray, packet: ByteArray, udpOff: Int, udpLen: Int): Int {
        val pseudo = ByteArray(src.size + dst.size + 4 + udpLen)
        src.copyInto(pseudo, 0)
        dst.copyInto(pseudo, src.size)
        val o = src.size + dst.size
        if (src.size == 4) {
            pseudo[o + 1] = 17
            pseudo[o + 2] = (udpLen shr 8).toByte(); pseudo[o + 3] = udpLen.toByte()
        } else {
            pseudo[o] = (udpLen shr 24).toByte(); pseudo[o + 1] = (udpLen shr 16).toByte()
            pseudo[o + 2] = (udpLen shr 8).toByte(); pseudo[o + 3] = udpLen.toByte()
            // el campo siguiente de la pseudo-cabecera v6 lleva el protocolo en el último byte
            val p2 = ByteArray(pseudo.size + 4)
            pseudo.copyInto(p2, 0, 0, o + 4)
            p2[o + 7] = 17
            packet.copyInto(p2, o + 8, udpOff, udpOff + udpLen)
            val s = checksum(p2, 0, p2.size)
            return if (s == 0) 0xFFFF else s
        }
        packet.copyInto(pseudo, o + 4, udpOff, udpOff + udpLen)
        val s = checksum(pseudo, 0, pseudo.size)
        return if (s == 0) 0xFFFF else s
    }

    companion object {
        /** Par de sockets datagrama: [para el motor, para el puente]. */
        fun socketPair(): Array<FileDescriptor> {
            val pair = arrayOf(FileDescriptor(), FileDescriptor())
            Os.socketpair(OsConstants.AF_UNIX, OsConstants.SOCK_DGRAM, 0, pair[0], pair[1])
            for (fd in pair) {
                runCatching { Os.setsockoptInt(fd, OsConstants.SOL_SOCKET, OsConstants.SO_RCVBUF, 1 shl 20) }
                runCatching { Os.setsockoptInt(fd, OsConstants.SOL_SOCKET, OsConstants.SO_SNDBUF, 1 shl 20) }
            }
            return pair
        }
    }
}
