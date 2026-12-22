package io.github.imrkhn03.cathode.adapters

data class RecordedTap(val packageName: String, val node: UiNode)

/**
 * The rule one recorded tap suggests, or null when the node carries nothing to recognise it by.
 * A view id survives translation and redesigned wording, a content description survives restyled
 * text, so they are tried in that order before the visible text.
 */
fun proposeRule(tap: RecordedTap, catalogue: Catalogue): SelectorRule? {
    val node = tap.node
    val viewId = node.viewId?.takeIf { it.isNotBlank() }
    val description = node.contentDescription?.takeIf { it.isNotBlank() }
    val text = node.text?.takeIf { it.isNotBlank() }
    val match = when {
        viewId != null -> NodeMatch(viewId = viewId)
        description != null -> NodeMatch(contentDescription = description)
        text != null -> NodeMatch(text = text)
        else -> return null
    }
    val label = (text ?: description)?.trim()
    val idName = viewId?.substringAfterLast('/')
    val words = slug(label ?: checkNotNull(idName))
    val taken = catalogue.find(tap.packageName)?.selectors?.rules.orEmpty().map { it.id }.toSet() + PROFILE_RULE_ID
    val base = "taught-" + words.ifEmpty { "press" }
    return SelectorRule(
        id = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in taken },
        kind = kindFor(slug(listOfNotNull(text, description, idName).joinToString(" "))),
        press = listOf(match),
        label = label,
    )
}

/**
 * The user's override bundle with [rule] added to the adapter for [packageName]. The adapter starts
 * from the one already in [overrideJson], then the one in [catalogue], then a new one named
 * [appLabel]. Throws [AdapterFormatException] when [overrideJson] or the result is not a usable bundle.
 */
fun withTaughtRule(
    overrideJson: String?,
    catalogue: Catalogue,
    packageName: String,
    rule: SelectorRule,
    appLabel: String = packageName,
): String {
    val current = overrideJson?.let(AdapterLoader::parse) ?: AdapterBundle(ADAPTER_FORMAT_VERSION)
    val base = current.adapters.firstOrNull { it.handles(packageName) }
        ?: catalogue.find(packageName)
        ?: AppAdapter(packageName = packageName, name = appLabel)
    val taught = base.copy(selectors = base.selectors.copy(rules = base.selectors.rules + rule))
    val bundle = current.copy(adapters = current.adapters.filterNot { it.packageName == taught.packageName } + taught)
    bundle.validate()
    return AdapterLoader.encode(bundle)
}

private fun kindFor(words: String): AutoPress = when {
    "intro" in words -> AutoPress.SKIP_INTRO
    "recap" in words -> AutoPress.SKIP_RECAP
    "next" in words -> AutoPress.NEXT_EPISODE
    "watching" in words -> AutoPress.STILL_WATCHING
    else -> AutoPress.CUSTOM
}
