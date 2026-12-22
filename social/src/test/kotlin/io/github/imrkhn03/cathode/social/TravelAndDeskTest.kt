package io.github.imrkhn03.cathode.social

import org.junit.Assert.assertEquals
import org.junit.Test

class TravelAndDeskTest {
    private val homeDisplay = DisplaySettings(width = 2560, height = 1440, refreshRate = 75f, density = 426, overscanPercent = 2)
    private val hotelDisplay = DisplaySettings(width = 1920, height = 1080, refreshRate = 60f, density = 320)
    private val online = ConnectivityCheck(status = 204)
    private val portal = ConnectivityCheck(status = 302, redirect = "http://login.hotel.example/start")
    private val atHome = TravelMode().markHome("home-wifi", homeDisplay)

    @Test
    fun `an empty 204 means the internet is reachable`() {
        assertEquals(Connectivity.Online, classifyConnectivity(online))
        assertEquals(Connectivity.Online, classifyConnectivity(ConnectivityCheck(status = 200, bodyLength = 0)))
    }

    @Test
    fun `a redirect is a login page and its address is kept`() {
        assertEquals(Connectivity.CaptivePortal("http://login.hotel.example/start"), classifyConnectivity(portal))
        assertEquals(Connectivity.CaptivePortal(null), classifyConnectivity(ConnectivityCheck(status = 307)))
    }

    @Test
    fun `a page where an empty answer was expected is a login page`() {
        assertEquals(Connectivity.CaptivePortal(null), classifyConnectivity(ConnectivityCheck(status = 200, bodyLength = 4_096)))
    }

    @Test
    fun `no answer or a server error means no internet`() {
        assertEquals(Connectivity.Offline, classifyConnectivity(ConnectivityCheck(status = null)))
        assertEquals(Connectivity.Offline, classifyConnectivity(ConnectivityCheck(status = 503)))
    }

    @Test
    fun `a foreign network behind a login page frees the display and proposes mirror touch`() {
        val update = atHome.onNetwork("hotel-guest", homeDisplay, portal)
        assertEquals(
            listOf(TravelStep.UseScreenDefaults, TravelStep.MirrorTouchLogin("http://login.hotel.example/start")),
            update.steps,
        )
        assertEquals(atHome.copy(away = true), update.mode)
    }

    @Test
    fun `an open foreign network needs no login step`() {
        assertEquals(listOf(TravelStep.UseScreenDefaults), atHome.onNetwork("cafe", homeDisplay, online).steps)
    }

    @Test
    fun `while away the display is freed once and the login is proposed each time it is needed`() {
        val away = atHome.onNetwork("hotel-guest", homeDisplay, portal).mode
        assertEquals(TravelUpdate(away, listOf(TravelStep.MirrorTouchLogin(null))), away.onNetwork("airport", hotelDisplay, ConnectivityCheck(200, bodyLength = 900)))
        assertEquals(TravelUpdate(away, emptyList()), away.onNetwork("hotel-guest", hotelDisplay, online))
    }

    @Test
    fun `coming home restores the display that was in use at home, not the hotel's`() {
        val away = atHome.onNetwork("hotel-guest", homeDisplay, online).mode
        val back = away.onNetwork("home-wifi", hotelDisplay, online)
        assertEquals(listOf(TravelStep.RestoreDisplay(homeDisplay)), back.steps)
        assertEquals(atHome, back.mode)
    }

    @Test
    fun `a display change made at home is the one remembered`() {
        val changed = homeDisplay.copy(refreshRate = 60f)
        val update = atHome.onNetwork("home-wifi", changed, online)
        assertEquals(TravelUpdate(atHome.copy(homeDisplay = changed), emptyList()), update)
    }

    @Test
    fun `before a home network is marked the display is left alone but a login is still proposed`() {
        val unset = TravelMode()
        assertEquals(TravelUpdate(unset, listOf(TravelStep.MirrorTouchLogin("http://login.hotel.example/start"))), unset.onNetwork("hotel-guest", hotelDisplay, portal))
        assertEquals(TravelUpdate(unset, emptyList()), unset.onNetwork("somewhere", hotelDisplay, online))
    }

    @Test
    fun `switching to the desk pauses the TV, lets go of the screen and starts DeX`() {
        assertEquals(
            DeskSwitch(
                DeskState.DESK,
                listOf(
                    DeskStep.PAUSE_PLAYBACK,
                    DeskStep.REMEMBER_TV_APP,
                    DeskStep.RELEASE_HOME_SCREEN,
                    DeskStep.CLEAR_DISPLAY_OVERRIDE,
                    DeskStep.START_DEX,
                ),
            ),
            DeskState.TV.switchTo(DeskState.DESK),
        )
    }

    @Test
    fun `switching back to the TV undoes those steps in reverse`() {
        assertEquals(
            DeskSwitch(
                DeskState.TV,
                listOf(DeskStep.STOP_DEX, DeskStep.APPLY_DISPLAY_OVERRIDE, DeskStep.TAKE_HOME_SCREEN, DeskStep.RESUME_TV_APP),
            ),
            DeskState.DESK.switchTo(DeskState.TV),
        )
    }

    @Test
    fun `switching to the state already in use does nothing`() {
        assertEquals(DeskSwitch(DeskState.TV, emptyList()), DeskState.TV.switchTo(DeskState.TV))
        assertEquals(DeskSwitch(DeskState.DESK, emptyList()), DeskState.DESK.switchTo(DeskState.DESK))
    }
}
