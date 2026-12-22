package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProbeTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun minutes(count: Int, celsius: Float) =
        List(count + 1) { HeatSample(atMs = it * 60_000L, batteryCelsius = celsius, thermalStatus = 0) }

    @Test
    fun `widevine L1 passes and L3 fails`() {
        assertEquals(Verdict.PASS, judgeWidevine("L1").verdict)
        assertEquals(Verdict.FAIL, judgeWidevine("L3").verdict)
        assertEquals(Verdict.FAIL, judgeWidevine(null).verdict)
    }

    @Test
    fun `hdcp 1_4 and above is enough for HD`() {
        assertEquals(Verdict.PASS, judgeHdcp("HDCP-1.4").verdict)
        assertEquals(Verdict.PASS, judgeHdcp("HDCP-2.2").verdict)
        assertEquals(Verdict.WARN, judgeHdcp("HDCP-1.0").verdict)
        assertEquals(Verdict.FAIL, judgeHdcp("Unprotected").verdict)
        assertEquals(Verdict.WARN, judgeHdcp(null).verdict)
    }

    @Test
    fun `avoiding the mirror passes, mirroring warns, a broken mirror fails`() {
        assertEquals(Verdict.PASS, judgeStrategy(true, DisplayStrategy.EXTENDED, null).verdict)
        assertEquals(Verdict.PASS, judgeStrategy(true, DisplayStrategy.DEX, null).verdict)
        assertEquals(Verdict.WARN, judgeStrategy(true, DisplayStrategy.MIRROR, null).verdict)
        assertEquals(Verdict.FAIL, judgeStrategy(true, DisplayStrategy.MIRROR, "hidden").verdict)
        assertEquals(Verdict.WARN, judgeStrategy(false, null, null).verdict)
    }

    @Test
    fun `two cool hours pass the heat test`() {
        assertEquals(Verdict.PASS, judgeHeat(minutes(120, 36.5f)).verdict)
    }

    @Test
    fun `a short cool run is not a pass yet`() {
        val line = judgeHeat(minutes(30, 36.5f))
        assertEquals(Verdict.INFO, line.verdict)
        assertTrue("90 more min" in line.note.orEmpty())
    }

    @Test
    fun `one hot sample fails the heat test however long it ran`() {
        val samples = minutes(120, 36f) + HeatSample(121 * 60_000L, 45.2f, 3)
        assertEquals(Verdict.FAIL, judgeHeat(samples).verdict)
        assertEquals(Verdict.WARN, judgeHeat(minutes(10, 41f)).verdict)
    }

    @Test
    fun `the report leads with the worst finding`() {
        val report = ProbeReport(listOf(judgeWidevine("L1"), judgeStrategy(true, DisplayStrategy.MIRROR, null)))
        assertEquals(Verdict.WARN, report.worst)
        val text = report.render()
        assertTrue(text.contains("== Streaming") && text.contains("[PASS] Widevine: L1"))
        assertTrue(text.endsWith("OVERALL: WARN"))
    }

    @Test
    fun `the heat log survives a restart and keeps only the newest samples`() {
        val file = folder.newFile("heat.csv")
        val log = HeatLog(file, capacity = 3)
        repeat(5) { log.add(HeatSample(it.toLong(), 30f + it, 0)) }
        assertEquals(listOf(2L, 3L, 4L), HeatLog(file, capacity = 3).read().map { it.atMs })
        log.clear()
        assertTrue(log.read().isEmpty())
    }
}
