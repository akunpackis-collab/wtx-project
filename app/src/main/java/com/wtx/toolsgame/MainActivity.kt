package com.wtx.toolsgame

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.wtx.toolsgame.agent.AgentService
import com.wtx.toolsgame.core.ActivityLog
import com.wtx.toolsgame.device.DeviceInfo
import com.wtx.toolsgame.device.DeviceScanner
import com.wtx.toolsgame.games.GameApp
import com.wtx.toolsgame.games.GameDetector
import com.wtx.toolsgame.tools.BackupManager
import com.wtx.toolsgame.tools.Compat
import com.wtx.toolsgame.tools.ToolEntry
import com.wtx.toolsgame.tools.ToolStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF7AA2F7), background = Color(0xFF0F1115), surface = Color(0xFF171A20),
    surfaceVariant = Color(0xFF1E222A), onBackground = Color(0xFFE6E8EB), onSurface = Color(0xFFE6E8EB),
)
private val LightScheme = lightColorScheme(primary = Color(0xFF2F5BD2))

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("wtx_settings", Context.MODE_PRIVATE)
        if (prefs.getBoolean("agent_enabled", true)) runCatching { AgentService.start(this) }
        setContent {
            var dark by remember { mutableStateOf(prefs.getBoolean("dark", true)) }
            MaterialTheme(colorScheme = if (dark) DarkScheme else LightScheme) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                            AppNav(dark) { dark = it; prefs.edit().putBoolean("dark", it).apply() }
                        }
                    }
                }
            }
        }
    }
}

private val PAGES = listOf(
    "Dashboard", "My Games", "Installed Tools", "Tool Store", "Downloads",
    "Agent Status", "Device Info", "Settings", "Backup & Restore", "Activity Log",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppNav(dark: Boolean, onDark: (Boolean) -> Unit) {
    val nav = rememberNavController()
    NavHost(nav, startDestination = "home") {
        composable("home") {
            Scaffold(topBar = { TopAppBar(title = { Text("WTX Tools Game") }) }) { pad ->
                Column(Modifier.padding(pad)) {
                    DashboardCard()
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(PAGES.drop(1)) { p ->
                            Card(Modifier.fillMaxWidth().clickable { nav.navigate(p) }) {
                                Text(p, Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
            }
        }
        PAGES.drop(1).forEach { p ->
            composable(p) {
                Page(p, onBack = { nav.popBackStack() }) {
                    when (p) {
                        "My Games" -> MyGames()
                        "Installed Tools" -> InstalledTools()
                        "Tool Store" -> ToolStoreScreen()
                        "Downloads" -> Text("Unduhan aktif ditampilkan saat memasang tool di Tool Store.")
                        "Agent Status" -> AgentStatus()
                        "Device Info" -> DeviceInfoScreen()
                        "Settings" -> SettingsScreen(dark, onDark)
                        "Backup & Restore" -> BackupScreen()
                        "Activity Log" -> ActivityLogScreen()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Page(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(topBar = {
        TopAppBar(title = { Text(title) }, navigationIcon = { TextButton(onBack) { Text("Kembali") } })
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
            item { Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content) }
        }
    }
}

@Composable
private fun DashboardCard() {
    val m by WtxApp.metrics.collectAsStateWithLifecycle()
    val a by WtxApp.agent.collectAsStateWithLifecycle()
    fun v(x: Any?, u: String = "") = x?.let { "$it$u" } ?: "n/a"
    Card(Modifier.fillMaxWidth().padding(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Agent: ${a.mode}" + (a.gameLabel?.let { " — $it" } ?: ""), style = MaterialTheme.typography.titleMedium)
            Text(a.lastResult, style = MaterialTheme.typography.bodySmall)
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Text("FPS ${m.fps?.toInt() ?: "n/a"}  •  Suhu ${v(m.tempC?.toInt(), "°C")}  •  Baterai ${v(m.batteryPercent, "%")}")
            Text("CPU ${v(m.cpuPercent, "%")}  •  GPU ${v(m.gpuPercent, "%")}  •  RAM ${v(m.ramUsedPercent, "%")}")
            Text("Ping ${v(m.net?.pingMs, " ms")}  •  Jitter ${v(m.net?.jitterMs, " ms")}  •  Loss ${v(m.net?.lossPercent, "%")}")
            Text("Monitor hanya menampilkan data. Optimasi dijalankan otomatis oleh Agent.", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun MyGames() {
    val ctx = LocalContext.current
    var games by remember { mutableStateOf<List<GameApp>?>(null) }
    LaunchedEffect(Unit) { games = withContext(Dispatchers.IO) { GameDetector.installed(ctx) } }
    val g = games
    when {
        g == null -> CircularProgressIndicator()
        g.isEmpty() -> Text("Tidak ada game terdeteksi.")
        else -> g.forEach { Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
            Text(it.label, style = MaterialTheme.typography.titleSmall)
            Text("${it.pkg} • v${it.versionName}", style = MaterialTheme.typography.bodySmall)
        } } }
    }
}

@Composable
private fun InstalledTools() {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val ids = remember(tick) { ToolStore.installedIds(ctx) }
    if (ids.isEmpty()) Text("Belum ada tool terpasang.")
    ids.forEach { id ->
        var on by remember(tick) { mutableStateOf(ToolStore.isEnabled(ctx, id)) }
        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(id); Text("v${ToolStore.installedVersion(ctx, id)}", style = MaterialTheme.typography.bodySmall) }
                Switch(on, { on = it; ToolStore.setEnabled(ctx, id, it) })
                TextButton({ ToolStore.uninstall(ctx, id); tick++ }) { Text("Hapus") }
            }
        }
    }
}

@Composable
private fun ToolStoreScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("wtx_settings", Context.MODE_PRIVATE) }
    var url by remember { mutableStateOf(prefs.getString("store_url", "") ?: "") }
    var query by remember { mutableStateOf("") }
    var tools by remember { mutableStateOf<List<ToolEntry>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf<Map<String, Float>>(emptyMap()) }

    OutlinedTextField(url, { url = it }, label = { Text("URL indeks Tool Store (HTTPS)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
    Button(onClick = {
        prefs.edit().putString("store_url", url).apply()
        scope.launch {
            status = "Memuat…"
            status = runCatching { tools = ToolStore.fetchIndex(url); "${tools.size} tool" }.getOrElse { "Gagal: ${it.message}" }
        }
    }) { Text("Muat indeks") }
    if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(query, { query = it }, label = { Text("Cari tool") }, modifier = Modifier.fillMaxWidth(), singleLine = true)

    tools.filter { query.isBlank() || it.name.contains(query, true) || it.description.contains(query, true) }.forEach { t ->
        val compat = ToolStore.compatibility(t)
        val installedV = ToolStore.installedVersion(ctx, t.id)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("${t.name}  v${t.version}", style = MaterialTheme.typography.titleSmall)
                Text(t.description, style = MaterialTheme.typography.bodySmall)
                Text(if (t.games.isEmpty()) "Semua game" else "Game: ${t.games.joinToString()}", style = MaterialTheme.typography.labelSmall)
                progress[t.id]?.let { LinearProgressIndicator(progress = { it }, Modifier.fillMaxWidth().padding(top = 4.dp)) }
                if (compat != Compat.OK) Text("Tidak kompatibel: $compat", color = MaterialTheme.colorScheme.error)
                else Button(onClick = {
                    scope.launch {
                        val err = ToolStore.install(ctx, t) { p -> progress = progress + (t.id to p) }
                        progress = progress - t.id
                        status = err?.let { "Gagal memasang ${t.name}: $it" } ?: "${t.name} terpasang & terverifikasi"
                    }
                }) { Text(if (installedV == null) "Pasang" else if (ToolStore.hasUpdate(ctx, t)) "Perbarui" else "Pasang ulang") }
            }
        }
    }
}

@Composable
private fun AgentStatus() {
    val a by WtxApp.agent.collectAsStateWithLifecycle()
    val d by WtxApp.device.collectAsStateWithLifecycle()
    Text("Mode: ${a.mode}")
    Text("Game aktif: ${a.gameLabel ?: "-"}")
    Text("Hasil optimasi terakhir: ${a.lastResult}")
    Text("Akses: ${d?.access ?: "belum dipindai"}")
}

@Composable
private fun DeviceInfoScreen() {
    val ctx = LocalContext.current
    var d by remember { mutableStateOf<DeviceInfo?>(null) }
    LaunchedEffect(Unit) { d = withContext(Dispatchers.IO) { DeviceScanner.scan(ctx) } }
    val info = d ?: return run { CircularProgressIndicator() }
    Text("${info.model}\nChipset: ${info.chipset} • ${info.cpuCores} core • GPU: ${info.gpu}")
    Text("RAM ${info.ramMb} MB • Penyimpanan ${info.storageFreeGb}/${info.storageTotalGb} GB")
    Text("Android ${info.androidVersion} (API ${info.sdk}) • ABI ${info.cpuAbis.joinToString()}")
    Text("Root: ${info.rootAvailable} • Shizuku: berjalan=${info.shizukuRunning}, izin=${info.shizukuGranted}")
    HorizontalDivider()
    Text("Kapabilitas", style = MaterialTheme.typography.titleSmall)
    info.capabilities.forEach { c ->
        Text((if (c.available) "✓ " else "✗ ") + c.name + " — " + c.note, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SettingsScreen(dark: Boolean, onDark: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("wtx_settings", Context.MODE_PRIVATE) }
    var auto by remember { mutableStateOf(prefs.getBoolean("autostart", true)) }
    var agent by remember { mutableStateOf(prefs.getBoolean("agent_enabled", true)) }
    Row(verticalAlignment = Alignment.CenterVertically) { Text("Mode gelap", Modifier.weight(1f)); Switch(dark, onDark) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Agent aktif", Modifier.weight(1f))
        Switch(agent, { agent = it; prefs.edit().putBoolean("agent_enabled", it).apply()
            if (it) AgentService.start(ctx) else ctx.stopService(Intent(ctx, AgentService::class.java)) })
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Mulai otomatis setelah boot", Modifier.weight(1f))
        Switch(auto, { auto = it; prefs.edit().putBoolean("autostart", it).apply() })
    }
    HorizontalDivider()
    Text("Izin yang dibutuhkan", style = MaterialTheme.typography.titleSmall)
    Text("Overlay: menampilkan floating handle di atas game.\nUsage Access: mengenali game yang sedang dibuka.\nRoot/Shizuku: dibutuhkan untuk optimasi sistem dan FPS; Root tidak otomatis memberi izin di atas.", style = MaterialTheme.typography.bodySmall)
    Button({ ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))) }) { Text("Izin overlay") }
    Button({ ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) { Text("Izin Usage Access") }
    Button({ com.wtx.toolsgame.core.Privileged.requestShizuku() }) { Text("Minta izin Shizuku") }
}

@Composable
private fun BackupScreen() {
    val ctx = LocalContext.current
    var files by remember { mutableStateOf(BackupManager.list(ctx)) }
    var msg by remember { mutableStateOf("") }
    Button({ val f = BackupManager.backup(ctx); files = BackupManager.list(ctx); msg = "Backup dibuat: ${f.name}" }) { Text("Buat backup") }
    if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodySmall)
    files.forEach { f ->
        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(f.name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton({ msg = if (BackupManager.restore(ctx, f)) "Dipulihkan" else "Gagal memulihkan" }) { Text("Pulihkan") }
            }
        }
    }
}

@Composable
private fun ActivityLogScreen() {
    val entries by ActivityLog.entries.collectAsStateWithLifecycle()
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    if (entries.isEmpty()) Text("Belum ada aktivitas. Log sesi dihapus otomatis saat game ditutup.")
    entries.forEach { e ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("${fmt.format(Date(e.time))}  ${if (e.success) "✓" else "✗"}  ${e.action}", style = MaterialTheme.typography.titleSmall)
                Text("Alasan: ${e.reason}", style = MaterialTheme.typography.bodySmall)
                if (e.change.isNotEmpty()) Text("Perubahan: ${e.change}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
