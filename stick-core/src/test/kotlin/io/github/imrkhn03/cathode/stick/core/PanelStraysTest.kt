package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PanelStraysTest {
    private val cathode = "io.github.imrkhn03.cathode"
    private val guard = OpenTask(258, displayId = 0, packageName = cathode, visible = true)
    private val launcher = OpenTask(7, displayId = 0, packageName = "com.sec.android.app.launcher", visible = false)
    private val home = OpenTask(259, displayId = 13, packageName = cathode, visible = true)

    @Test
    fun `a dialog that opened over the dark panel is carried to the TV`() {
        val pairing = OpenTask(254, displayId = 0, packageName = "com.android.settings", visible = true)
        assertEquals(listOf(254), panelStrays(listOf(pairing, guard, launcher, home), cathode, tvDisplay = 13))
    }

    @Test
    fun `with only the guard on the panel nothing moves`() {
        assertEquals(emptyList<Int>(), panelStrays(listOf(guard, launcher, home), cathode, tvDisplay = 13))
    }

    @Test
    fun `what lies under the guard stays on the phone`() {
        val shownLauncher = launcher.copy(visible = true)
        assertEquals(emptyList<Int>(), panelStrays(listOf(guard, shownLauncher, home), cathode, tvDisplay = 13))
    }

    @Test
    fun `screens on the TV and hidden ones are left alone`() {
        val onTv = OpenTask(300, displayId = 13, packageName = "com.spotify.music", visible = true)
        val hidden = OpenTask(301, displayId = 0, packageName = "com.android.settings", visible = false)
        assertEquals(emptyList<Int>(), panelStrays(listOf(onTv, home, hidden, guard, launcher), cathode, tvDisplay = 13))
    }

    @Test
    fun `without a guard the phone is being used as a phone`() {
        val settings = OpenTask(254, displayId = 0, packageName = "com.android.settings", visible = true)
        assertEquals(emptyList<Int>(), panelStrays(listOf(settings, launcher), cathode, tvDisplay = 13))
        assertEquals(emptyList<Int>(), panelStrays(listOf(settings, guard.copy(displayId = 0)), cathode, tvDisplay = 0))
    }

    @Test
    fun `several screens over the guard all go, top first`() {
        val call = OpenTask(310, displayId = 0, packageName = "com.samsung.android.incallui", visible = true)
        val dialog = OpenTask(311, displayId = 0, packageName = "com.android.settings", visible = true)
        assertEquals(listOf(310, 311), panelStrays(listOf(call, dialog, guard, launcher), cathode, tvDisplay = 13))
    }
}
