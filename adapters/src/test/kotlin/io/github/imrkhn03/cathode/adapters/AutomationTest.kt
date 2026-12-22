package io.github.imrkhn03.cathode.adapters

import io.github.imrkhn03.cathode.protocol.RemoteKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationTest {
    private val pkg = "com.example.films"
    private val skipIntro = pressRule("skip-intro", "Skip Intro", AutoPress.SKIP_INTRO, cooldownMs = 5_000)
    private val nextEpisode = pressRule("next-episode", "Next Episode", AutoPress.NEXT_EPISODE).copy(enabledByDefault = false)
    private val stillWatching = SelectorRule(
        id = "still-watching",
        kind = AutoPress.STILL_WATCHING,
        press = listOf(NodeMatch(text = "Continue Watching")),
        whenVisible = listOf(NodeMatch(textContains = "still watching")),
    )
    private val chooser = ProfilePick(screen = listOf(NodeMatch(textContains = "Who's watching")), name = "Imran", cooldownMs = 10_000)

    private val adapter = AppAdapter(
        packageName = pkg,
        name = "Films",
        alternativePackages = listOf("com.example.films.tv"),
        selectors = Selectors(rules = listOf(skipIntro, nextEpisode, stillWatching), profile = chooser),
    )

    private val skipButton = node(text = "Skip Intro", clickable = true)
    private val introScreen = UiSnapshot(pkg, screen(node(text = "Episode 4"), skipButton))

    private fun run(
        snapshot: UiSnapshot,
        settings: AutomationSettings = AutomationSettings(),
        state: AutomationState = AutomationState(),
        nowMs: Long = 0,
        adapter: AppAdapter = this.adapter,
    ): AutomationStep = automate(snapshot, adapter, settings, state, nowMs)

    @Test
    fun `a skip intro button on screen is pressed`() {
        val step = run(introScreen)
        assertEquals(listOf(AutoAction.Click("skip-intro", AutoPress.SKIP_INTRO, NodeRef(listOf(1), skipButton))), step.actions)
    }

    @Test
    fun `a screen with nothing to press yields no action and leaves the state alone`() {
        val state = AutomationState(mapOf("x" to 1L))
        val step = run(UiSnapshot(pkg, screen(node(text = "Episode 4"), node(text = "Pause", clickable = true))), state = state)
        assertTrue(step.actions.isEmpty())
        assertEquals(state, step.state)
    }

    @Test
    fun `text is matched without regard to case or spacing`() {
        val step = run(UiSnapshot(pkg, screen(node(text = "  SKIP   intro ", clickable = true))))
        assertEquals(1, step.actions.size)
    }

    @Test
    fun `a longer label that merely contains the words is not pressed`() {
        val step = run(UiSnapshot(pkg, screen(node(text = "Skip Intro settings", clickable = true))))
        assertTrue(step.actions.isEmpty())
    }

    @Test
    fun `a label inside a clickable container presses the container`() {
        val container = node(clickable = true, children = listOf(node(className = "Icon"), node(text = "Skip Intro")))
        val step = run(UiSnapshot(pkg, screen(node(text = "Episode 4"), container)))
        assertEquals(NodeRef(listOf(1), container), step.actions.single().target)
    }

    @Test
    fun `the nearest clickable ancestor is the one pressed`() {
        val inner = node(clickable = true, children = listOf(node(text = "Skip Intro")))
        val outer = node(clickable = true, bounds = SCREEN, children = listOf(inner))
        val step = run(UiSnapshot(pkg, outer))
        assertEquals(NodeRef(listOf(0), inner), step.actions.single().target)
    }

    @Test
    fun `words that nothing clickable holds are a heading and are left alone`() {
        val step = run(UiSnapshot(pkg, screen(node(text = "Skip Intro"))))
        assertTrue(step.actions.isEmpty())
    }

    @Test
    fun `a button with no size on screen is not pressed`() {
        val step = run(UiSnapshot(pkg, screen(node(text = "Skip Intro", clickable = true, bounds = Bounds(10, 10, 10, 40)))))
        assertTrue(step.actions.isEmpty())
    }

    @Test
    fun `a selector can match by view id, content description or class as well`() {
        val rules = listOf(
            SelectorRule("by-id", AutoPress.CUSTOM, listOf(NodeMatch(viewId = "com.example.films:id/skip"))),
            SelectorRule("by-description", AutoPress.CUSTOM, listOf(NodeMatch(contentDescription = "Skip recap"))),
            SelectorRule("by-class", AutoPress.CUSTOM, listOf(NodeMatch(text = "OK", className = "android.widget.Button"))),
        )
        val tree = screen(
            node(viewId = "com.example.films:id/skip", clickable = true, bounds = Bounds(0, 0, 10, 10)),
            node(contentDescription = "skip RECAP", clickable = true, bounds = Bounds(20, 0, 30, 10)),
            node(text = "OK", className = "android.widget.TextView", clickable = true, bounds = Bounds(40, 0, 50, 10)),
            node(text = "OK", className = "android.widget.Button", clickable = true, bounds = Bounds(60, 0, 70, 10)),
        )
        val step = run(UiSnapshot(pkg, tree), adapter = adapter.copy(selectors = Selectors(rules)))
        assertEquals(listOf(listOf(0), listOf(1), listOf(3)), step.actions.map { it.target.path })
    }

    @Test
    fun `earlier selectors in a rule are preferred over later ones`() {
        val rule = SelectorRule("skip", AutoPress.SKIP_INTRO, listOf(NodeMatch(viewId = "id/skip"), NodeMatch(text = "Skip")))
        val tree = screen(node(text = "Skip", clickable = true, bounds = Bounds(0, 0, 10, 10)), node(viewId = "id/skip", clickable = true))
        val step = run(UiSnapshot(pkg, tree), adapter = adapter.copy(selectors = Selectors(listOf(rule))))
        assertEquals(listOf(1), step.actions.single().target.path)
    }

    @Test
    fun `a rule that just fired stays quiet for its cooldown even though the button is still there`() {
        val first = run(introScreen, nowMs = 1_000)
        assertEquals(1, first.actions.size)
        assertTrue(run(introScreen, state = first.state, nowMs = 1_001).actions.isEmpty())
        assertTrue(run(introScreen, state = first.state, nowMs = 5_999).actions.isEmpty())
    }

    @Test
    fun `a rule fires again once its cooldown has passed`() {
        val first = run(introScreen, nowMs = 1_000)
        val later = run(introScreen, state = first.state, nowMs = 6_000)
        assertEquals(1, later.actions.size)
        assertTrue(run(introScreen, state = later.state, nowMs = 10_999).actions.isEmpty())
    }

    @Test
    fun `screens fed in a tight loop produce one press, not one per screen`() {
        var state = AutomationState()
        var presses = 0
        for (nowMs in 0L until 4_000L step 100) {
            val step = run(introScreen, state = state, nowMs = nowMs)
            presses += step.actions.size
            state = step.state
        }
        assertEquals(1, presses)
    }

    @Test
    fun `one rule cooling down does not silence another`() {
        val two = adapter.copy(selectors = Selectors(listOf(skipIntro, pressRule("skip-recap", "Skip Recap", AutoPress.SKIP_RECAP))))
        val first = run(introScreen, adapter = two, nowMs = 0)
        val recap = UiSnapshot(pkg, screen(node(text = "Skip Recap", clickable = true)))
        assertEquals(listOf("skip-recap"), run(recap, adapter = two, state = first.state, nowMs = 10).actions.map { (it as AutoAction.Click).ruleId })
    }

    @Test
    fun `cooldowns are kept per app`() {
        val other = adapter.copy(packageName = "com.example.series", alternativePackages = emptyList())
        val first = run(introScreen, nowMs = 0)
        val step = run(UiSnapshot("com.example.series", introScreen.root), adapter = other, state = first.state, nowMs = 10)
        assertEquals(1, step.actions.size)
    }

    @Test
    fun `a rule the user switched off is never pressed`() {
        val step = run(introScreen, settings = AutomationSettings(ruleToggles = mapOf("skip-intro" to false)))
        assertTrue(step.actions.isEmpty())
    }

    @Test
    fun `a rule that ships switched off fires only after the user turns it on`() {
        val credits = UiSnapshot(pkg, screen(node(text = "Next Episode", clickable = true)))
        assertTrue(run(credits).actions.isEmpty())
        val step = run(credits, settings = AutomationSettings(ruleToggles = mapOf("next-episode" to true)))
        assertEquals(AutoPress.NEXT_EPISODE, (step.actions.single() as AutoAction.Click).kind)
    }

    @Test
    fun `a guarded rule presses only while its prompt is showing`() {
        val homeRow = UiSnapshot(pkg, screen(node(text = "Continue Watching", clickable = true)))
        val prompt = UiSnapshot(pkg, screen(node(text = "Are you still watching?"), node(text = "Continue Watching", clickable = true)))
        assertTrue(run(homeRow).actions.isEmpty())
        assertEquals("still-watching", (run(prompt).actions.single() as AutoAction.Click).ruleId)
    }

    @Test
    fun `two rules that land on the same button press it once`() {
        val twins = Selectors(listOf(skipIntro, skipIntro.copy(id = "skip-intro-again")))
        val step = run(introScreen, adapter = adapter.copy(selectors = twins))
        assertEquals(1, step.actions.size)
    }

    @Test
    fun `the tv build of the app is handled by the same adapter`() {
        assertEquals(1, run(UiSnapshot("com.example.films.tv", introScreen.root)).actions.size)
    }

    @Test
    fun `another app's screen is left alone`() {
        assertTrue(run(UiSnapshot("com.example.other", introScreen.root)).actions.isEmpty())
    }

    private val imranTile = node(clickable = true, bounds = Bounds(400, 400, 700, 700), children = listOf(node(text = "Imran", bounds = Bounds(420, 640, 680, 690))))
    private val profileScreen = UiSnapshot(
        pkg,
        screen(
            node(text = "Who\u2019s Watching?"),
            imranTile,
            node(text = "Kids", clickable = true, bounds = Bounds(800, 400, 1100, 700)),
        ),
    )

    @Test
    fun `the named profile is picked on the profile chooser`() {
        val step = run(profileScreen)
        assertEquals(listOf(AutoAction.PickProfile("Imran", NodeRef(listOf(1), imranTile))), step.actions)
    }

    @Test
    fun `the user's own profile choice replaces the adapter's`() {
        val step = run(profileScreen, settings = AutomationSettings(profileName = "kids"))
        assertEquals("kids", (step.actions.single() as AutoAction.PickProfile).profile)
        assertEquals(listOf(2), step.actions.single().target.path)
    }

    @Test
    fun `no profile is picked when none is named`() {
        val unnamed = adapter.copy(selectors = adapter.selectors.copy(profile = chooser.copy(name = null)))
        assertTrue(run(profileScreen, adapter = unnamed).actions.isEmpty())
    }

    @Test
    fun `a profile name seen away from the chooser is not pressed`() {
        val settingsPage = UiSnapshot(pkg, screen(node(text = "Account"), imranTile))
        assertTrue(run(settingsPage).actions.isEmpty())
    }

    @Test
    fun `a chooser without the named profile is left for the viewer`() {
        val step = run(profileScreen, settings = AutomationSettings(profileName = "Grandma"))
        assertTrue(step.actions.isEmpty())
    }

    @Test
    fun `the profile pick has a cooldown and can be switched off`() {
        val first = run(profileScreen, nowMs = 0)
        assertTrue(run(profileScreen, state = first.state, nowMs = 9_999).actions.isEmpty())
        assertEquals(1, run(profileScreen, state = first.state, nowMs = 10_000).actions.size)
        assertTrue(run(profileScreen, settings = AutomationSettings(ruleToggles = mapOf(PROFILE_RULE_ID to false))).actions.isEmpty())
    }

    @Test
    fun `a key with no remap passes through`() {
        assertEquals(KeyResolution.PassThrough, resolveKey(RemoteKey.DPAD_DOWN, adapter))
        assertEquals(KeyResolution.PassThrough, resolveKey(RemoteKey.DPAD_DOWN, null))
    }

    @Test
    fun `a remapped key becomes its swipe or long press`() {
        val remapped = adapter.copy(
            keyRemaps = listOf(
                KeyRemap(RemoteKey.DPAD_LEFT, Gesture.Swipe(SwipeDirection.RIGHT)),
                KeyRemap(RemoteKey.DPAD_RIGHT, Gesture.Swipe(SwipeDirection.LEFT)),
                KeyRemap(RemoteKey.CHANNEL_UP, Gesture.Swipe(SwipeDirection.DOWN)),
                KeyRemap(RemoteKey.CHANNEL_DOWN, Gesture.Swipe(SwipeDirection.UP)),
                KeyRemap(RemoteKey.MENU, Gesture.LongPress),
            ),
        )
        assertEquals(KeyResolution.Perform(Gesture.Swipe(SwipeDirection.RIGHT)), resolveKey(RemoteKey.DPAD_LEFT, remapped))
        assertEquals(KeyResolution.Perform(Gesture.Swipe(SwipeDirection.LEFT)), resolveKey(RemoteKey.DPAD_RIGHT, remapped))
        assertEquals(KeyResolution.Perform(Gesture.Swipe(SwipeDirection.DOWN)), resolveKey(RemoteKey.CHANNEL_UP, remapped))
        assertEquals(KeyResolution.Perform(Gesture.Swipe(SwipeDirection.UP)), resolveKey(RemoteKey.CHANNEL_DOWN, remapped))
        assertEquals(KeyResolution.Perform(Gesture.LongPress), resolveKey(RemoteKey.MENU, remapped))
        assertEquals(KeyResolution.PassThrough, resolveKey(RemoteKey.OK, remapped))
    }

    @Test
    fun `in a vertical feed down brings the next item and up the previous one`() {
        val feed = adapter.copy(display = DisplayPrefs(verticalFeed = true))
        assertEquals(KeyResolution.Perform(Gesture.Swipe(SwipeDirection.UP)), resolveKey(RemoteKey.DPAD_DOWN, feed))
        assertEquals(KeyResolution.Perform(Gesture.Swipe(SwipeDirection.DOWN)), resolveKey(RemoteKey.DPAD_UP, feed))
        assertEquals(KeyResolution.PassThrough, resolveKey(RemoteKey.DPAD_LEFT, feed))
        assertEquals(KeyResolution.PassThrough, resolveKey(RemoteKey.OK, feed))
    }

    @Test
    fun `an explicit remap wins over the vertical feed default`() {
        val feed = adapter.copy(
            display = DisplayPrefs(verticalFeed = true),
            keyRemaps = listOf(KeyRemap(RemoteKey.DPAD_DOWN, Gesture.LongPress)),
        )
        assertEquals(KeyResolution.Perform(Gesture.LongPress), resolveKey(RemoteKey.DPAD_DOWN, feed))
    }
}
