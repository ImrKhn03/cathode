package io.github.imrkhn03.cathode.voice

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AgentRunnerTest {
    private val app = "com.example.sports"

    private fun button(text: String, id: String? = null) =
        UiNode(text = text, viewId = id?.let { "$app:id/$it" }, className = "android.widget.Button", clickable = true)

    private fun field(id: String) =
        UiNode(viewId = "$app:id/$id", contentDescription = "Search", className = "android.widget.EditText", clickable = true, editable = true)

    private fun label(text: String) = UiNode(text = text, className = "android.widget.TextView")

    private fun screen(vararg nodes: UiNode, packageName: String = app, screenshot: String? = null) =
        ScreenSnapshot(packageName, UiNode(className = "android.widget.FrameLayout", children = nodes.toList()), screenshot)

    private val home = screen(button("Search", "open_search"), button("Sign out", "sign_out"), button("Buy pass", "buy_pass"), screenshot = "SHOT")
    private val search = screen(field("query"), button("Cancel", "cancel"))
    private val results = screen(button("India v Australia highlights", "result"), button("Full match replay", "result"))
    private val player = screen(label("Now playing: India v Australia highlights"))

    private class FakeDevice(vararg screens: ScreenSnapshot) : AgentDevice {
        private val screens = screens.toList()
        private var at = 0
        val actions = mutableListOf<String>()
        var refuses = false

        private fun act(action: String): Boolean {
            if (refuses) return false
            actions += action
            at = minOf(at + 1, screens.lastIndex)
            return true
        }

        override suspend fun screen() = screens[at]
        override suspend fun click(target: LocatedNode) = act("click ${target.node.displayName()}")
        override suspend fun type(target: LocatedNode, text: String, submit: Boolean) = act("type $text submit=$submit")
        override suspend fun scroll(target: LocatedNode?, direction: Direction) = act("scroll $direction")
        override suspend fun back() = act("back")
    }

    private val findHighlights = arrayOf(
        asks(call("click", """{"node":0}""")),
        asks(call("type_text", """{"node":0,"text":"yesterday's highlights","submit":true}""")),
        asks(call("click", """{"node":0}""")),
        asks(call("finish", """{"success":true,"summary":"The highlights are playing."}""")),
    )

    private val highlightSteps = listOf(
        MacroStep.Click(NodeSelector("$app:id/open_search", "Search", null, "android.widget.Button")),
        MacroStep.Type(NodeSelector("$app:id/query", null, "Search", "android.widget.EditText"), "yesterday's highlights", submit = true),
        MacroStep.Click(NodeSelector("$app:id/result", "India v Australia highlights", null, "android.widget.Button")),
    )

    private val confirmations = mutableListOf<String>()
    private var agree = false

    private fun runner(device: AgentDevice, llm: LlmProvider?, policy: AgentPolicy = AgentPolicy()) =
        AgentRunner(device, { llm }, { question -> confirmations += question; agree }, policy)

    private fun TestScope.eventsOf(runner: AgentRunner): List<AgentEvent> {
        val seen = mutableListOf<AgentEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { runner.events.toList(seen) }
        return seen
    }

    @Test
    fun `the agent works through an app step by step and reports each step`() = runTest {
        val device = FakeDevice(home, search, results, player)
        val runner = runner(device, ScriptedLlm(*findHighlights))
        val events = eventsOf(runner)

        val run = runner.run("find yesterday's match highlights and play them")

        assertEquals(
            listOf("click Search", "type yesterday's highlights submit=true", "click India v Australia highlights"),
            device.actions,
        )
        assertTrue(run.succeeded)
        assertEquals("The highlights are playing.", run.summary)
        assertEquals(
            listOf(
                AgentEvent.Started("find yesterday's match highlights and play them"),
                AgentEvent.Step(1, "Press \"Search\"", StepOutcome.DONE),
                AgentEvent.Step(2, "Type \"yesterday's highlights\" into \"Search\"", StepOutcome.DONE),
                AgentEvent.Step(3, "Press \"India v Australia highlights\"", StepOutcome.DONE),
                AgentEvent.Finished(true, "The highlights are playing."),
            ),
            events,
        )
    }

    @Test
    fun `the assistant sees the goal, the numbered screen and the screenshot, then each new screen`() = runTest {
        val llm = ScriptedLlm(*findHighlights)
        runner(FakeDevice(home, search, results, player), llm).run("play the highlights")

        val first = llm.requests.first().messages.single() as LlmMessage.User
        assertEquals("SHOT", first.jpegBase64)
        assertEquals(
            """
            Goal: play the highlights

            App: com.example.sports
            Screen:
            [0] Button "Search" id=open_search clickable @0,0,0,0
            [1] Button "Sign out" id=sign_out clickable @0,0,0,0
            [2] Button "Buy pass" id=buy_pass clickable @0,0,0,0
            """.trimIndent(),
            first.text,
        )
        assertEquals(listOf("click", "type_text", "scroll", "go_back", "finish"), llm.requests.first().tools.map { it.name })
        val afterClick = (llm.requests[1].messages.last() as LlmMessage.ToolResults).results.single()
        assertFalse(afterClick.isError)
        assertTrue(afterClick.content.contains("[0] EditText desc=\"Search\" id=query clickable editable"))
        assertEquals(llm.requests[0].messages, llm.requests[1].messages.take(1))
    }

    @Test
    fun `a purchase button is never pressed, whatever the assistant asks for`() = runTest {
        val device = FakeDevice(home)
        val llm = ScriptedLlm(
            asks(call("click", """{"node":2}""")),
            asks(call("click", """{"node":2}""")),
            asks(call("finish", """{"success":false,"summary":"A pass has to be bought first."}""")),
        )
        val runner = runner(device, llm)
        val events = eventsOf(runner)

        val run = runner.run("buy the season pass")

        assertTrue(device.actions.isEmpty())
        assertEquals(2, events.count { it is AgentEvent.Step && it.outcome == StepOutcome.BLOCKED })
        val told = (llm.requests[1].messages.last() as LlmMessage.ToolResults).results.single()
        assertTrue(told.isError)
        assertTrue(told.content.startsWith("Blocked:"))
        assertFalse(run.succeeded)
        assertNull(run.toMacro("pass"))
    }

    @Test
    fun `aiming at a harmless label inside a purchase tile does not get round the rule`() = runTest {
        val tile = UiNode(
            viewId = "$app:id/tile",
            className = "android.widget.LinearLayout",
            clickable = true,
            children = listOf(label("Season pass"), label("₹499")),
        )
        val device = FakeDevice(screen(tile))
        val llm = ScriptedLlm(asks(call("click", """{"node":1}""")), asks(call("finish", """{"success":false,"summary":"Blocked."}""")))
        val runner = runner(device, llm)
        val events = eventsOf(runner)

        runner.run("open the season pass")

        assertTrue(device.actions.isEmpty())
        assertEquals(StepOutcome.BLOCKED, events.filterIsInstance<AgentEvent.Step>().single().outcome)
    }

    @Test
    fun `claiming success does not make a blocked step part of a macro`() = runTest {
        val device = FakeDevice(home, search)
        val llm = ScriptedLlm(
            asks(call("click", """{"node":2}""")),
            asks(call("click", """{"node":0}""")),
            asks(call("finish", """{"success":true,"summary":"Bought it."}""")),
        )
        val run = runner(device, llm).run("buy the season pass")
        assertEquals(listOf("click Search"), device.actions)
        assertEquals(listOf(highlightSteps[0]), run.toMacro("pass")?.steps)
    }

    @Test
    fun `signing out waits for the person, and a no stops it`() = runTest {
        val device = FakeDevice(home)
        val llm = ScriptedLlm(asks(call("click", """{"node":1}""")), asks(call("finish", """{"success":false,"summary":"Not signed out."}""")))
        val runner = runner(device, llm)
        val events = eventsOf(runner)

        runner.run("sign me out")

        assertEquals(1, confirmations.size)
        assertTrue(confirmations.single().contains("Sign out"))
        assertTrue(device.actions.isEmpty())
        assertEquals(StepOutcome.DECLINED, events.filterIsInstance<AgentEvent.Step>().single().outcome)
        assertTrue((llm.requests[1].messages.last() as LlmMessage.ToolResults).results.single().isError)
    }

    @Test
    fun `signing out goes ahead once the person agrees`() = runTest {
        agree = true
        val device = FakeDevice(home, player)
        val llm = ScriptedLlm(asks(call("click", """{"node":1}""")), asks(call("finish", """{"success":true,"summary":"Signed out."}""")))
        runner(device, llm).run("sign me out")
        assertEquals(listOf("click Sign out"), device.actions)
        assertEquals(1, confirmations.size)
    }

    @Test
    fun `settings outside the allow-list are left alone`() = runTest {
        val settings = screen(button("Developer options"), button("Subtitles"), packageName = "com.android.settings")
        val device = FakeDevice(settings)
        val llm = ScriptedLlm(
            asks(call("click", """{"node":0}""")),
            asks(call("click", """{"node":1}""")),
            asks(call("finish", """{"success":true,"summary":"Done."}""")),
        )
        runner(device, llm).run("turn on developer options")
        assertEquals(listOf("click Subtitles"), device.actions)
    }

    @Test
    fun `the run stops at the step limit however long the assistant would go on`() = runTest {
        val device = FakeDevice(home)
        val llm = ScriptedLlm().apply { onceScriptEnds = asks(call("click", """{"node":0}""")) }
        val run = runner(device, llm, AgentPolicy(maxSteps = 4)).run("press search forever")

        assertEquals(4, device.actions.size)
        assertEquals(5, llm.requests.size)
        assertFalse(run.succeeded)
        assertNull(run.toMacro("loop"))
    }

    @Test
    fun `calls that never make sense use up the same step limit`() = runTest {
        val device = FakeDevice(home)
        val llm = ScriptedLlm().apply { onceScriptEnds = asks(call("click", """{"node":"the search button"}""")) }
        val run = runner(device, llm, AgentPolicy(maxSteps = 3)).run("search")
        assertEquals(4, llm.requests.size)
        assertTrue(device.actions.isEmpty())
        assertFalse(run.succeeded)
    }

    @Test
    fun `cancelling stops before the next action and says so`() = runTest {
        val device = FakeDevice(home, search, results, player)
        val llm = ScriptedLlm(*findHighlights).apply {
            gate = CompletableDeferred()
            gateFromRequest = 2
        }
        val runner = runner(device, llm)
        val events = eventsOf(runner)

        val job = launch { runner.run("play the highlights") }
        runCurrent()
        job.cancelAndJoin()
        llm.gate!!.complete(Unit)
        runCurrent()

        assertEquals(listOf("click Search"), device.actions)
        assertEquals(AgentEvent.Cancelled, events.last())
    }

    @Test
    fun `cancelling while the assistant is thinking leaves the app untouched`() = runTest {
        val device = FakeDevice(home, search)
        val llm = ScriptedLlm(*findHighlights).apply { gate = CompletableDeferred() }
        val runner = runner(device, llm)
        val events = eventsOf(runner)

        val job = launch { runner.run("play the highlights") }
        runCurrent()
        job.cancelAndJoin()
        llm.gate!!.complete(Unit)
        runCurrent()

        assertTrue(device.actions.isEmpty())
        assertEquals(listOf(AgentEvent.Started("play the highlights"), AgentEvent.Cancelled), events)
    }

    @Test
    fun `only the first action of a turn runs`() = runTest {
        val device = FakeDevice(home, search)
        val llm = ScriptedLlm(
            asks(call("click", """{"node":0}""", id = "a"), call("click", """{"node":1}""", id = "b")),
            asks(call("finish", """{"success":true,"summary":"Search is open."}""")),
        )
        runner(device, llm).run("open search")

        assertEquals(listOf("click Search"), device.actions)
        val results = (llm.requests[1].messages.last() as LlmMessage.ToolResults).results
        assertEquals(listOf("a" to false, "b" to true), results.map { it.callId to it.isError })
        assertTrue(confirmations.isEmpty())
    }

    @Test
    fun `an element number that is not on screen does nothing`() = runTest {
        val device = FakeDevice(home)
        val llm = ScriptedLlm(asks(call("click", """{"node":40}""")), asks(call("finish", """{"success":false,"summary":"Lost."}""")))
        runner(device, llm).run("press something")
        assertTrue(device.actions.isEmpty())
        assertTrue((llm.requests[1].messages.last() as LlmMessage.ToolResults).results.single().isError)
    }

    @Test
    fun `an action the device could not carry out is reported and not recorded`() = runTest {
        val device = FakeDevice(home).apply { refuses = true }
        val llm = ScriptedLlm(asks(call("click", """{"node":0}""")), asks(call("finish", """{"success":true,"summary":"Done."}""")))
        val runner = runner(device, llm)
        val events = eventsOf(runner)
        val run = runner.run("open search")
        assertEquals(StepOutcome.FAILED, events.filterIsInstance<AgentEvent.Step>().single().outcome)
        assertTrue(run.steps.isEmpty())
    }

    @Test
    fun `without an assistant or after a refusal the run ends unsuccessfully`() = runTest {
        assertFalse(runner(FakeDevice(home), null).run("anything").succeeded)
        val refused = ScriptedLlm(LlmResponse(LlmMessage.Assistant(""), StopReason.REFUSAL))
        assertFalse(runner(FakeDevice(home), refused).run("anything").succeeded)
        val silent = ScriptedLlm(says("I think it is done."))
        val run = runner(FakeDevice(home), silent).run("anything")
        assertFalse(run.succeeded)
        assertEquals("I think it is done.", run.summary)
    }

    @Test
    fun `a successful run becomes a macro of its resolved steps that survives serialisation`() = runTest {
        val run = runner(FakeDevice(home, search, results, player), ScriptedLlm(*findHighlights)).run("play the highlights")
        val macro = run.toMacro("Highlights")
        assertEquals(Macro("Highlights", "play the highlights", app, highlightSteps), macro)
        assertEquals(macro, Json.decodeFromString(Macro.serializer(), Json.encodeToString(Macro.serializer(), macro!!)))
    }

    @Test
    fun `a macro replays without the assistant`() = runTest {
        val device = FakeDevice(home, search, results, player)
        val runner = runner(device, null)
        val events = eventsOf(runner)

        val result = runner.replay(Macro("Highlights", "play the highlights", app, highlightSteps))

        assertEquals(ReplayResult.Completed(3), result)
        assertEquals(
            listOf("click Search", "type yesterday's highlights submit=true", "click India v Australia highlights"),
            device.actions,
        )
        assertEquals(3, events.count { it is AgentEvent.Step && it.outcome == StepOutcome.DONE })
        assertEquals(AgentEvent.Finished(true, "Replayed Highlights."), events.last())
    }

    @Test
    fun `replay stops when a step's target is no longer on screen`() = runTest {
        val changed = screen(button("Cricket World Cup final", "result"))
        val device = FakeDevice(home, search, changed, player)

        val result = runner(device, null).replay(Macro("Highlights", "play the highlights", app, highlightSteps))

        assertEquals(ReplayResult.Stopped(atStep = 2, reason = "Its target is no longer on screen."), result)
        assertEquals(listOf("click Search", "type yesterday's highlights submit=true"), device.actions)
    }

    @Test
    fun `replay picks the same one of several identical elements`() = runTest {
        val twins = screen(button("Play", "play"), button("Play", "play"))
        val device = FakeDevice(twins, player)
        val llm = ScriptedLlm(asks(call("click", """{"node":1}""")), asks(call("finish", """{"success":true,"summary":"Playing."}""")))
        val macro = runner(device, llm).run("play the second one").toMacro("Second")
        assertEquals(1, (macro?.steps?.single() as MacroStep.Click).target.occurrence)

        val oneLeft = screen(button("Play", "play"))
        assertEquals(ReplayResult.Stopped(0, "Its target is no longer on screen."), runner(FakeDevice(oneLeft), null).replay(macro!!))
    }

    @Test
    fun `replay refuses to start in a different app`() = runTest {
        val device = FakeDevice(screen(button("Search", "open_search"), packageName = "com.other.app"))
        val result = runner(device, null).replay(Macro("Highlights", "play the highlights", app, highlightSteps))
        assertEquals(ReplayResult.Stopped(0, "A different app is open."), result)
        assertTrue(device.actions.isEmpty())
    }

    @Test
    fun `the rules hold during replay when a remembered button has become a purchase`() = runTest {
        val macro = Macro("Watch", "watch", app, listOf(MacroStep.Click(NodeSelector(viewId = "$app:id/cta", className = "android.widget.Button"))))
        val paywalled = screen(UiNode(viewId = "$app:id/cta", className = "android.widget.Button", clickable = true, children = listOf(label("Subscribe ₹99"))))
        val device = FakeDevice(paywalled)

        val result = runner(device, null).replay(macro)

        assertTrue(result is ReplayResult.Stopped)
        assertTrue((result as ReplayResult.Stopped).reason.startsWith("Blocked:"))
        assertTrue(device.actions.isEmpty())
    }

    @Test
    fun `replay asks before a remembered sign-out and stops on a no`() = runTest {
        val macro = Macro("Out", "sign out", app, listOf(MacroStep.Click(NodeSelector("$app:id/sign_out", "Sign out", null, "android.widget.Button"))))
        val device = FakeDevice(home)
        val result = runner(device, null).replay(macro)
        assertTrue(result is ReplayResult.Stopped)
        assertEquals(1, confirmations.size)
        assertTrue(device.actions.isEmpty())
    }

    @Test
    fun `a selector with nothing to go on matches nothing`() {
        assertNull(home.find(NodeSelector()))
        assertNotNull(home.find(NodeSelector(viewId = "$app:id/open_search", text = "Search", className = "android.widget.Button")))
    }
}
