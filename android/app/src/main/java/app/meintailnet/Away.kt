package app.meintailnet

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** name = null: dieses WLAN ist weg. */
data class WifiEvent(val id: Long, val name: String?)

/** Meldet, mit welchem WLAN das Handy verbunden ist. Den Namen gibt Android nur mit der Standort-Berechtigung heraus. */
fun wifiEvents(ctx: Context): Flow<WifiEvent> = callbackFlow {
    val cm = ctx.getSystemService(ConnectivityManager::class.java)
    val cb = object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            wifiName((caps.transportInfo as? WifiInfo)?.ssid)?.let { trySend(WifiEvent(network.networkHandle, it)) }
        }
        override fun onLost(network: Network) { trySend(WifiEvent(network.networkHandle, null)) }
    }
    cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), cb)
    awaitClose { cm.unregisterNetworkCallback(cb) }
}

suspend fun currentWifi(ctx: Context): String? = withTimeoutOrNull(5_000) { wifiEvents(ctx).map { it.name }.filterNotNull().firstOrNull() }

fun wifiName(raw: String?): String? = raw?.takeIf { it.length > 2 && it.startsWith('"') && it.endsWith('"') }?.substring(1, raw.length - 1)

/** Erkennt den Moment, in dem das WLAN zuhause verschwindet. */
class HomeWatch(private val home: String) {
    private val at = mutableSetOf<Long>()
    val atHome get() = at.isNotEmpty()

    /** true = soeben weggegangen. */
    fun leaves(e: WifiEvent): Boolean {
        if (e.name == home) { at += e.id; return false }
        return at.remove(e.id) && at.isEmpty()
    }
}

/** Schaltet Tailscale ein, wenn das WLAN zuhause verschwindet und nicht gleich wiederkommt. Läuft in [LiveService]. */
suspend fun watchHome(app: App, home: String, scope: CoroutineScope, events: Flow<WifiEvent> = wifiEvents(app), waitMs: Long = 10_000) {
    val watch = HomeWatch(home)
    var job: Job? = null
    events.collect { e ->
        if (watch.leaves(e)) {
            job?.cancel()
            job = scope.launch {
                delay(waitMs)
                if (!Vpn.read(app).on) leave(app)
            }
        } else if (watch.atHome) job?.cancel()
    }
}

private suspend fun leave(app: App) {
    app.setVpn(app, true)
    val on = withTimeoutOrNull(30_000) { while (!Vpn.read(app).on) delay(1_000); true }
    // Aus dem Hintergrund startet Tailscale nicht auf jedem Handy.
    if (on == null) app.getSystemService(NotificationManager::class.java).notify(
        "away", 1,
        Notification.Builder(app, "away").setSmallIcon(R.drawable.ic_power).setContentTitle("Du bist unterwegs").setContentText("Tippe, um Tailscale einzuschalten")
            .setContentIntent(PendingIntent.getActivity(app, 3, Intent(app, ToggleActivity::class.java).putExtra("on", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true).build(),
    )
}
