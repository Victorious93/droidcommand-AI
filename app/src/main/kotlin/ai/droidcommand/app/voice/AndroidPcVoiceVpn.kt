package ai.droidcommand.app.voice

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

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

private fun isSelectedVpn(
    connectivity: ConnectivityManager,
    selected: Network,
    isSelectionCurrent: () -> Boolean,
): Boolean =
    isSelectionCurrent() && connectivity.getNetworkCapabilities(selected)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
