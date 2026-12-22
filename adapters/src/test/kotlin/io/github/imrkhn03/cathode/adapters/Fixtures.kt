package io.github.imrkhn03.cathode.adapters

import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.protocol.AppCategory
import io.github.imrkhn03.cathode.protocol.AppEntry
import org.junit.Assert.fail

class MemoryStore(private var bytes: ByteArray? = null) : BlobStore {
    override fun read(): ByteArray? = bytes
    override fun write(bytes: ByteArray) {
        this.bytes = bytes
    }
}

val SCREEN = Bounds(0, 0, 1920, 1080)
val BUTTON = Bounds(1600, 900, 1860, 980)

fun node(
    text: String? = null,
    contentDescription: String? = null,
    viewId: String? = null,
    className: String? = null,
    clickable: Boolean = false,
    bounds: Bounds = BUTTON,
    children: List<UiNode> = emptyList(),
): UiNode = UiNode(text, contentDescription, viewId, className, clickable, bounds, children)

fun screen(vararg children: UiNode): UiNode = node(bounds = SCREEN, children = children.toList())

fun app(packageName: String, label: String, category: AppCategory = AppCategory.OTHER): AppEntry =
    AppEntry(packageName, label, category)

fun installed(packageName: String, label: String, versionCode: Long = 1, category: AppCategory = AppCategory.OTHER): InstalledApp =
    InstalledApp(app(packageName, label, category), versionCode)

fun listing(
    install: InstallRoute = InstallRoute.PlayStore("com.example.app"),
    description: String = "An example app.",
    badge: CompatibilityBadge = CompatibilityBadge.DPAD_READY,
    versionCode: Long? = null,
    versionName: String? = null,
    changes: String? = null,
): StoreListing = StoreListing(description, badge, install, versionCode, versionName, changes)

fun pressRule(id: String, text: String, kind: AutoPress = AutoPress.SKIP_INTRO, cooldownMs: Long = DEFAULT_COOLDOWN_MS): SelectorRule =
    SelectorRule(id = id, kind = kind, press = listOf(NodeMatch(text = text)), cooldownMs = cooldownMs)

inline fun <reified T : Throwable> failsWith(block: () -> Unit): T {
    try {
        block()
    } catch (e: Throwable) {
        if (e is T) return e
        throw e
    }
    fail("Expected ${T::class.simpleName}")
    throw IllegalStateException()
}
