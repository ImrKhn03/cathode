package io.github.imrkhn03.cathode.stick.core

/** One app screen from the system's own list of what is open. */
data class OpenTask(val id: Int, val displayId: Int, val packageName: String, val visible: Boolean)

/** Where the phone's assistant is once it has been called. */
sealed interface AssistantPlace {
    data object OnTv : AssistantPlace

    /** It opened on a screen the room cannot see, as assistants do on a phone, and has to be carried over. */
    data class Elsewhere(val taskId: Int) : AssistantPlace

    data object NotOpen : AssistantPlace
}

/** The app behind the phone's assistant setting, which names one of its services. Null when the phone has none. */
fun assistantPackage(setting: String): String? =
    setting.trim().substringBefore('/').takeIf { it.isNotEmpty() && it != "null" }

/**
 * Reads `am stack list`: a line naming a screen and its display, then one for the app on it. Android 11 and
 * older call the screen a stack.
 */
fun openTasks(listing: String): List<OpenTask> {
    val tasks = mutableListOf<OpenTask>()
    var display: Int? = null
    for (line in listing.lineSequence()) {
        ROOT.find(line)?.let { display = it.groupValues[1].toInt() }
        val task = TASK.find(line) ?: continue
        val on = display ?: continue
        tasks += OpenTask(task.groupValues[1].toInt(), on, task.groupValues[2], task.groupValues[3] == "true")
        display = null
    }
    return tasks
}

/**
 * Screens that opened over the black guard on the phone's own panel, top first. The panel is dark while the
 * picture is on the monitor, so a dialog there is one nobody can see or answer, and it is carried to the
 * TV's display. [tasks] are in the system's order, top first; the guard is the only screen of
 * [guardPackage] off the TV's display.
 */
fun panelStrays(tasks: List<OpenTask>, guardPackage: String, tvDisplay: Int): List<Int> {
    val guard = tasks.indexOfFirst { it.packageName == guardPackage && it.displayId != tvDisplay }
    if (guard < 0) return emptyList()
    val panel = tasks[guard].displayId
    return tasks.take(guard).filter { it.displayId == panel && it.visible }.map { it.id }
}

fun assistantPlace(tasks: List<OpenTask>, assistantPackage: String, tvDisplay: Int): AssistantPlace {
    val showing = tasks.filter { it.packageName == assistantPackage && it.visible }
    return when {
        showing.any { it.displayId == tvDisplay } -> AssistantPlace.OnTv
        showing.isNotEmpty() -> AssistantPlace.Elsewhere(showing.first().id)
        else -> AssistantPlace.NotOpen
    }
}

/** Google's app answers as Gemini, whatever the app itself is called. */
fun assistantName(packageName: String, label: String): String = if (packageName == GOOGLE_APP) GEMINI else label

const val GOOGLE_APP = "com.google.android.googlequicksearchbox"
const val GEMINI_APP = "com.google.android.apps.bard"
const val GEMINI = "Gemini"

private val ROOT = Regex("""^(?:RootTask|Stack) id=\d+ .*displayId=(\d+)""")
private val TASK = Regex("""^\s+taskId=(\d+): ([^/\s]+)/\S+ .*visible=(true|false)""")

/**
 * Whether the assistant is listening or speaking, read from `dumpsys audio`: it holds the sound, has a
 * microphone open, or one of its players is running. Lines that begin with a date are past events.
 */
fun assistantBusy(audio: String, assistantPackage: String, uid: Int?): Boolean {
    var recording = false
    for (line in audio.lineSequence()) {
        val text = line.trim()
        when {
            text.startsWith("riid ") -> recording = text.endsWith("active? true")
            text.startsWith("source:") && " -- pack: $assistantPackage -- " in text -> return true
            text.startsWith("session:") && recording && " -- pack:$assistantPackage -- " in text -> return true
            uid != null && text.startsWith("AudioPlaybackConfiguration") && " u/pid:$uid/" in text && " state:started " in text -> return true
        }
    }
    return false
}

enum class AssistantState { BUSY, IDLE, GONE }

/** What the shell sees of an open assistant: its state, and the app showing behind it. */
data class AssistantReport(val state: AssistantState, val behind: String?) {
    fun wire(): String = "${state.name} ${behind ?: NOTHING}"
}

fun assistantReport(wire: String): AssistantReport? {
    val parts = wire.trim().split(' ')
    val state = AssistantState.entries.firstOrNull { it.name == parts.firstOrNull() } ?: return null
    return AssistantReport(state, parts.getOrNull(1)?.takeIf { it != NOTHING })
}

/**
 * Decides when an assistant left open on the TV has done its work. [scene] is anything that differs when
 * the TV shows or plays something else: while it differs from how the TV was, the assistant did what it
 * was asked and goes after a moment. An answer with nothing to show for it stays long enough to read.
 * Music that only stopped while the assistant listened is back by then, so it does not count.
 */
class AssistantWatch(
    openedMs: Long,
    private val scene: Any?,
    private val actedMs: Long = 4_000,
    private val readingMs: Long = 30_000,
) {
    private var lastActiveMs = openedMs

    fun finished(nowMs: Long, state: AssistantState, lastInputMs: Long, scene: Any?): Boolean {
        if (state == AssistantState.BUSY) lastActiveMs = nowMs
        if (state != AssistantState.IDLE) return false
        return nowMs - maxOf(lastActiveMs, lastInputMs) >= if (scene != this.scene) actedMs else readingMs
    }
}

private const val NOTHING = "-"
