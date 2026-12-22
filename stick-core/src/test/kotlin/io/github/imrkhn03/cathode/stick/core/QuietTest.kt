package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Test

class QuietTest {
    private fun app(name: String, requested: Boolean = true, granted: Boolean = false, fixed: Boolean = false) =
        NotifyStanding(name, requested, granted, fixed)

    @Test
    fun `an app that would ask is answered in advance`() {
        assertEquals(listOf("com.youtube"), appsToQuiet(listOf(app("com.youtube")), self = "cathode"))
    }

    @Test
    fun `an app that never asks for notifications is left alone`() {
        assertEquals(emptyList<String>(), appsToQuiet(listOf(app("com.calc", requested = false)), self = "cathode"))
    }

    @Test
    fun `an app already allowed keeps its permission`() {
        assertEquals(emptyList<String>(), appsToQuiet(listOf(app("com.chat", granted = true)), self = "cathode"))
    }

    @Test
    fun `an app a policy already decided is left as decided`() {
        assertEquals(emptyList<String>(), appsToQuiet(listOf(app("com.work", fixed = true)), self = "cathode"))
    }

    @Test
    fun `cathode never silences itself`() {
        assertEquals(emptyList<String>(), appsToQuiet(listOf(app("cathode")), self = "cathode"))
    }

    @Test
    fun `only the apps that would ask are picked from a mixed list`() {
        val apps = listOf(app("a"), app("b", granted = true), app("c"), app("d", requested = false))
        assertEquals(listOf("a", "c"), appsToQuiet(apps, self = "cathode"))
    }
}
