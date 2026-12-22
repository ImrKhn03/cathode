package io.github.imrkhn03.cathode.stick.core

import java.io.File
import java.io.IOException

enum class Verdict { PASS, INFO, WARN, FAIL }

data class ProbeLine(
    val section: String,
    val name: String,
    val value: String,
    val verdict: Verdict = Verdict.INFO,
    val note: String? = null,
)

data class ProbeReport(val lines: List<ProbeLine>) {
    val worst: Verdict get() = lines.maxOfOrNull { it.verdict } ?: Verdict.INFO

    fun render(): String = buildString {
        for ((section, entries) in lines.groupBy { it.section }) {
            appendLine("== $section")
            for (line in entries) {
                append("[${line.verdict}] ${line.name}: ${line.value}")
                line.note?.let { append("  ($it)") }
                appendLine()
            }
        }
        append("OVERALL: $worst")
    }
}

fun judgeWidevine(securityLevel: String?): ProbeLine = when (securityLevel) {
    "L1" -> ProbeLine("Streaming", "Widevine", "L1", Verdict.PASS, "HD and 4K playback are allowed")
    null -> ProbeLine("Streaming", "Widevine", "not available", Verdict.FAIL, "protected streaming will not play")
    else -> ProbeLine("Streaming", "Widevine", securityLevel, Verdict.FAIL, "streaming apps will cap this phone at SD")
}

/** Streaming apps want HDCP 1.4 or better for HD on an external screen, and 2.2 for 4K. */
fun judgeHdcp(connected: String?): ProbeLine {
    val version = connected?.let { Regex("""(\d+)\.(\d+)""").find(it) }
        ?.let { it.groupValues[1].toInt() * 10 + it.groupValues[2].toInt() }
    return when {
        connected == null -> ProbeLine("Streaming", "HDCP to the screen", "unknown", Verdict.WARN, "plug the monitor in first")
        version == null -> ProbeLine("Streaming", "HDCP to the screen", connected, Verdict.FAIL, "HD apps may show a black picture")
        version >= 22 -> ProbeLine("Streaming", "HDCP to the screen", connected, Verdict.PASS, "enough for 4K")
        version >= 14 -> ProbeLine("Streaming", "HDCP to the screen", connected, Verdict.PASS, "enough for HD")
        else -> ProbeLine("Streaming", "HDCP to the screen", connected, Verdict.WARN, "HD may be refused")
    }
}

fun judgeStrategy(external: Boolean, strategy: DisplayStrategy?, mirrorProblem: String?): ProbeLine = when {
    !external -> ProbeLine("Display", "Strategy", "no screen attached", Verdict.WARN, "plug the monitor in first")
    strategy == DisplayStrategy.EXTENDED ->
        ProbeLine("Display", "Strategy", "extended", Verdict.PASS, "the monitor runs at its own resolution, no mirroring")
    strategy == DisplayStrategy.DEX ->
        ProbeLine("Display", "Strategy", "DeX full screen", Verdict.PASS, "Samsung drives the monitor, no mirroring")
    mirrorProblem != null -> ProbeLine("Display", "Strategy", "mirror", Verdict.FAIL, mirrorProblem)
    else -> ProbeLine("Display", "Strategy", "mirror", Verdict.WARN, "the phone panel has to stay on")
}

data class HeatSample(val atMs: Long, val batteryCelsius: Float, val thermalStatus: Int)

fun judgeHeat(samples: List<HeatSample>): ProbeLine {
    if (samples.isEmpty()) return ProbeLine("Heat", "Battery", "no samples yet", Verdict.INFO)
    val peak = samples.maxOf { it.batteryCelsius }
    val minutes = (samples.last().atMs - samples.first().atMs) / 60_000
    val value = "peak %.1f°C over %d min".format(peak, minutes)
    return when {
        peak >= HEAT_FAIL_CELSIUS -> ProbeLine("Heat", "Battery", value, Verdict.FAIL, "too hot to leave running; take the case off or add cooling")
        peak >= HEAT_WARN_CELSIUS -> ProbeLine("Heat", "Battery", value, Verdict.WARN, "warm; charging will slow down")
        minutes < HEAT_TEST_MINUTES -> ProbeLine("Heat", "Battery", value, Verdict.INFO, "keep playing for ${HEAT_TEST_MINUTES - minutes} more min")
        else -> ProbeLine("Heat", "Battery", value, Verdict.PASS, "stayed cool for the whole test")
    }
}

const val HEAT_WARN_CELSIUS = 40f
const val HEAT_FAIL_CELSIUS = 45f
const val HEAT_TEST_MINUTES = 120L

/** A rolling one-day temperature log, one line per minute, that survives restarts. */
class HeatLog(private val file: File, private val capacity: Int = 24 * 60) {
    @Synchronized
    fun add(sample: HeatSample) {
        val kept = (read() + sample).takeLast(capacity)
        try {
            file.writeText(kept.joinToString("\n") { "${it.atMs},${it.batteryCelsius},${it.thermalStatus}" })
        } catch (_: IOException) {
        }
    }

    @Synchronized
    fun read(): List<HeatSample> = try {
        file.readLines().mapNotNull { line ->
            val parts = line.split(',')
            val at = parts.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
            val celsius = parts.getOrNull(1)?.toFloatOrNull() ?: return@mapNotNull null
            HeatSample(at, celsius, parts.getOrNull(2)?.toIntOrNull() ?: 0)
        }
    } catch (_: IOException) {
        emptyList()
    }

    @Synchronized
    fun clear() {
        file.delete()
    }
}
