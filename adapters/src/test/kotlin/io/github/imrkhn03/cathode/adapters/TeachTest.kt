package io.github.imrkhn03.cathode.adapters

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeachTest {
    private val builtIn = AdapterLoader.builtIn()
    private val netflix = "com.netflix.mediaclient"

    private fun tap(
        text: String? = null,
        contentDescription: String? = null,
        viewId: String? = null,
        packageName: String = "com.example.films",
    ): RecordedTap = RecordedTap(packageName, node(text = text, contentDescription = contentDescription, viewId = viewId, className = "android.widget.Button", clickable = true))

    @Test
    fun `a view id is preferred over the description and the text`() {
        val rule = proposeRule(tap("Skip", "Skip the intro", "com.example.films:id/skip_button"), builtIn)
        assertEquals(listOf(NodeMatch(viewId = "com.example.films:id/skip_button")), rule?.press)
    }

    @Test
    fun `without a view id the content description is used`() {
        val rule = proposeRule(tap("Skip", "Skip the intro"), builtIn)
        assertEquals(listOf(NodeMatch(contentDescription = "Skip the intro")), rule?.press)
    }

    @Test
    fun `with only text the text is used`() {
        val rule = proposeRule(tap("Watch Credits"), builtIn)
        assertEquals(listOf(NodeMatch(text = "Watch Credits")), rule?.press)
    }

    @Test
    fun `blank attributes do not count`() {
        val rule = proposeRule(tap("Watch Credits", " ", ""), builtIn)
        assertEquals(listOf(NodeMatch(text = "Watch Credits")), rule?.press)
    }

    @Test
    fun `a node with nothing to recognise it by gives no rule`() {
        assertNull(proposeRule(tap(), builtIn))
        assertNull(proposeRule(tap(" ", "", " "), builtIn))
    }

    @Test
    fun `the rule is named after what the viewer saw`() {
        assertEquals("Watch Credits", proposeRule(tap("Watch Credits", viewId = "com.example.films:id/btn_7"), builtIn)?.label)
        assertEquals("Dismiss", proposeRule(tap(contentDescription = "Dismiss"), builtIn)?.label)
        assertNull(proposeRule(tap(viewId = "com.example.films:id/btn_7"), builtIn)?.label)
    }

    @Test
    fun `the kind of press is read from the words on the button`() {
        assertEquals(AutoPress.SKIP_INTRO, proposeRule(tap("Skip Intro"), builtIn)?.kind)
        assertEquals(AutoPress.SKIP_RECAP, proposeRule(tap(contentDescription = "Skip recap"), builtIn)?.kind)
        assertEquals(AutoPress.NEXT_EPISODE, proposeRule(tap(viewId = "com.example.films:id/next_episode"), builtIn)?.kind)
        assertEquals(AutoPress.STILL_WATCHING, proposeRule(tap("Yes, I'm still watching"), builtIn)?.kind)
        assertEquals(AutoPress.CUSTOM, proposeRule(tap("Watch Credits"), builtIn)?.kind)
    }

    @Test
    fun `a proposed rule passes the same checks as a hand-written one`() {
        val rule = checkNotNull(proposeRule(tap("Watch Credits"), builtIn))
        assertTrue(rule.cooldownMs >= MIN_COOLDOWN_MS)
        assertTrue(rule.enabledByDefault)
        AdapterLoader.parse(withTaughtRule(null, builtIn, "com.example.films", rule))
    }

    @Test
    fun `a taught rule never takes the id of a rule the app already has`() {
        val first = checkNotNull(proposeRule(tap("Watch Credits", packageName = netflix), builtIn))
        val taught = AdapterLoader.load(listOf(OverrideSource("user", withTaughtRule(null, builtIn, netflix, first)))).catalogue
        val second = checkNotNull(proposeRule(tap("Watch Credits", packageName = netflix), taught))
        assertNotEquals(first.id, second.id)
        assertTrue(first.id !in checkNotNull(builtIn.find(netflix)).selectors.rules.map { it.id })
        assertNotEquals(PROFILE_RULE_ID, checkNotNull(proposeRule(tap("Profile"), builtIn)).id)
    }

    @Test
    fun `teaching a known app keeps everything the built-in adapter had and adds the rule`() {
        val rule = checkNotNull(proposeRule(tap("Watch Credits", packageName = netflix), builtIn))
        val bundle = AdapterLoader.parse(withTaughtRule(null, builtIn, netflix, rule))
        val original = checkNotNull(builtIn.find(netflix))
        val taught = bundle.adapters.single()
        assertEquals(original.selectors.rules + rule, taught.selectors.rules)
        assertEquals(original.copy(selectors = taught.selectors), taught)
    }

    @Test
    fun `the override it produces loads and the taught button is then pressed`() {
        val recorded = tap("Watch Credits", packageName = netflix)
        val rule = checkNotNull(proposeRule(recorded, builtIn))
        val loaded = AdapterLoader.load(listOf(OverrideSource("user", withTaughtRule(null, builtIn, netflix, rule))))
        assertTrue(loaded.errors.isEmpty())
        val adapter = checkNotNull(loaded.catalogue.find(netflix))
        val step = automate(UiSnapshot(netflix, screen(recorded.node)), adapter, AutomationSettings(), AutomationState(), nowMs = 0)
        assertEquals(listOf(rule.id), step.actions.map { (it as AutoAction.Click).ruleId })
    }

    @Test
    fun `a second lesson adds to the first and leaves other taught apps alone`() {
        val first = checkNotNull(proposeRule(tap("Watch Credits", packageName = netflix), builtIn))
        val other = checkNotNull(proposeRule(tap("Dismiss", packageName = "com.example.films"), builtIn))
        var override = withTaughtRule(null, builtIn, netflix, first)
        override = withTaughtRule(override, builtIn, "com.example.films", other, appLabel = "Films")
        val taughtCatalogue = AdapterLoader.load(listOf(OverrideSource("user", override))).catalogue
        val second = checkNotNull(proposeRule(tap("Play Trailer", packageName = netflix), taughtCatalogue))
        override = withTaughtRule(override, builtIn, netflix, second)

        val bundle = AdapterLoader.parse(override)
        val netflixRules = bundle.adapters.single { it.packageName == netflix }.selectors.rules.map { it.id }
        assertTrue(netflixRules.containsAll(listOf(first.id, second.id)))
        assertEquals(listOf(other), bundle.adapters.single { it.packageName == "com.example.films" }.selectors.rules)
        assertEquals(2, bundle.adapters.size)
    }

    @Test
    fun `teaching an app nobody has described starts a new adapter under its label`() {
        val rule = checkNotNull(proposeRule(tap("Dismiss"), builtIn))
        val adapter = AdapterLoader.parse(withTaughtRule(null, builtIn, "com.example.films", rule, appLabel = "Films")).adapters.single()
        assertEquals("com.example.films", adapter.packageName)
        assertEquals("Films", adapter.name)
        assertEquals(listOf(rule), adapter.selectors.rules)
        assertEquals(AdapterLevel.FEELS_NATIVE, adapter.level)
    }

    @Test
    fun `a tap in the tv build teaches the adapter that covers it`() {
        val rule = checkNotNull(proposeRule(tap("Watch Credits", packageName = "com.netflix.ninja"), builtIn))
        val adapter = AdapterLoader.parse(withTaughtRule(null, builtIn, "com.netflix.ninja", rule)).adapters.single()
        assertEquals(netflix, adapter.packageName)
    }

    @Test
    fun `an existing override that cannot be read is not silently replaced`() {
        val rule = checkNotNull(proposeRule(tap("Dismiss"), builtIn))
        failsWith<AdapterFormatException> { withTaughtRule("{broken", builtIn, "com.example.films", rule) }
    }

    @Test
    fun `adding a rule whose id is already taken is refused`() {
        val rule = pressRule("skip-intro", "Skip")
        failsWith<AdapterFormatException> { withTaughtRule(null, builtIn, netflix, rule) }
    }
}
