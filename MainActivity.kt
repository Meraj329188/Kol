package io.aimobix.vpn

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.aimobix.vpn.ui.screens.*
import kotlinx.coroutines.*

private val aqua = Color(0xFF00E5FF)
private val muted = Color(0xFFA7B9D4)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = aqua, surface = Color(0xFF101F37))) {
                Dashboard()
            }
        }
    }

    private fun startSession() {
        try {
            startForegroundService(Intent(this, SessionService::class.java))
        } catch (_: Exception) {
            Session.publish(Status(Phase.FAILED, "Android denied service start"))
        }
    }

    private fun consent() {
        if (VpnService.prepare(this) == null) {
            startSession()
        } else {
            Session.publish(Status(Phase.INVALID, "VPN permission required"))
        }
    }

    @Composable
    private fun Dashboard() {
        val state by Session.status.collectAsStateWithLifecycle()
        val profiles = remember { Profiles(applicationContext) }
        val scope = rememberCoroutineScope()
        var ids by remember { mutableStateOf(profiles.ids()) }
        var favorites by remember { mutableStateOf(profiles.favorites()) }
        var current by remember { mutableStateOf(profiles.selected) }
        var resolver by remember { mutableStateOf(profiles.resolver) }
        var recover by remember { mutableStateOf(profiles.recovery) }
        var feedback by remember { mutableStateOf("") }
        var loading by remember { mutableStateOf(false) }
        var details by remember { mutableStateOf("") }
        var dialog by rememberSaveable { mutableStateOf("") }
        var exportId by rememberSaveable { mutableStateOf("") }
        val idle = !state.phase.busy && !loading
        val consentResult =
            rememberLauncherForActivityResult(StartActivityForResult()) {
                if (it.resultCode == RESULT_OK) {
                    consent()
                } else {
                    Session.publish(Status(Phase.INVALID, "VPN permission declined"))
                }
            }

        fun prepare() {
            try {
                val intent = VpnService.prepare(this)
                if (intent == null) startSession() else consentResult.launch(intent)
            } catch (_: Exception) {
                feedback = "VPN permission unavailable"
            }
        }
        val notification = rememberLauncherForActivityResult(RequestPermission()) { prepare() }
        val pick =
            rememberLauncherForActivityResult(OpenDocument()) { uri ->
                if (uri != null) {
                    scope.launch {
                        loading = true
                        try {
                            current =
                                withContext(Dispatchers.IO) {
                                    if (contentResolver.getType(uri)?.startsWith("image/") == true) {
                                        val image =
                                            ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                                                val w = info.size.width
                                                val h = info.size.height
                                                require(w in 1..12000 && h in 1..12000)
                                                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                                                decoder.setTargetSampleSize((maxOf(w, h) + 1599) / 1600)
                                            }
                                        try {
                                            val w = image.width
                                            val h = image.height
                                            require(w in 1..1600 && h in 1..1600)
                                            val pixels = IntArray(w * h)
                                            image.getPixels(pixels, 0, w, 0, 0, w, h)
                                            return@withContext profiles.add(Qr.read(w, h, pixels))
                                        } finally {
                                            image.recycle()
                                        }
                                    }
                                    val input = requireNotNull(contentResolver.openInputStream(uri))
                                    val bytes = ByteArray(65537)
                                    var count = 0
                                    input.use {
                                        while (count < bytes.size) {
                                            val n = it.read(bytes, count, bytes.size - count)
                                            if (n < 0) break
                                            require(n > 0)
                                            count += n
                                        }
                                    }
                                    require(count in 1..65536)
                                    profiles.add(bytes.decodeToString(0, count, throwOnInvalidSequence = true))
                                }
                            ids = profiles.ids()
                            feedback = "Profile encrypted and saved"
                        } catch (_: Exception) {
                            feedback = "Import failed. Use a single-peer WireGuard file up to 64 KiB or a clear QR image."
                        } finally {
                            loading = false
                        }
                    }
                }
            }
        val save =
            rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
                if (uri != null) {
                    scope.launch {
                        loading = true
                        feedback =
                            try {
                                withContext(Dispatchers.IO) {
                                    val data = profiles.read(exportId)
                                    requireNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(data.toByteArray()) }
                                }
                                "Profile exported"
                            } catch (_: Exception) {
                                "Export failed"
                            } finally {
                                loading = false
                            }
                    }
                }
            }
        LaunchedEffect(current, resolver) {
            details = ""
            if (current.isNotEmpty()) {
                details =
                    try {
                        withContext(Dispatchers.IO) {
                            val c = parseProfile(profiles.read(current), resolver, true)
                            val i = c.getInterface()
                            val routes = c.peers.single().allowedIps
                            val apps =
                                when {
                                    i.includedApplications.isNotEmpty() -> "Selected apps only"
                                    i.excludedApplications.isNotEmpty() -> "App exclusions"
                                    else -> "All apps"
                                }
                            val via = routes.filter { it.mask == 0 }.map { if (it.address.address.size == 4) "IPv4" else "IPv6" }
                            val route = if (via.isEmpty()) "Split routes" else via.joinToString(" + ") + " default"
                            val dns = if (i.dnsServers.isEmpty()) "System DNS" else "${i.dnsServers.size} DNS servers"
                            "$route · $apps\n$dns · MTU ${i.mtu.orElse(
                                1280,
                            )} · Keepalive ${c.peers.single().persistentKeepalive.orElse(25)}s"
                        }
                    } catch (_: Exception) {
                        "Profile unavailable · delete and reimport"
                    }
            }
        }

        fun importFile() = pick.launch(arrayOf("*/*"))
        Column(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0xFF112849), Color(0xFF060D1C), Color(0xFF080F22))))
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("MERAJX VPN", color = Color.White, fontWeight = FontWeight.Black, fontSize = 26.sp, letterSpacing = 3.sp)
            Text("NEXT GENERATION", color = aqua, fontSize = 11.sp, letterSpacing = 4.sp)
            CyberConnect(state.phase.name) {
                feedback = ""
                when {
                    state.phase.busy -> startService(Intent(this@MainActivity, SessionService::class.java).setAction(SessionService.STOP))
                    loading -> Unit
                    current.isBlank() -> importFile()
                    Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ->
                        notification.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else -> prepare()
                }
            }
            Text(state.phase.label, color = aqua, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            if (state.message.isNotBlank()) Text(state.message, color = muted)
            if (state.phase.busy) {
                Text(
                    "WireGuard  /  ${state.network}  /  %02d:%02d:%02d".format(
                        state.seconds / 3600,
                        state.seconds / 60 % 60,
                        state.seconds % 60,
                    ),
                    color = muted,
                )
                SpeedPills(bytes(state.rx), bytes(state.tx))
            }
            if (loading) LinearProgressIndicator()
            if (feedback.isNotEmpty()) Text(feedback, color = Color.White)
            Panel {
                Text("WIREGUARD PROFILES", color = aqua, letterSpacing = 2.sp, fontSize = 12.sp)
                if (ids.isEmpty()) {
                    Text(
                        "Import a .conf file, a QR image, or a text file with an X-VPN WireGuard link from a trusted provider.",
                        color = muted,
                    )
                } else if (idle) {
                    ids.sortedByDescending { it in favorites }.forEach { id ->
                        val chosen = current == id
                        val label = if (chosen) "Selected" else "Select"
                        ServerCard(
                            if (chosen) "◉" else "○",
                            (if (id in favorites) "★ " else "") + "Profile ${ids.indexOf(id) + 1}",
                            "$label  ·  ${id.take(9)}",
                        ) {
                            profiles.selected = id
                            current = id
                            feedback = ""
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = current in favorites, onCheckedChange = {
                            profiles.favorite(current, it)
                            favorites = profiles.favorites()
                        })
                        Text("Favorite selected profile", color = Color.White)
                    }
                } else {
                    Text("Profile ${ids.indexOf(current) + 1}", color = Color.White)
                }
                if (details.isNotEmpty()) Text(details, color = muted, fontSize = 13.sp)
                if (idle) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { importFile() }) { Text("Import") }
                        if (current.isNotBlank()) {
                            TextButton(onClick = { dialog = "Export" }) { Text("Export") }
                            TextButton(onClick = { dialog = "Delete" }) { Text("Delete", color = Color(0xFFFF869B)) }
                        }
                    }
                }
            }
            Panel {
                Text("NETWORK", color = aqua, letterSpacing = 2.sp, fontSize = 12.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Automatic recovery", Modifier.weight(1f), color = Color.White)
                    Switch(checked = recover, enabled = idle, onCheckedChange = {
                        recover = it
                        profiles.recovery = it
                    })
                }
                Text("Retry after 2, 4 and 8 seconds. Traffic may bypass the VPN during recovery.", color = muted, fontSize = 13.sp)
                Text("DNS selection", color = Color.White)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Resolver.entries.forEach { r ->
                        FilterChip(selected = r == resolver, enabled = idle, onClick = {
                            profiles.resolver = r
                            resolver = r
                        }, label = { Text(r.title) })
                    }
                }
                Text(
                    "Split routes can send DNS outside the tunnel. Presets replace profile DNS and search domains.",
                    color = muted,
                    fontSize = 13.sp,
                )
            }
            if (state.history.isNotEmpty()) {
                Panel {
                    Text("SESSION EVENTS", color = aqua, fontSize = 12.sp, letterSpacing = 2.sp)
                    state.history.forEach { Text(it, color = muted, fontSize = 13.sp) }
                }
            }
        }
        if (dialog.isNotEmpty()) {
            AlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text("$dialog profile?") },
                text = {
                    Text(
                        if (dialog ==
                            "Export"
                        ) {
                            "The exported file contains your private key in plain text. Save only to a secure location."
                        } else {
                            "This removes the encrypted copy from this device."
                        },
                    )
                },
                confirmButton = {
                    TextButton(enabled = idle, onClick = {
                        if (dialog == "Export") {
                            exportId = current
                            save.launch("MERAJX.conf")
                        } else {
                            scope.launch {
                                loading = true
                                try {
                                    withContext(Dispatchers.IO) { profiles.delete(current) }
                                    current = profiles.selected
                                    ids = profiles.ids()
                                    feedback = "Profile deleted"
                                } catch (_: Exception) {
                                    feedback = "Delete failed"
                                } finally {
                                    loading = false
                                }
                            }
                        }
                        dialog = ""
                    }) { Text(dialog) }
                },
                dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Cancel") } },
            )
        }
    }
}

private fun bytes(value: Long) =
    when {
        value >= 1048576 -> "%.1f MiB".format(value / 1048576.0)
        value >= 1024 -> "%.1f KiB".format(value / 1024.0)
        else -> "$value B"
    }

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .background(Color(0xB3132139), shape)
            .border(1.dp, aqua.copy(alpha = .19f), shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}
