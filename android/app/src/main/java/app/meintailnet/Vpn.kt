package app.meintailnet

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.LinkProperties
import android.net.NetworkRequest
import java.net.Inet4Address
import java.net.InetAddress
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.transform

data class VpnState(val on: Boolean = false, val ip: String? = null, val exitNode: Boolean = false)

/** Tailscale vergibt Adressen aus 100.64.0.0/10. */
fun isTailscaleIp(a: InetAddress): Boolean {
    if (a !is Inet4Address) return false
    val b = a.address
    return b[0].toInt() == 100 && (b[1].toInt() and 0xC0) == 64
}

/** Liest den Zustand aus Android und steuert die offizielle Tailscale-App über ihre öffentlichen Befehle. */
object Vpn {
    const val PKG = "com.tailscale.ipn"

    fun installed(ctx: Context) = ctx.packageManager.getLaunchIntentForPackage(PKG) != null

    @Suppress("DEPRECATION")
    private fun <T> find(ctx: Context, use: (Network, LinkProperties, InetAddress) -> T): T? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        for (n in cm.allNetworks) {
            if (cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) continue
            val lp = cm.getLinkProperties(n) ?: continue
            val ip = lp.linkAddresses.map { it.address }.firstOrNull(::isTailscaleIp) ?: continue
            return use(n, lp, ip)
        }
        return null
    }

    fun read(ctx: Context): VpnState =
        find(ctx) { _, lp, ip -> VpnState(true, ip.hostAddress, lp.routes.any { it.isDefaultRoute }) } ?: VpnState()

    /** Netz von Tailscale. Was darüber läuft, kann nicht neben dem Tunnel hinausgehen. */
    fun network(ctx: Context): Network? = find(ctx) { n, _, _ -> n }

    fun changes(ctx: Context): Flow<VpnState> = callbackFlow {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(Unit) }
            override fun onLost(network: Network) { trySend(Unit) }
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) { trySend(Unit) }
        }
        val request = NetworkRequest.Builder().clearCapabilities()
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN).build()
        cm.registerNetworkCallback(request, cb)
        trySend(Unit)
        awaitClose { cm.unregisterNetworkCallback(cb) }
    }.conflate().transform {
        // Android meldet Änderungen, bevor alle Angaben nachgeführt sind.
        emit(read(ctx)); delay(400); emit(read(ctx)); delay(1500); emit(read(ctx))
    }

    /** Aus einer Activity heraus zuverlässiger, weil Tailscale dann auch aus dem Tiefschlaf startet. */
    fun set(ctx: Context, on: Boolean): Boolean {
        if (!installed(ctx)) return false
        val action = if (on) "$PKG.CONNECT_VPN" else "$PKG.DISCONNECT_VPN"
        val direct = Intent(action).setClassName(PKG, "$PKG.AutomationActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        val started = ctx is Activity && direct.resolveActivityInfo(ctx.packageManager, 0) != null &&
            runCatching { ctx.startActivity(direct) }.isSuccess
        if (!started) broadcast(ctx, Intent(action))
        return true
    }

    /** name = null schaltet den Exit Node aus. */
    fun setExitNode(ctx: Context, name: String?, allowLan: Boolean) = broadcast(
        ctx,
        Intent("$PKG.USE_EXIT_NODE").putExtra("exitNode", name.orEmpty()).putExtra("allowLanAccess", allowLan),
    )

    private fun broadcast(ctx: Context, intent: Intent) = ctx.sendBroadcast(
        intent.setClassName(PKG, "$PKG.IPNReceiver")
            .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
    )
}
