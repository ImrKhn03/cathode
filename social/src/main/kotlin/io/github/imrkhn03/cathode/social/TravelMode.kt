package io.github.imrkhn03.cathode.social

import kotlinx.serialization.Serializable

/**
 * What came back from fetching an address that answers 204 with no body on an open connection.
 * [status] is null when nothing answered.
 */
data class ConnectivityCheck(val status: Int?, val redirect: String? = null, val bodyLength: Long = 0)

sealed interface Connectivity {
    data object Online : Connectivity

    data object Offline : Connectivity

    data class CaptivePortal(val loginUrl: String?) : Connectivity
}

/** A login page shows itself by redirecting the check or by answering it with a page of its own. */
fun classifyConnectivity(check: ConnectivityCheck): Connectivity = when (check.status) {
    null -> Connectivity.Offline
    204 -> Connectivity.Online
    in 300..399 -> Connectivity.CaptivePortal(check.redirect)
    200 -> if (check.bodyLength > 0) Connectivity.CaptivePortal(null) else Connectivity.Online
    else -> Connectivity.Offline
}

@Serializable
data class DisplaySettings(
    val width: Int,
    val height: Int,
    val refreshRate: Float,
    val density: Int,
    val overscanPercent: Int = 0,
)

sealed interface TravelStep {
    /** Drop the home screen's overrides and let the borrowed screen run at its own best mode. */
    data object UseScreenDefaults : TravelStep

    /** Offer mirror touch so the network's login page can be completed from the remote. */
    data class MirrorTouchLogin(val loginUrl: String?) : TravelStep

    data class RestoreDisplay(val settings: DisplaySettings) : TravelStep
}

data class TravelUpdate(val mode: TravelMode, val steps: List<TravelStep>)

@Serializable
data class TravelMode(
    val homeNetwork: String? = null,
    val homeDisplay: DisplaySettings? = null,
    val away: Boolean = false,
) {
    fun markHome(network: String, display: DisplaySettings): TravelMode =
        copy(homeNetwork = network, homeDisplay = display, away = false)

    /**
     * Call when the phone joins a network. [display] is what the screen is set to right now. Until a
     * home network has been marked nothing about the display is touched, because every network would
     * look foreign.
     */
    fun onNetwork(network: String, display: DisplaySettings, check: ConnectivityCheck): TravelUpdate {
        val login = (classifyConnectivity(check) as? Connectivity.CaptivePortal)?.let { TravelStep.MirrorTouchLogin(it.loginUrl) }
        return when {
            network == homeNetwork && away -> TravelUpdate(copy(away = false), listOfNotNull(homeDisplay?.let(TravelStep::RestoreDisplay)))
            network == homeNetwork -> TravelUpdate(copy(homeDisplay = display), emptyList())
            homeNetwork == null || away -> TravelUpdate(this, listOfNotNull(login))
            else -> TravelUpdate(copy(away = true), listOfNotNull(TravelStep.UseScreenDefaults, login))
        }
    }
}
