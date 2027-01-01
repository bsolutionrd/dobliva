package com.dobliva.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Cian = Color(0xFF0891B2)
val CianClaro = Color(0xFF22D3EE)
val Lima = Color(0xFF65A30D)
val LimaClaro = Color(0xFFA3E635)
val Marino = Color(0xFF102033)
val Gris = Color(0xFF64748B)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EngineBus.mode = Prefs.mode(this)
        EngineBus.dark = Prefs.bool(this, "tema_oscuro")
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { DoblivaApp() }
            }
        }
    }
}

@Composable
fun fondo() = if (EngineBus.dark) Color(0xFF0B1220) else Color.White
@Composable
fun tarjeta() = if (EngineBus.dark) Color(0xFF16233A) else Color(0xFFF1F5F9)
@Composable
fun texto() = if (EngineBus.dark) Color.White else Marino

@Composable
fun LogoDobliva(size: Int = 40) {
    Canvas(Modifier.size(size.dp).clip(RoundedCornerShape(8.dp)).background(Marino)) {
        val w = this.size.width; val h = this.size.height
        drawRoundRect(CianClaro, Offset(w * 0.22f, h * 0.22f), Size(w * 0.11f, h * 0.56f),
            androidx.compose.ui.geometry.CornerRadius(w * 0.03f, w * 0.03f))
        drawRoundRect(LimaClaro, Offset(w * 0.40f, h * 0.22f), Size(w * 0.11f, h * 0.56f),
            androidx.compose.ui.geometry.CornerRadius(w * 0.03f, w * 0.03f))
        drawArc(CianClaro, -90f, 180f, false,
            Offset(w * 0.34f, h * 0.22f), Size(w * 0.56f, h * 0.56f),
            style = Stroke(width = w * 0.10f, cap = StrokeCap.Butt))
        drawCircle(Color.White, w * 0.055f, Offset(w * 0.66f, h * 0.50f))
    }
}

@Composable
fun DoblivaApp() {
    var tab by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize().background(fondo())) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LogoDobliva(42)
            Spacer(Modifier.width(12.dp))
            Column {
                Text("Dobliva", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = texto())
                Text("Tus dos redes, vivas a la vez", fontSize = 13.sp, color = Gris)
            }
        }
        Box(Modifier.weight(1f)) {
            when (tab) {
                0 -> Inicio()
                1 -> Firewall()
                2 -> Bloqueador()
                else -> Ajustes()
            }
        }
        Row(
            Modifier.fillMaxWidth().background(tarjeta()).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            listOf("Inicio", "Firewall", "Bloqueador", "Ajustes").forEachIndexed { i, label ->
                Text(
                    label,
                    color = if (tab == i) Cian else Gris,
                    fontWeight = if (tab == i) FontWeight.Bold else FontWeight.Normal,
                    fontSize = 14.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .clickable { tab = i }.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
fun Inicio() {
    val ctx = LocalContext.current
    val vpnLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { r -> if (r.resultCode == android.app.Activity.RESULT_OK) DoblivaVpnService.start(ctx) }
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    val wifi = EngineBus.wifi
    val datos = EngineBus.datos
    val total = wifi.mbpsDown + datos.mbpsDown
    val totalWeight = wifi.weight + datos.weight
    val wifiShare = when {
        !EngineBus.running -> 0f
        totalWeight > 0 -> (wifi.weight / totalWeight).toFloat()
        wifi.present && datos.present -> 0.5f
        wifi.present -> 1f
        else -> 0f
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Box(contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(230.dp)) {
                    val stroke = 26f
                    drawArc(Color(0xFFE2E8F0), -90f, 360f, false,
                        Offset(stroke / 2, stroke / 2),
                        Size(size.width - stroke, size.height - stroke),
                        style = Stroke(stroke, cap = StrokeCap.Round))
                    if (EngineBus.running || EngineBus.starting) {
                        drawArc(CianClaro, -90f, 360f * wifiShare, false,
                            Offset(stroke / 2, stroke / 2),
                            Size(size.width - stroke, size.height - stroke),
                            style = Stroke(stroke, cap = StrokeCap.Round))
                        drawArc(LimaClaro, -90f + 360f * wifiShare, 360f * (1f - wifiShare), false,
                            Offset(stroke / 2, stroke / 2),
                            Size(size.width - stroke, size.height - stroke),
                            style = Stroke(stroke, cap = StrokeCap.Round))
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (EngineBus.running) "%.1f".format(total) else "0",
                        fontSize = 52.sp, fontWeight = FontWeight.Bold, color = texto()
                    )
                    Text("Mbps combinados", fontSize = 13.sp, color = Gris)
                    Text(
                        when {
                            EngineBus.running -> "Encendido"
                            EngineBus.starting -> "Encendiendo…"
                            else -> "Apagado"
                        },
                        fontSize = 14.sp,
                        color = if (EngineBus.running) Lima else Gris,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = {
                    if (EngineBus.running || EngineBus.starting) {
                        DoblivaVpnService.stop(ctx)
                    } else {
                        if (Build.VERSION.SDK_INT >= 33 &&
                            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                            PackageManager.PERMISSION_GRANTED
                        ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        val prep = VpnService.prepare(ctx)
                        if (prep != null) vpnLauncher.launch(prep) else DoblivaVpnService.start(ctx)
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (EngineBus.running) Color(0xFFDC2626) else Marino
                ),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().height(54.dp)
            ) {
                Text(
                    if (EngineBus.running || EngineBus.starting) "Apagar Dobliva" else "Encender Dobliva",
                    fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White
                )
            }
            EngineBus.error?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, color = Color(0xFFDC2626), fontSize = 14.sp, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(16.dp))
            NetCard("Wi-Fi", Cian, wifi, if (EngineBus.running) (wifiShare * 100).toInt() else 0)
            Spacer(Modifier.height(10.dp))
            NetCard("Datos móviles", Lima, datos, if (EngineBus.running) ((1f - wifiShare) * 100).toInt() else 0)
            Spacer(Modifier.height(18.dp))
            Text("Modo", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = texto(),
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
        }
        items(Mode.entries) { m ->
            val sel = EngineBus.mode == m
            Card(
                Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable {
                    EngineBus.mode = m
                    Prefs.setMode(ctx, m)
                    if (EngineBus.running) DoblivaVpnService.applyMode(ctx)
                },
                shape = RoundedCornerShape(8.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (sel) Marino else tarjeta()
                )
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(m.label, fontWeight = FontWeight.Bold,
                        color = if (sel) Color.White else texto())
                    Text(m.desc, fontSize = 13.sp,
                        color = if (sel) Color(0xFFCBD5E1) else Gris)
                }
            }
        }
        item {
            Spacer(Modifier.height(6.dp))
            Text(
                "Gasta datos móviles aunque estés en Wi-Fi. El reparto es por conexión: " +
                    "ayuda en descargas y páginas con varias conexiones, no parte una sola descarga.",
                fontSize = 13.sp, color = Gris, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
fun NetCard(title: String, color: Color, net: NetUi, sharePct: Int) {
    Card(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = tarjeta())
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(color))
                Spacer(Modifier.width(8.dp))
                Text(title, fontWeight = FontWeight.Bold, color = texto(), fontSize = 16.sp)
                Spacer(Modifier.weight(1f))
                Text(
                    if (!EngineBus.running) "—" else if (net.present) net.state else "no detectada",
                    color = Gris, fontSize = 13.sp
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Stat("Bajada", "%.1f Mbps".format(net.mbpsDown))
                Stat("Subida", "%.1f Mbps".format(net.mbpsUp))
                Stat("Ping", if (net.pingMs >= 0) "${net.pingMs} ms" else "—")
                Stat("Reparto", "$sharePct%")
            }
            Spacer(Modifier.height(4.dp))
            Text("IP: ${net.ip}", fontSize = 12.sp, color = Gris)
        }
    }
}

@Composable
fun Stat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontWeight = FontWeight.Bold, color = texto(), fontSize = 15.sp)
        Text(label, fontSize = 11.sp, color = Gris)
    }
}

data class AppRow(val label: String, val pkg: String)


@Composable
fun Firewall() {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    var red by remember { mutableStateOf("wifi") }
    var filtro by remember { mutableStateOf("Todas") }
    var rules by remember { mutableStateOf(Firewall.rules(ctx)) }
    var shizukuState by remember { mutableStateOf(Firewall.shizukuState(ctx)) }
    val apps = remember {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        ctx.packageManager.queryIntentActivities(intent, 0)
            .map { AppRow(it.loadLabel(ctx.packageManager).toString(), it.activityInfo.packageName) }
            .distinctBy { it.pkg }
            .filter { it.pkg != ctx.packageName }
            .sortedBy { it.label.lowercase() }
    }
    val estados = listOf("Permitir", "Solo primer plano", "Bloquear")
    val shown = apps.filter { app ->
        val st = estados[rules["${app.pkg}|$red"] ?: 0]
        (query.isBlank() || app.label.contains(query, true)) &&
            (filtro == "Todas" || filtro == st || (filtro == "Permitidas" && st == "Permitir") ||
                (filtro == "Bloqueadas" && st == "Bloquear"))
    }
    fun save(newRules: Map<String, Int>) {
        rules = newRules
        Firewall.saveRules(ctx, newRules)
        Firewall.applyWithShizuku(ctx)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text("Firewall por app", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = texto())
        Spacer(Modifier.height(6.dp))
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp),
            colors = CardDefaults.cardColors(containerColor = tarjeta())) {
            Column(Modifier.padding(12.dp)) {
                Text(shizukuState.label, fontWeight = FontWeight.Bold, color = texto(), fontSize = 14.sp)
                Text(
                    "Con Dobliva encendida, Bloquear en ambas redes corta la app por completo. " +
                        "Bloquear en una red corta cuando esa es la única presente; en datos, Shizuku " +
                        "además bloquea el fondo. Con ambas redes, el motor elige la red por conexión.",
                    fontSize = 12.sp, color = Gris
                )
                if (FwBus.lastResult.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(FwBus.lastResult, fontSize = 12.sp, color = Cian)
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Autorizar en Shizuku", false) {
                        Firewall.requestPermission()
                        shizukuState = Firewall.shizukuState(ctx)
                    }
                    Chip("Aplicar reglas", false) {
                        shizukuState = Firewall.shizukuState(ctx)
                        Firewall.applyWithShizuku(ctx)
                    }
                    Chip("Abrir Shizuku", false) {
                        val i = ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                        if (i != null) ctx.startActivity(i)
                        else ctx.startActivity(Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api")))
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(query, { query = it }, label = { Text("Buscar app") },
            modifier = Modifier.fillMaxWidth(), singleLine = true)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("wifi" to "Reglas Wi-Fi", "datos" to "Reglas datos").forEach { (k, label) ->
                Chip(label, red == k) { red = k }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Todas", "Permitidas", "Solo primer plano", "Bloqueadas").forEach { f ->
                Chip(f, filtro == f) { filtro = f }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Permitir todas aquí", false) {
                save(rules.filterKeys { !it.endsWith("|$red") })
            }
            Chip("Bloquear todas aquí", false) {
                save(rules + apps.associate { "${it.pkg}|$red" to 2 })
            }
            Chip("Exportar", false) {
                val cm = ctx.getSystemService(ClipboardManager::class.java)
                cm.setPrimaryClip(ClipData.newPlainText("Dobliva reglas", Firewall.exportJson(ctx)))
                FwBus.lastResult = "Reglas copiadas como JSON."
            }
            Chip("Importar", false) {
                val cm = ctx.getSystemService(ClipboardManager::class.java)
                val text = cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString() ?: ""
                FwBus.lastResult = Firewall.importJson(ctx, text)
                rules = Firewall.rules(ctx)
                Firewall.applyWithShizuku(ctx)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (shown.isEmpty()) Text("No hay apps con ese filtro.", color = Gris)
        LazyColumn(Modifier.weight(1f)) {
            items(shown) { app ->
                val key = "${app.pkg}|$red"
                val idx = rules[key] ?: 0
                Card(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable {
                        save(rules + (key to (idx + 1) % 3))
                    },
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(containerColor = tarjeta())
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(app.label, fontWeight = FontWeight.Bold, color = texto())
                            Text(app.pkg, fontSize = 11.sp, color = Gris)
                        }
                        Text(
                            estados[idx],
                            color = when (idx) { 0 -> Lima; 1 -> Color(0xFFD97706); else -> Color(0xFFDC2626) },
                            fontWeight = FontWeight.Bold, fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun Chip(label: String, sel: Boolean, onClick: () -> Unit) {
    Text(
        label, fontSize = 13.sp,
        color = if (sel) Color.White else texto(),
        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
        modifier = Modifier.clip(RoundedCornerShape(8.dp))
            .background(if (sel) Marino else tarjeta())
            .clickable { onClick() }.padding(horizontal = 12.dp, vertical = 8.dp)
    )
}

fun parseRules(s: String): Map<String, Int> =
    s.split(";").mapNotNull {
        val p = it.split("=")
        if (p.size == 2) p[0] to (p[1].toIntOrNull() ?: 0) else null
    }.toMap()

fun encodeRules(m: Map<String, Int>): String =
    m.entries.joinToString(";") { "${it.key}=${it.value}" }


@Composable
fun Bloqueador() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(Prefs.bool(ctx, "dns_on", true)) }
    var listas by remember {
        mutableStateOf(
            listOf("StevenBlack", "AdGuard", "EasyList").associateWith {
                Prefs.bool(ctx, "lista_$it", true)
            }
        )
    }
    var blanca by remember {
        mutableStateOf(Prefs.str(ctx, "lista_blanca").lines().filter { it.isNotBlank() })
    }
    var nuevo by remember { mutableStateOf("") }
    androidx.compose.runtime.LaunchedEffect(Unit) { DnsBlocker.ensureLists(ctx) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text("Bloqueador de anuncios", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = texto())
            Spacer(Modifier.height(6.dp))
            Text(
                "Filtro DNS dentro de Dobliva: los dominios de anuncios responden 0.0.0.0. " +
                    "No ve el DNS cifrado (DoH/DoT) que algunas apps traen por dentro; " +
                    "el DNS privado del sistema es el complemento.",
                fontSize = 13.sp, color = Gris
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Bloqueo DNS", fontWeight = FontWeight.Bold, color = texto())
                    Text(
                        when {
                            !on -> "Desactivado"
                            EngineBus.running -> "Activo ahora, dentro del túnel"
                            else -> "Activo al encender Dobliva"
                        },
                        fontSize = 13.sp, color = Gris
                    )
                }
                Switch(on, { on = it; Prefs.setBool(ctx, "dns_on", it) })
            }
            Spacer(Modifier.height(14.dp))
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp),
                colors = CardDefaults.cardColors(containerColor = tarjeta())) {
                Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${DnsBus.blockedToday}", fontSize = 44.sp, fontWeight = FontWeight.Bold, color = texto())
                    Text("anuncios bloqueados hoy", color = Gris, fontSize = 13.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("${DnsBus.domains} dominios en listas · ${DnsBus.updated}",
                        fontSize = 12.sp, color = Gris)
                }
            }
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { DnsBlocker.updateLists(ctx) },
                enabled = !DnsBus.updating,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Marino),
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) { Text(if (DnsBus.updating) "Descargando listas…" else "Actualizar listas", color = Color.White) }
            if (DnsBus.status.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(DnsBus.status, fontSize = 12.sp, color = Cian)
            }
            Spacer(Modifier.height(16.dp))
            Text("Listas", fontWeight = FontWeight.Bold, color = texto(), fontSize = 16.sp)
        }
        items(listas.keys.toList()) { nombre ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(nombre, Modifier.weight(1f), color = texto())
                Switch(listas[nombre] == true, { v ->
                    listas = listas + (nombre to v)
                    Prefs.setBool(ctx, "lista_$nombre", v)
                    DnsBlocker.ensureLists(ctx, force = true)
                })
            }
        }
        item {
            Spacer(Modifier.height(12.dp))
            Text("Registro en vivo", fontWeight = FontWeight.Bold, color = texto(), fontSize = 16.sp)
            if (DnsBus.log.isEmpty()) {
                Text("Todavía no hay consultas. Enciende Dobliva y navega.", color = Gris, fontSize = 13.sp)
            }
        }
        items(DnsBus.log.take(30)) { e ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(e.hora, fontSize = 12.sp, color = Gris)
                Spacer(Modifier.width(8.dp))
                Text(e.domain, Modifier.weight(1f), color = texto(), fontSize = 13.sp)
                Text(
                    if (e.blocked) "Bloqueado" else "Permitido",
                    color = if (e.blocked) Color(0xFFDC2626) else Lima,
                    fontSize = 12.sp, fontWeight = FontWeight.Bold
                )
            }
        }
        item {
            Spacer(Modifier.height(16.dp))
            Text("Lista blanca", fontWeight = FontWeight.Bold, color = texto(), fontSize = 16.sp)
            Text("Estos dominios nunca se bloquean.", fontSize = 12.sp, color = Gris)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(nuevo, { nuevo = it }, label = { Text("dominio.com") },
                    modifier = Modifier.weight(1f), singleLine = true)
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    val d = nuevo.trim().lowercase()
                    if (d.isNotBlank() && d !in blanca) {
                        blanca = blanca + d
                        Prefs.setStr(ctx, "lista_blanca", blanca.joinToString("\n"))
                    }
                    nuevo = ""
                }, shape = RoundedCornerShape(8.dp)) { Text("Añadir") }
            }
        }
        items(blanca) { d ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(d, Modifier.weight(1f), color = texto())
                Text("Quitar", color = Color(0xFFDC2626), fontSize = 13.sp,
                    modifier = Modifier.clickable {
                        blanca = blanca - d
                        Prefs.setStr(ctx, "lista_blanca", blanca.joinToString("\n"))
                    }.padding(6.dp))
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }
}

@Composable
fun Ajustes() {
    val ctx = LocalContext.current
    var arranque by remember { mutableStateOf(Prefs.bool(ctx, "arranque_auto")) }
    var limite by remember { mutableStateOf(Prefs.str(ctx, "limite_datos_gb")) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text("Ajustes", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = texto())
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Arrancar con el teléfono", fontWeight = FontWeight.Bold, color = texto())
                    Text("Enciende Dobliva al reiniciar, si el permiso VPN sigue dado.",
                        fontSize = 13.sp, color = Gris)
                }
                Switch(arranque, { arranque = it; Prefs.setBool(ctx, "arranque_auto", it) })
            }
            Spacer(Modifier.height(16.dp))
            Text("Límite de datos móviles por día (GB)", fontWeight = FontWeight.Bold, color = texto())
            Text("Al llegar al límite, los datos salen del reparto hasta mañana. " +
                        "Hoy van %.2f GB por datos.".format(EngineBus.dataUsedTodayGb) +
                        if (EngineBus.dataCut) " Límite alcanzado: solo Wi-Fi." else "",
                    fontSize = 13.sp, color = Gris)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(limite, {
                limite = it.filter { c -> c.isDigit() || c == '.' }
                Prefs.setStr(ctx, "limite_datos_gb", limite)
                if (EngineBus.running) DoblivaVpnService.applyMode(ctx)
            }, label = { Text("Ej.: 1.5") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Tema oscuro", fontWeight = FontWeight.Bold, color = texto())
                    Text("Azul marino, como el logo.", fontSize = 13.sp, color = Gris)
                }
                Switch(EngineBus.dark, {
                    EngineBus.dark = it
                    Prefs.setBool(ctx, "tema_oscuro", it)
                })
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    runCatching {
                        ctx.startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
                    }
                },
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Marino),
                modifier = Modifier.fillMaxWidth().height(50.dp)
            ) { Text("DNS privado y VPN del sistema", color = Color.White) }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    runCatching {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://github.com/bsolutionrd/dobliva/releases")))
                    }
                },
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Marino),
                modifier = Modifier.fillMaxWidth().height(50.dp)
            ) { Text("Buscar actualizaciones", color = Color.White) }
            Spacer(Modifier.height(24.dp))
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp),
                colors = CardDefaults.cardColors(containerColor = tarjeta())) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LogoDobliva(36)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Dobliva 1.1.0", fontWeight = FontWeight.Bold, color = texto())
                            Text("Motor dual + bloqueador DNS + firewall", fontSize = 13.sp, color = Gris)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Motor de red: net-merge para Android (licencia MIT, de Rohit Mahto y " +
                            "contribuidores), con gVisor y tun2socks. Detalle en THIRD_PARTY_NOTICES del repo.",
                        fontSize = 12.sp, color = Gris
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}
