package ai.droidcommand.app.voice

import ai.droidcommand.llm.pchost.verifyPcVoiceTlsPeer
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.URI

/** Bind to the owner-selected Network instance, never the process or the current default. */
internal fun pcVoiceVpnHttps(
    connectivity: ConnectivityManager,
    selected: Network,
    isSelectionCurrent: () -> Boolean,
): PcVoiceVpnHttps = PcVoiceVpnHttps(
    isSelectedVpnAvailable = { isSelectedVpn(connectivity, selected, isSelectionCurrent) },
    openOnSelectedNetwork = { url, proxy -> selected.openConnection(url, proxy) },
)

/** The selected Android Network supplies both resolution and the socket binding. */
internal fun pcVoiceVpnSocket(
    connectivity: ConnectivityManager,
    selected: Network,
    isSelectionCurrent: () -> Boolean,
): PcVoiceVpnSocket = PcVoiceVpnSocket(
    isSelected = { isSelectedVpn(connectivity, selected, isSelectionCurrent) },
    resolveOnSelectedNetwork = { host -> selected.getAllByName(host) },
    createOnSelectedNetwork = { selected.socketFactory.createSocket() },
)

/**
 * Credential-free preflight for one approved endpoint, pinned key, and foreground selection.
 * Use a monotonic selection check that stays false after End, replacement, or network loss.
 * Run off the UI thread; this cannot authorize a new connection.
 */
internal fun verifyPcVoiceOnSelectedVpn(
    connectivity: ConnectivityManager,
    selected: Network,
    address: URI,
    expectedSpkiSha256: String,
    isSelectionCurrent: () -> Boolean,
): Boolean {
    val bound = pcVoiceVpnSocket(connectivity, selected, isSelectionCurrent)
    return verifyPcVoiceTlsPeer(
        address,
        expectedSpkiSha256,
        { isSelectedVpn(connectivity, selected, isSelectionCurrent) },
        bound::open,
    )
}

private fun isSelectedVpn(
    connectivity: ConnectivityManager,
    selected: Network,
    isSelectionCurrent: () -> Boolean,
): Boolean =
    isSelectionCurrent() && connectivity.getNetworkCapabilities(selected)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
