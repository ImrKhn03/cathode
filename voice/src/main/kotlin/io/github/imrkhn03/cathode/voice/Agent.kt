package io.github.imrkhn03.cathode.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** The hands agent mode works with. Each action reports whether the device carried it out. */
interface AgentDevice {
    /** The screen once it has settled after the last action. */
    suspend fun screen(): ScreenSnapshot

    /** Presses exactly [target], not an ancestor or a neighbour, because the rules were checked against it. */
    suspend fun click(target: LocatedNode): Boolean
    suspend fun type(target: LocatedNode, text: String, submit: Boolean): Boolean

    /** A null [target] scrolls the screen's main list. */
    suspend fun scroll(target: LocatedNode?, direction: Direction): Boolean
    suspend fun back(): Boolean
}

/** Enough to find the same element on a later visit to the screen. [occurrence] picks among equal matches, from 0. */
@Serializable
data class NodeSelector(
    val viewId: String? = null,
    val text: String? = null,
    val contentDescription: String? = null,
    val className: String? = null,
    val occurrence: Int = 0,
)

@Serializable
sealed interface MacroStep {
    @Serializable
    @SerialName("click")
    data class Click(val target: NodeSelector) : MacroStep

    @Serializable
    @SerialName("type")
    data class Type(val target: NodeSelector, val text: String, val submit: Boolean) : MacroStep

    @Serializable
    @SerialName("scroll")
    data class Scroll(val target: NodeSelector? = null, val direction: Direction) : MacroStep

    @Serializable
    @SerialName("back")
    data object Back : MacroStep
}

@Serializable
data class Macro(val name: String, val goal: String, val packageName: String, val steps: List<MacroStep>)

data class AgentRun(
    val goal: String,
    val succeeded: Boolean,
    val summary: String,
    val packageName: String,
    val steps: List<MacroStep>,
) {
    /** Null unless the run succeeded, since only a run that worked is worth repeating. */
    fun toMacro(name: String): Macro? = if (succeeded && steps.isNotEmpty()) Macro(name, goal, packageName, steps) else null
}

sealed interface ReplayResult {
    data class Completed(val steps: Int) : ReplayResult

    /** [atStep] counts from 0 and names the step that did not run. */
    data class Stopped(val atStep: Int, val reason: String) : ReplayResult
}

@Serializable
enum class StepOutcome { DONE, BLOCKED, DECLINED, FAILED }

@Serializable
sealed interface AgentEvent {
    @Serializable
    @SerialName("agent_started")
    data class Started(val goal: String) : AgentEvent

    @Serializable
    @SerialName("agent_step")
    data class Step(val number: Int, val action: String, val outcome: StepOutcome, val detail: String? = null) : AgentEvent

    @Serializable
    @SerialName("agent_finished")
    data class Finished(val success: Boolean, val summary: String) : AgentEvent

    @Serializable
    @SerialName("agent_cancelled")
    data object Cancelled : AgentEvent
}

/**
 * Works an app with no adapter by reading its screen and pressing things, one step per round with the
 * assistant. [confirm] asks the person at the TV before a sign-out or deletion and returns their answer.
 * Cancel the coroutine that called [run] or [replay] to stop.
 */
class AgentRunner(
    private val device: AgentDevice,
    private val llm: () -> LlmProvider?,
    private val confirm: suspend (question: String) -> Boolean,
    private val policy: AgentPolicy = AgentPolicy(),
) {
    private val reported = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val events: SharedFlow<AgentEvent> = reported.asSharedFlow()

    suspend fun run(goal: String): AgentRun = cancellable {
        reported.tryEmit(AgentEvent.Started(goal))
        val first = device.screen().view()
        val ending = work(goal, first)
        reported.tryEmit(AgentEvent.Finished(ending.success, ending.summary))
        AgentRun(goal, ending.success, ending.summary, first.screen.packageName, ending.steps)
    }

    private suspend fun work(goal: String, first: ScreenView): Ending {
        val done = mutableListOf<MacroStep>()
        fun end(success: Boolean, summary: String) = Ending(success, summary, done.toList())
        val provider = llm() ?: return end(false, "No assistant is set up.")
        var view = first
        var conversation = listOf<LlmMessage>(LlmMessage.User("Goal: $goal\n\n${view.text}", view.screen.screenshotJpegBase64))
        var turns = 0
        while (true) {
            val response = try {
                provider.complete(LlmRequest(AGENT_PROMPT, conversation, AGENT_TOOLS))
            } catch (e: ProviderException) {
                return end(false, "The assistant could not be reached.")
            }
            if (response.stop == StopReason.REFUSAL) return end(false, "The assistant declined this task.")
            val call = response.message.toolCalls.firstOrNull()
            if (response.stop == StopReason.MAX_TOKENS || call == null) {
                return end(false, response.message.text.ifBlank { "Stopped without finishing." })
            }
            val problems = AGENT_TOOLS.firstOrNull { it.name == call.name }?.let { validate(it.schema, call.arguments) }
            val args = (call.arguments as? JsonObject)?.takeIf { problems?.isEmpty() == true }
            if (args != null && call.name == FINISH) return end(args.flag("success")!!, args.text("summary")!!)
            if (turns >= policy.maxSteps) return end(false, "Stopped after ${policy.maxSteps} steps without reaching the goal.")
            turns++
            val result = when {
                problems == null ->
                    failed(call, ToolFailure.UNKNOWN_TOOL, "No tool named ${call.name}. Tools: ${AGENT_TOOLS.joinToString { it.name }}")
                args == null -> failed(call, ToolFailure.INVALID_ARGUMENTS, "The arguments for ${call.name} are not valid.", problems)
                else -> {
                    val step = attempt(turns, resolve(call, args, view), view.screen)
                    step.performed?.let { done += it }
                    view = device.screen().view()
                    ToolResult(call.id, "${step.told}\n\n${view.text}", step.performed == null, view.screen.screenshotJpegBase64)
                }
            }
            val skipped = response.message.toolCalls.drop(1).map {
                failed(it, ToolFailure.NOT_ALLOWED, "Skipped. Only the first action of a turn runs, because the screen changes after it.")
            }
            conversation = conversation + response.message + LlmMessage.ToolResults(listOf(result) + skipped)
        }
    }

    /**
     * Repeats a saved run without the assistant. It stops at the first step whose target is not on screen
     * or that the rules no longer allow, and leaves the app where it stopped.
     */
    suspend fun replay(macro: Macro): ReplayResult = cancellable {
        reported.tryEmit(AgentEvent.Started(macro.goal))
        fun stop(at: Int, reason: String): ReplayResult {
            reported.tryEmit(AgentEvent.Finished(false, reason))
            return ReplayResult.Stopped(at, reason)
        }
        if (device.screen().packageName != macro.packageName) return@cancellable stop(0, "A different app is open.")
        macro.steps.forEachIndexed { index, step ->
            val found = awaitTarget(step) ?: return@cancellable stop(index, "Its target is no longer on screen.")
            val (screen, action) = found
            val outcome = attempt(index + 1, Resolved.Action(action), screen)
            if (outcome.performed == null) return@cancellable stop(index, outcome.told)
        }
        reported.tryEmit(AgentEvent.Finished(true, "Replayed ${macro.name}."))
        ReplayResult.Completed(macro.steps.size)
    }

    private suspend fun awaitTarget(step: MacroStep): Pair<ScreenSnapshot, AgentAction>? {
        repeat(TARGET_CHECKS) { check ->
            if (check > 0) delay(TARGET_CHECK_MS)
            val screen = device.screen()
            step.on(screen)?.let { return screen to it }
        }
        return null
    }

    private suspend fun attempt(number: Int, resolved: Resolved, screen: ScreenSnapshot): Attempt {
        val action = when (resolved) {
            is Resolved.Action -> resolved.action
            is Resolved.Problem -> return Attempt(null, resolved.message)
        }
        val label = action.describe()
        fun report(outcome: StepOutcome, detail: String? = null) = reported.tryEmit(AgentEvent.Step(number, label, outcome, detail))
        when (val verdict = policy.judge(action, screen)) {
            is Verdict.Blocked -> {
                report(StepOutcome.BLOCKED, verdict.reason)
                return Attempt(null, "Blocked: ${verdict.reason} This rule cannot be overridden. Find another way or finish.")
            }
            is Verdict.NeedsConfirmation -> if (!confirm(verdict.question)) {
                report(StepOutcome.DECLINED)
                return Attempt(null, "The person at the TV said no to this step. Do not try it again.")
            }
            Verdict.Allowed -> {}
        }
        val carriedOut = when (action) {
            is AgentAction.Click -> device.click(action.target)
            is AgentAction.Type -> device.type(action.target, action.text, action.submit)
            is AgentAction.Scroll -> device.scroll(action.target, action.direction)
            AgentAction.Back -> device.back()
        }
        if (!carriedOut) {
            report(StepOutcome.FAILED)
            return Attempt(null, "The TV could not do that. The screen may have changed.")
        }
        report(StepOutcome.DONE)
        return Attempt(action.recorded(screen), "Done.")
    }

    private suspend fun <T> cancellable(block: suspend () -> T): T =
        try {
            block()
        } catch (e: CancellationException) {
            reported.tryEmit(AgentEvent.Cancelled)
            throw e
        }

    private class Attempt(val performed: MacroStep?, val told: String)

    private class Ending(val success: Boolean, val summary: String, val steps: List<MacroStep>)

    private companion object {
        const val TARGET_CHECKS = 8
        const val TARGET_CHECK_MS = 400L
    }
}

private sealed interface Resolved {
    class Action(val action: AgentAction) : Resolved
    class Problem(val message: String) : Resolved
}

internal class ScreenView(val screen: ScreenSnapshot, val nodes: List<LocatedNode>, val text: String)

internal fun ScreenSnapshot.view(): ScreenView {
    val worthShowing = located().filter { (_, node) ->
        node.clickable || node.editable || node.scrollable || node.checkable ||
            !node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank()
    }.toList()
    val shown = worthShowing.take(MAX_NODES_SHOWN)
    val lines = shown.mapIndexed { number, (_, node) ->
        buildString {
            append("[$number] ${node.className?.substringAfterLast('.') ?: "View"}")
            node.text?.takeIf { it.isNotBlank() }?.let { append(" \"${it.take(MAX_LABEL)}\"") }
            node.contentDescription?.takeIf { it.isNotBlank() }?.let { append(" desc=\"${it.take(MAX_LABEL)}\"") }
            node.viewId?.let { append(" id=${it.substringAfterLast('/')}") }
            if (node.clickable) append(" clickable")
            if (node.editable) append(" editable")
            if (node.scrollable) append(" scrollable")
            if (node.checkable) append(" checkable")
            append(" @${node.bounds.left},${node.bounds.top},${node.bounds.right},${node.bounds.bottom}")
        }
    }
    val hidden = worthShowing.size - shown.size
    val footer = if (hidden > 0) listOf("($hidden more elements are not listed. Scroll to bring others into view.)") else emptyList()
    return ScreenView(this, shown, (listOf("App: $packageName", "Screen:") + lines + footer).joinToString("\n"))
}

private fun resolve(call: ToolCall, args: JsonObject, view: ScreenView): Resolved {
    fun node(): LocatedNode? = args.whole("node")?.let { view.nodes.getOrNull(it) }
    val missing = Resolved.Problem("There is no element ${args.whole("node")} on this screen. Use a number from the list.")
    return when (call.name) {
        CLICK -> node()?.let { Resolved.Action(AgentAction.Click(view.screen.pressable(it))) } ?: missing
        TYPE_TEXT -> {
            val target = node() ?: return missing
            if (!target.node.editable) return Resolved.Problem("Element ${args.whole("node")} is not a text field.")
            Resolved.Action(AgentAction.Type(target, args.text("text")!!, args.flag("submit") ?: false))
        }
        SCROLL -> {
            val target = if (args.whole("node") == null) null else node() ?: return missing
            Resolved.Action(AgentAction.Scroll(target, Direction.valueOf(args.text("direction")!!.uppercase())))
        }
        else -> Resolved.Action(AgentAction.Back)
    }
}

/** The nearest clickable element at or above [target], which is what a press on it really lands on. */
private fun ScreenSnapshot.pressable(target: LocatedNode): LocatedNode {
    val lineage = target.path.indices.reversed().map { depth -> target.path.take(depth) }
        .map { path -> LocatedNode(path, path.fold(root) { node, index -> node.children[index] }) }
    return (listOf(target) + lineage).firstOrNull { it.node.clickable } ?: target
}

private fun AgentAction.describe(): String = when (this) {
    is AgentAction.Click -> "Press \"${target.node.displayName()}\""
    is AgentAction.Type -> "Type \"$text\" into \"${target.node.displayName()}\""
    is AgentAction.Scroll -> "Scroll ${direction.name.lowercase()}"
    AgentAction.Back -> "Go back"
}

private fun AgentAction.recorded(screen: ScreenSnapshot): MacroStep = when (this) {
    is AgentAction.Click -> MacroStep.Click(screen.selectorFor(target))
    is AgentAction.Type -> MacroStep.Type(screen.selectorFor(target), text, submit)
    is AgentAction.Scroll -> MacroStep.Scroll(target?.let { screen.selectorFor(it) }, direction)
    AgentAction.Back -> MacroStep.Back
}

private fun MacroStep.on(screen: ScreenSnapshot): AgentAction? = when (this) {
    is MacroStep.Click -> screen.find(target)?.let { AgentAction.Click(it) }
    is MacroStep.Type -> screen.find(target)?.takeIf { it.node.editable }?.let { AgentAction.Type(it, text, submit) }
    is MacroStep.Scroll -> when (target) {
        null -> AgentAction.Scroll(null, direction)
        else -> screen.find(target)?.let { AgentAction.Scroll(it, direction) }
    }
    MacroStep.Back -> AgentAction.Back
}

// A text field's text is whatever was typed last, so it cannot identify the field next time.
private fun UiNode.selector() = NodeSelector(viewId, text.takeUnless { editable }, contentDescription, className)

private fun ScreenSnapshot.selectorFor(target: LocatedNode): NodeSelector {
    val selector = target.node.selector()
    val twins = located().filter { it.node.selector() == selector }.map { it.path }.toList()
    return selector.copy(occurrence = maxOf(twins.indexOf(target.path), 0))
}

internal fun ScreenSnapshot.find(selector: NodeSelector): LocatedNode? {
    val bare = selector.copy(occurrence = 0)
    if (bare == NodeSelector()) return null
    return located().filter { it.node.selector() == bare }.elementAtOrNull(selector.occurrence)
}

private const val MAX_NODES_SHOWN = 300
private const val MAX_LABEL = 80
private const val CLICK = "click"
private const val TYPE_TEXT = "type_text"
private const val SCROLL = "scroll"
private const val GO_BACK = "go_back"
private const val FINISH = "finish"

private val AGENT_TOOLS = listOf(
    ToolSpec(
        CLICK,
        "Press one element of the current screen.",
        objectSchema("node") { integer("node", "The element's number in the latest screen list.", min = 0) },
    ),
    ToolSpec(
        TYPE_TEXT,
        "Replace the contents of a text field on the current screen.",
        objectSchema("node", "text") {
            integer("node", "The text field's number in the latest screen list.", min = 0)
            string("text", "The text to put in the field.")
            boolean("submit", "True to press enter afterwards, as when searching. Defaults to false.")
        },
    ),
    ToolSpec(
        SCROLL,
        "Scroll to bring more of the screen into view.",
        objectSchema("direction") {
            string("direction", "Which way to move through the content.", listOf("up", "down", "left", "right"))
            integer("node", "The scrollable element's number. Leave out to scroll the main list.", min = 0)
        },
    ),
    ToolSpec(GO_BACK, "Press the back button once.", objectSchema {}),
    ToolSpec(
        FINISH,
        "End the task. Call this as soon as the goal is reached, or when it cannot be reached.",
        objectSchema("success", "summary") {
            boolean("success", "True only if the goal was reached.")
            string("summary", "One sentence for the person watching, saying what happened.")
        },
    ),
)

private val AGENT_PROMPT = """
    You are operating an app on a TV for someone who asked for something by voice. You see the app the way a screen reader does, sometimes with a screenshot, and you act by pressing, typing, scrolling and going back.

    Each screen arrives as a numbered list of elements with their text, description, id, what they accept, and their bounds as left, top, right, bottom. Refer to elements by number. The numbers belong to the latest list only, because every action changes the screen and you are sent a fresh list afterwards.

    Take one action per turn, look at the new screen, then decide the next. When the goal is reached, call finish with success true. If the goal cannot be reached, call finish with success false and say why. The person is watching each step on the TV, so take the shortest route.

    The TV enforces some limits itself and tells you when a step is blocked. It never presses anything that buys, rents, subscribes or pays. It changes only a short list of playback settings. It asks the person before signing out or deleting anything. When a step is blocked, look for another route to the goal, and if there is none, finish and explain.
""".trimIndent()
