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
    isSelectedVpnAvailable = {
        isSelectionCurrent() &&
            connectivity.getNetworkCapabilities(selected)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    },
    openOnSelectedNetwork = { url, proxy -> selected.openConnection(url, proxy) },
)
