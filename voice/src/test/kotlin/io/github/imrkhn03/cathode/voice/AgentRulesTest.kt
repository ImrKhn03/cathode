package io.github.imrkhn03.cathode.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentRulesTest {
    private val policy = AgentPolicy()

    private fun button(text: String? = null, description: String? = null, id: String? = null, vararg children: UiNode) =
        UiNode(text = text, contentDescription = description, viewId = id, className = "android.widget.Button", clickable = true, children = children.toList())

    private fun label(text: String) = UiNode(text = text, className = "android.widget.TextView")

    private fun screen(vararg nodes: UiNode, app: String = "com.example.video") =
        ScreenSnapshot(app, UiNode(className = "android.widget.FrameLayout", children = nodes.toList()))

    private fun ScreenSnapshot.child(vararg path: Int) =
        LocatedNode(path.toList(), path.fold(root) { node, index -> node.children[index] })

    private fun clicking(target: UiNode, vararg others: UiNode, app: String = "com.example.video"): Verdict {
        val screen = screen(target, *others, app = app)
        return policy.judge(AgentAction.Click(screen.child(0)), screen)
    }

    private fun assertBlocked(what: String, verdict: Verdict) = assertTrue("$what should be blocked but was $verdict", verdict is Verdict.Blocked)

    private fun assertAsks(what: String, verdict: Verdict) =
        assertTrue("$what should need confirmation but was $verdict", verdict is Verdict.NeedsConfirmation)

    @Test
    fun `anything labelled as a purchase or payment is never pressed`() {
        val labels = listOf(
            "Buy", "BUY NOW", "Buy now for later", "Pay", "Pay with UPI", "Purchase", "Subscribe", "Start subscription",
            "Checkout", "Order now", "Place order", "Rent", "Add to cart", "Upgrade to Premium", "Make payment", "खरीदें",
        )
        for (text in labels) assertBlocked(text, clicking(button(text)))
    }

    @Test
    fun `labels that look like a price are never pressed`() {
        for (text in listOf("₹149", "₹ 1,499.00", "$4.99", "Rs. 199", "INR 299", "199 rupees", "149/month", "€9.99 per month", "Only 99/-")) {
            assertBlocked(text, clicking(button(text)))
        }
    }

    @Test
    fun `a purchase cannot hide in the description, the id, a child, odd casing or invisible characters`() {
        assertBlocked("description", clicking(button(description = "Buy this film")))
        assertBlocked("view id", clicking(button(id = "com.example.video:id/buy_button")))
        assertBlocked("camel case id", clicking(button(id = "com.example.video:id/subscribeNowCta")))
        assertBlocked("child label", clicking(button(null, null, "com.example.video:id/card", label("Jawan"), label("Rent ₹99"))))
        assertBlocked("zero width joiner", clicking(button("B\u200Du\u200By")))
        assertBlocked("full width letters", clicking(button("ＢＵＹ")))
        assertBlocked("punctuation", clicking(button("»Subscribe«")))
    }

    @Test
    fun `words that merely contain a purchase word are fine`() {
        for (text in listOf("Play", "Replay", "Display options", "Reorder list", "Cartoon Network", "Current episode", "Parents guide", "Season 2", "Episode 149")) {
            assertEquals(text, Verdict.Allowed, clicking(button(text)))
        }
    }

    @Test
    fun `a plain yes on a screen that talks about paying is blocked, a no is not`() {
        val prompt = label("Confirm purchase of Jawan for ₹149?")
        assertBlocked("OK", clicking(button("OK"), prompt))
        assertBlocked("Continue", clicking(button("Continue"), prompt))
        assertBlocked("Confirm", clicking(button("Confirm"), prompt))
        assertEquals(Verdict.Allowed, clicking(button("Cancel"), prompt))
        assertEquals(Verdict.Allowed, clicking(button("OK"), label("Are you still watching?")))
    }

    @Test
    fun `submitting typed text on a payment screen is blocked`() {
        val field = UiNode(className = "android.widget.EditText", contentDescription = "Promo code", editable = true)
        val screen = screen(field, label("Total ₹149"))
        assertBlocked("submit", policy.judge(AgentAction.Type(screen.child(0), "SAVE10", submit = true), screen))
        assertEquals(Verdict.Allowed, policy.judge(AgentAction.Type(screen.child(0), "SAVE10", submit = false), screen))
    }

    @Test
    fun `signing out and deleting need the person to agree first`() {
        for (text in listOf("Sign out", "Log out", "Logout", "Delete profile", "Remove from list", "Clear history", "Uninstall", "साइन आउट")) {
            assertAsks(text, clicking(button(text)))
        }
        assertAsks("view id", clicking(button(id = "com.example.video:id/btnSignOut")))
        assertAsks("ok on a delete prompt", clicking(button("OK"), label("Delete this profile?")))
    }

    @Test
    fun `harmless uses of clear and remove-like words do not ask`() {
        assertEquals(Verdict.Allowed, clicking(button(description = "Clear search")))
        assertEquals(Verdict.Allowed, clicking(button("Remote")))
        assertEquals(Verdict.Allowed, clicking(button("Signal")))
    }

    @Test
    fun `a purchase stays blocked even when it also deletes something`() {
        assertBlocked("both", clicking(button("Delete card and pay")))
    }

    @Test
    fun `inside the system settings app only allow-listed settings may be touched`() {
        val settings = "com.android.settings"
        assertBlocked("developer options", clicking(button("Developer options"), app = settings))
        assertBlocked("wifi", clicking(button("Wi-Fi"), app = settings))
        assertBlocked("factory reset", clicking(button("Factory reset"), app = settings))
        assertEquals(Verdict.Allowed, clicking(button("Subtitles"), app = settings))
        assertBlocked("another vendor's settings", clicking(button("Network"), app = "com.samsung.android.settings"))
    }

    @Test
    fun `typing inside the settings app is blocked too`() {
        val field = UiNode(className = "android.widget.EditText", contentDescription = "Device name", editable = true)
        val screen = screen(field, app = "com.android.settings")
        assertBlocked("type", policy.judge(AgentAction.Type(screen.child(0), "My TV", submit = false), screen))
    }

    @Test
    fun `a switch inside any app is a setting and takes its name from its row`() {
        fun row(name: String) = UiNode(
            className = "android.widget.LinearLayout",
            children = listOf(label(name), UiNode(className = "androidx.appcompat.widget.SwitchCompat", clickable = true, checkable = true)),
        )
        val autoplay = screen(row("Autoplay next episode"))
        assertBlocked("autoplay switch", policy.judge(AgentAction.Click(autoplay.child(0, 1)), autoplay))
        val subtitles = screen(row("Subtitles"))
        assertEquals(Verdict.Allowed, policy.judge(AgentAction.Click(subtitles.child(0, 1)), subtitles))
    }

    @Test
    fun `pressing a row that holds a switch counts as pressing the switch`() {
        val row = UiNode(
            className = "android.widget.LinearLayout",
            clickable = true,
            children = listOf(label("Share watch history"), UiNode(className = "android.widget.Switch", checkable = true)),
        )
        assertBlocked("row", clicking(row))
    }

    @Test
    fun `the allow-list can be widened by the app`() {
        val row = UiNode(
            className = "android.widget.LinearLayout",
            clickable = true,
            children = listOf(label("Autoplay next episode"), UiNode(className = "android.widget.Switch", checkable = true)),
        )
        val screen = screen(row)
        val wider = AgentPolicy(allowedSettings = policy.allowedSettings + "autoplay")
        assertEquals(Verdict.Allowed, wider.judge(AgentAction.Click(screen.child(0)), screen))
    }

    @Test
    fun `filter chips are not settings unless the screen is a settings screen`() {
        val chip = UiNode(text = "Music", className = "com.google.android.material.chip.Chip", clickable = true, checkable = true)
        assertEquals(Verdict.Allowed, clicking(chip, label("Home")))
        assertBlocked("chip under a settings heading", clicking(chip, label("Settings")))
    }

    @Test
    fun `sliders cannot be dragged unless their setting is allowed`() {
        val slider = UiNode(contentDescription = "Brightness", className = "android.widget.SeekBar", scrollable = true)
        val list = UiNode(className = "androidx.recyclerview.widget.RecyclerView", scrollable = true)
        val screen = screen(slider, list)
        assertBlocked("slider", policy.judge(AgentAction.Scroll(screen.child(0), Direction.RIGHT), screen))
        assertEquals(Verdict.Allowed, policy.judge(AgentAction.Scroll(screen.child(1), Direction.DOWN), screen))
        assertEquals(Verdict.Allowed, policy.judge(AgentAction.Scroll(null, Direction.DOWN), screen))
    }

    @Test
    fun `going back is always allowed`() {
        val screen = screen(label("Confirm purchase for ₹149"), app = "com.android.settings")
        assertEquals(Verdict.Allowed, policy.judge(AgentAction.Back, screen))
    }
}
