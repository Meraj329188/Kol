package io.aimobix.vpn

import android.app.*
import android.content.Intent
import android.net.*
import android.os.SystemClock.elapsedRealtime
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class Phase(
    val label: String,
    val busy: Boolean = false,
) {
    DISCONNECTED("Disconnected"),
    CONNECTING("Connecting", true),
    CONNECTED("Connected", true),
    RECONNECTING("Reconnecting", true),
    DISCONNECTING("Disconnecting", true),
    OFFLINE("Network unavailable", true),
    FAILED("Connection failed"),
    INVALID("Profile or permission error"),
}

data class Status(
    val phase: Phase = Phase.DISCONNECTED,
    val message: String = "",
    val network: String = "—",
    val seconds: Long = 0,
    val rx: Long = 0,
    val tx: Long = 0,
    val history: List<String> = emptyList(),
)

object Session {
    private val state = MutableStateFlow(Status())
    val status = state.asStateFlow()

    fun publish(s: Status) {
        val prev = state.value
        val logs =
            if (s.phase == prev.phase && s.message == prev.message) {
                prev.history
            } else {
                (listOf("${s.phase.label} · ${s.message}") + prev.history).take(10)
            }
        state.value = s.copy(history = logs)
    }
}

private data class Link(
    val network: Network,
    val type: String,
)

private class Revoked : Exception()

private class Lost : Exception()

private class Expired : Exception()

class SessionService : Service() {
    companion object {
        const val STOP = "io.aimobix.vpn.STOP"
        private const val CHANNEL = "session"
        private val exclusive = Mutex()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private val links = linkedMapOf<Network, Link>()
    private val link = MutableStateFlow<Link?>(null)
    private val cm by lazy { getSystemService(ConnectivityManager::class.java)!! }
    private val notifications by lazy { getSystemService(NotificationManager::class.java)!! }
    private val backend by lazy { GoBackend(applicationContext) }
    private var destroyed = false

    @Volatile private var down = true
    private val tunnel =
        object : Tunnel {
            override fun getName() = "MERAJX"

            override fun onStateChange(newState: Tunnel.State) {
                down = newState == Tunnel.State.DOWN
            }
        }
    private val callback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(
                n: Network,
                caps: NetworkCapabilities,
            ) {
                val type =
                    when {
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                        else -> "Other"
                    }
                links[n] = Link(n, type)
                link.value = links.values.lastOrNull()
            }

            override fun onLost(n: Network) {
                links.remove(n)
                link.value = links.values.lastOrNull()
            }
        }

    override fun onBind(intent: Intent?) = null

    private fun notification(label: String): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), flags)
        val stop = PendingIntent.getService(this, 2, Intent(this, SessionService::class.java).setAction(STOP), flags)
        return Notification
            .Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.merajx_shield)
            .setContentTitle("MERAJX VPN")
            .setContentText(label)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                Notification.Action
                    .Builder(
                        android.graphics.drawable.Icon
                            .createWithResource(this, R.drawable.merajx_shield),
                        "Disconnect",
                        stop,
                    ).build(),
            ).build()
    }

    private fun show(
        phase: Phase,
        message: String,
    ) {
        if (destroyed) return
        Session.publish(Status(phase, message, link.value?.type ?: "—"))
        if (phase.busy) runCatching { notifications.notify(1, notification(phase.label)) }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action == STOP) {
            if (job == null) {
                stopSelf()
            } else {
                show(Phase.DISCONNECTING, "Closing tunnel")
                job?.cancel()
            }
        } else if (job == null) {
            try {
                notifications.createNotificationChannel(NotificationChannel(CHANNEL, "VPN", NotificationManager.IMPORTANCE_LOW))
                startForeground(1, notification("Connecting"))
                show(Phase.CONNECTING, "Checking profile")
                job =
                    scope.launch {
                        var result = Status()
                        try {
                            exclusive.withLock { result = runSession() }
                        } catch (_: CancellationException) {
                            // A stop request always waits for the backend cleanup below.
                        } catch (_: Revoked) {
                            result = Status(Phase.INVALID, "VPN permission lost or tunnel closed")
                        } catch (_: LinkageError) {
                            result = Status(Phase.FAILED, "Native backend unavailable")
                        } catch (_: Exception) {
                            result = Status(Phase.FAILED, "Unable to run VPN service")
                        } finally {
                            runCatching { cm.unregisterNetworkCallback(callback) }
                            if (!destroyed) {
                                Session.publish(result)
                                stopForeground(STOP_FOREGROUND_REMOVE)
                                job = null
                                stopSelf()
                            }
                        }
                    }
            } catch (_: Exception) {
                Session.publish(Status(Phase.FAILED, "Android blocked foreground service"))
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun runSession(): Status {
        val prefs = Profiles(this)
        val config =
            try {
                withContext(Dispatchers.IO) { parseProfile(prefs.read(prefs.selected), prefs.resolver, true) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return Status(Phase.INVALID, "Reimport a valid single-peer profile")
            }
        cm.registerNetworkCallback(
            NetworkRequest
                .Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                .build(),
            callback,
            android.os.Handler(mainLooper),
        )
        var failures = 0
        while (true) {
            if (link.value == null) {
                if (withTimeoutOrNull(2000) { link.first { it != null } } == null) {
                    show(Phase.OFFLINE, "Waiting for a validated network")
                    if (!prefs.recovery || withTimeoutOrNull(60000) { link.first { it != null } } == null) {
                        return Status(Phase.FAILED, "Network unavailable")
                    }
                }
            }
            val current = link.value ?: continue
            if (VpnService.prepare(this) != null) throw Revoked()
            show(if (failures == 0) Phase.CONNECTING else Phase.RECONNECTING, "Starting WireGuard")
            var stable = false
            val reason =
                try {
                    withContext(Dispatchers.IO) { backend.setState(tunnel, Tunnel.State.UP, config) }
                    show(Phase.CONNECTING, "Tunnel open · awaiting handshake")
                    observe(config, current) { stable = true }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Revoked) {
                    throw e
                } catch (_: Lost) {
                    "Underlying network changed"
                } catch (_: Expired) {
                    "Handshake timeout · check peer, keys and network"
                } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                    return Status(Phase.INVALID, "A routed app is missing")
                } catch (_: Exception) {
                    "Tunnel or endpoint unavailable"
                } finally {
                    if (Session.status.value.phase == Phase.CONNECTED) show(Phase.DISCONNECTING, "Closing tunnel")
                    withContext(NonCancellable + Dispatchers.IO) {
                        backend.setState(tunnel, Tunnel.State.DOWN, null)
                    }
                }
            if (stable) failures = 0
            val wait = Policy.retrySeconds(++failures, prefs.recovery)
            if (wait < 0) return Status(Phase.FAILED, reason)
            show(Phase.RECONNECTING, "$reason · retry $failures/3 in ${wait}s")
            delay(wait * 1000L)
        }
    }

    private suspend fun observe(
        config: Config,
        current: Link,
        stable: () -> Unit,
    ): Nothing {
        val start = elapsedRealtime()
        var since = 0L
        val key = config.peers.single().publicKey
        while (true) {
            if (down) throw Revoked()
            if (link.value != current) throw Lost()
            val stats = withContext(Dispatchers.IO) { backend.getStatistics(tunnel) }
            val stamp = stats.peer(key)?.latestHandshakeEpochMillis() ?: 0L
            val now = elapsedRealtime()
            if (down) throw Revoked()
            if (link.value != current) throw Lost()
            if (stamp > 0 && Policy.fresh(System.currentTimeMillis() - stamp)) {
                if (since == 0L) {
                    since = now
                    show(Phase.CONNECTED, "Peer handshake verified")
                }
                if (now - since >= 60000) stable()
                Session.publish(Session.status.value.copy(seconds = (now - since) / 1000, rx = stats.totalRx(), tx = stats.totalTx()))
            } else if (since != 0L || now - start >= 25000) {
                throw Expired()
            }
            delay(if (since == 0L) 1000L else 3000L)
        }
    }

    override fun onDestroy() {
        destroyed = true
        scope.cancel()
        if (Session.status.value.phase.busy) Session.publish(Status(Phase.FAILED, "Service stopped"))
        super.onDestroy()
    }
}
