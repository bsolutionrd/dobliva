package com.dobliva.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * VPN local de Dobliva: captura el tráfico en un TUN y el motor net-merge (MIT)
 * abre cada conexión nueva por Wi-Fi o por datos móviles. La propia app queda
 * fuera de la VPN para que los sockets del motor salgan directos.
 */
class DoblivaVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.dobliva.app.START"
        const val ACTION_STOP = "com.dobliva.app.STOP"
        const val ACTION_MODE = "com.dobliva.app.MODE"
        private const val CHANNEL = "estado"
        private const val NOTIF_ID = 1
        private const val MTU = 9000

        fun start(ctx: Context) =
            ctx.startForegroundService(Intent(ctx, DoblivaVpnService::class.java).setAction(ACTION_START))
        fun stop(ctx: Context) =
            ctx.startService(Intent(ctx, DoblivaVpnService::class.java).setAction(ACTION_STOP))
        fun applyMode(ctx: Context) =
            ctx.startService(Intent(ctx, DoblivaVpnService::class.java).setAction(ACTION_MODE))
    }

    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private var tun: ParcelFileDescriptor? = null
    private var proxy: TunProxy? = null
    private var lastDatosBytes = -1L
    private var tracker: NetworkTracker? = null
    private var nets: List<NetworkTracker.Tracked> = emptyList()
    private val main = Handler(Looper.getMainLooper())
    private var tickCount = 0

    private val ownerResolver = object : netmerge.OwnerResolver {
        override fun ownerUid(proto: Long, srcIP: String, srcPort: Long, dstIP: String, dstPort: Long): Long {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1
            return try {
                connectivity.getConnectionOwnerUid(
                    proto.toInt(),
                    InetSocketAddress(InetAddress.getByName(srcIP), srcPort.toInt()),
                    InetSocketAddress(InetAddress.getByName(dstIP), dstPort.toInt())
                ).toLong()
            } catch (e: Exception) { -1 }
        }
    }

    private val refresh = object : Runnable {
        override fun run() {
            sampleStats()
            if (tickCount++ % 5 == 0) measurePings()
            if (tickCount % 2 == 0) updateNotification()
            main.postDelayed(this, 1000)
        }
    }
    private val establishAnyway = Runnable { establish() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { shutdown(); return START_NOT_STICKY }
            ACTION_MODE -> { applyModeToEngine(); checkDataLimit(force = true); pushNetworks(); return START_STICKY }
        }
        goForeground()
        if (!EngineBus.running && !EngineBus.starting) begin()
        return START_STICKY
    }

    private fun begin() {
        EngineBus.starting = true
        EngineBus.error = null
        EngineBus.mode = Prefs.mode(this)
        runCatching { netmerge.Netmerge.startMonitor() }
        DnsBlocker.ensureLists(this)
        Firewall.applyWithShizuku(this)
        restoreDataUsage()
        applyModeToEngine()
        val t = NetworkTracker(this) { list -> main.post { onNetworks(list) } }
        tracker = t
        t.start()
        main.removeCallbacks(refresh)
        main.post(refresh)
        main.postDelayed(establishAnyway, 3000)
    }

    private fun applyModeToEngine() {
        // Equilibrio y Velocidad: pesos automáticos según velocidad medida.
        // Respaldo: pesos fijos (Wi-Fi manda) vía el campo weight de setNetworks.
        runCatching { netmerge.Netmerge.setAutoWeights(EngineBus.mode != Mode.RESPALDO) }
        if (EngineBus.mode == Mode.VELOCIDAD) {
            runCatching { netmerge.Netmerge.setLimit("Wi-Fi", 0.0) }
            runCatching { netmerge.Netmerge.setLimit("Datos móviles", 0.0) }
        }
    }

    private fun onNetworks(list: List<NetworkTracker.Tracked>) {
        nets = list
        pushNetworks()
        if (EngineBus.starting && tun == null && list.isNotEmpty()) establish()
    }

    private fun pushNetworks() {
        val arr = JSONArray()
        for (n in nets) {
            if (EngineBus.dataCut && n.transport == NetworkCapabilities.TRANSPORT_CELLULAR) continue
            val weight = when {
                EngineBus.mode != Mode.RESPALDO -> 0.0
                n.transport == NetworkCapabilities.TRANSPORT_CELLULAR -> 0.05
                else -> 1.0
            }
            arr.put(
                JSONObject()
                    .put("name", n.name)
                    .put("handle", n.network.networkHandle.toString())
                    .put("v4", n.v4)
                    .put("v6", n.v6)
                    .put("weight", weight)
                    .put("downKbps", n.downKbps)
                    .put("subnets", JSONArray(n.subnets))
            )
        }
        runCatching { netmerge.Netmerge.setNetworks(arr.toString()) }
        if (tun != null && nets.isNotEmpty()) {
            runCatching { setUnderlyingNetworks(nets.map { it.network }.toTypedArray()) }
        }
    }

    private fun establish() {
        main.removeCallbacks(establishAnyway)
        if (tun != null || !EngineBus.starting) return
        val builder = Builder()
            .setSession("Dobliva")
            .setMtu(MTU)
            .addAddress("198.18.0.1", 24)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("1.1.1.1")
            .addDnsServer("8.8.8.8")
            .setConfigureIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
                )
            )
        runCatching { builder.addDisallowedApplication(packageName) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)
        runCatching {
            builder.addAddress("fd64:6f62:6c69::1", 64)
            builder.addRoute("::", 0)
            builder.addDnsServer("2606:4700:4700::1111")
        }
        if (nets.isNotEmpty()) builder.setUnderlyingNetworks(nets.map { it.network }.toTypedArray())
        val pfd = try { builder.establish() } catch (e: Exception) { null }
        if (pfd == null) {
            fail("Android no permitió encender la VPN. Revisa que otra VPN (BlackBlockADS, NeblixVPN) no esté activa.")
            return
        }
        tun = pfd
        pushNetworks()
        try {
            netmerge.Netmerge.setOwnerResolver(ownerResolver)
            // Puente propio: DNS y firewall se aplican antes del motor.
            val pair = TunProxy.socketPair()
            val enginePfd = ParcelFileDescriptor.dup(pair[0])
            runCatching { android.system.Os.close(pair[0]) }
            netmerge.Netmerge.start(enginePfd.detachFd().toLong(), MTU.toLong())
            proxy = TunProxy(
                this, pfd.fileDescriptor, pair[1],
                protect = { true }, // la app está fuera de su VPN: el DNS saliente no entra al túnel
                wifiPresent = { nets.any { it.name.startsWith("Wi-Fi") } },
                datosPresent = { !EngineBus.dataCut && nets.any { it.name.startsWith("Datos") } }
            ).also { it.start() }
        } catch (e: Exception) {
            fail("El motor no pudo arrancar: ${e.message}")
            return
        }
        EngineBus.starting = false
        EngineBus.running = true
        updateNotification()
    }

    private fun sampleStats() {
        val json = runCatching { netmerge.Netmerge.stats() }.getOrNull() ?: return
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return
        var wifi: NetUi? = null
        var datos: NetUi? = null
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val name = o.optString("name")
            val tracked = nets.firstOrNull { it.name == name }
            val state = when {
                o.optString("state") == "up" || o.optString("state6") == "up" -> "activa"
                o.optString("state") == "checking" -> "comprobando"
                else -> "sin internet"
            }
            val ui = NetUi(
                name = name,
                present = o.optBoolean("present"),
                state = state,
                mbpsDown = o.optDouble("rateIn", 0.0) * 8 / 1e6,
                mbpsUp = o.optDouble("rateOut", 0.0) * 8 / 1e6,
                weight = o.optDouble("weight", 0.0),
                pingMs = if (name.startsWith("Wi-Fi")) EngineBus.wifi.pingMs else EngineBus.datos.pingMs,
                ip = tracked?.ip ?: "—"
            )
            if (name.startsWith("Wi-Fi")) { if (wifi == null) wifi = ui }
            else if (datos == null) datos = ui
        }
        EngineBus.wifi = wifi ?: EngineBus.wifi.copy(present = nets.any { it.name.startsWith("Wi-Fi") })
        EngineBus.datos = datos ?: EngineBus.datos.copy(present = nets.any { it.name.startsWith("Datos") })
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (!o.optString("name").startsWith("Wi-Fi")) {
                accountData(o.optLong("bytesIn") + o.optLong("bytesOut"))
            }
        }
    }

    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private fun restoreDataUsage() {
        if (Prefs.str(this, "datos_dia") != today()) {
            Prefs.setStr(this, "datos_dia", today())
            Prefs.setLong(this, "datos_bytes_hoy", 0)
        }
        EngineBus.dataUsedTodayGb = Prefs.long(this, "datos_bytes_hoy") / 1e9
        lastDatosBytes = -1
        checkDataLimit(force = true)
    }

    private fun accountData(totalBytes: Long) {
        if (lastDatosBytes >= 0 && totalBytes > lastDatosBytes) {
            val used = Prefs.long(this, "datos_bytes_hoy") + (totalBytes - lastDatosBytes)
            Prefs.setLong(this, "datos_bytes_hoy", used)
            EngineBus.dataUsedTodayGb = used / 1e9
        }
        lastDatosBytes = totalBytes
        checkDataLimit()
    }

    /** Límite diario real: al llegar, los datos salen del reparto hasta mañana. */
    private fun checkDataLimit(force: Boolean = false) {
        val limitGb = Prefs.str(this, "limite_datos_gb").toDoubleOrNull() ?: 0.0
        val cut = limitGb > 0 && EngineBus.dataUsedTodayGb >= limitGb
        if (cut != EngineBus.dataCut) {
            EngineBus.dataCut = cut
            if (tun != null) pushNetworks()
            updateNotification()
        } else if (force && tun != null) {
            pushNetworks()
        }
    }

    private fun measurePings() {
        val snapshot = nets
        thread {
            for (n in snapshot) {
                val ms = try {
                    val t0 = System.nanoTime()
                    n.network.socketFactory.createSocket().use { s: Socket ->
                        s.connect(InetSocketAddress("1.1.1.1", 443), 2500)
                    }
                    (System.nanoTime() - t0) / 1_000_000
                } catch (e: Exception) { -1L }
                main.post {
                    if (n.name.startsWith("Wi-Fi")) EngineBus.wifi = EngineBus.wifi.copy(pingMs = ms)
                    else EngineBus.datos = EngineBus.datos.copy(pingMs = ms)
                }
            }
        }
    }

    private fun fail(msg: String) {
        EngineBus.error = msg
        shutdown()
    }

    private fun shutdown() {
        main.removeCallbacks(refresh)
        main.removeCallbacks(establishAnyway)
        runCatching { netmerge.Netmerge.stop() }
        proxy?.stop()
        proxy = null
        runCatching { tun?.close() }
        tun = null
        lastDatosBytes = -1
        tracker?.stop()
        tracker = null
        nets = emptyList()
        EngineBus.running = false
        EngineBus.starting = false
        EngineBus.wifi = NetUi("Wi-Fi")
        EngineBus.datos = NetUi("Datos móviles")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() { shutdown(); super.onRevoke() }
    override fun onDestroy() { if (EngineBus.running || EngineBus.starting) shutdown(); super.onDestroy() }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Estado de Dobliva", NotificationManager.IMPORTANCE_LOW)
        )
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val total = EngineBus.wifi.mbpsDown + EngineBus.datos.mbpsDown
        val text = when {
            EngineBus.running && EngineBus.dataCut -> "Límite de datos de hoy alcanzado · solo Wi-Fi"
            EngineBus.running -> "Wi-Fi + datos a la vez · %.1f Mbps".format(total)
            EngineBus.starting -> "Encendiendo…"
            else -> "Apagado"
        }
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("Dobliva")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification() {
        if (!EngineBus.running && !EngineBus.starting) return
        runCatching {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!Prefs.bool(context, "arranque_auto")) return
        if (VpnService.prepare(context) == null) DoblivaVpnService.start(context)
    }
}
