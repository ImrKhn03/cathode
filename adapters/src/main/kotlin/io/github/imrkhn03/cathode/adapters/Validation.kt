package io.github.imrkhn03.cathode.adapters

private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
private val BRAND_COLOR = Regex("#[0-9A-Fa-f]{6}")
private val PLACEHOLDER = Regex("\\{[^}]*\\}")
private val URI_WITH_SCHEME = Regex("[A-Za-z][A-Za-z0-9+.-]*:\\S+")

internal fun AdapterBundle.validate() {
    adapters.forEach { it.validate() }
    requireDistinct(adapters.flatMap { it.packages }) { "Package $it belongs to more than one adapter" }
    collections.forEach {
        if (it.id.isBlank()) fail("A collection has no id")
        if (it.title.isBlank()) fail("Collection ${it.id} has no title")
    }
    requireDistinct(collections.map { it.id }) { "Collection $it is defined twice" }
}

internal fun Catalogue.validate() {
    requireDistinct(adapters.flatMap { it.packages }) { "Package $it belongs to more than one adapter" }
    val listedPackages = listed.map { it.packageName }.toSet()
    for (collection in collections) {
        val missing = collection.apps.firstOrNull { it !in listedPackages } ?: continue
        fail("Collection ${collection.id} lists $missing, which has no store listing")
    }
}

private fun AppAdapter.validate() {
    if (!PACKAGE_NAME.matches(packageName)) fail("\"$packageName\" is not a package name")
    if (name.isBlank()) fail("$packageName has no name")
    alternativePackages.firstOrNull { !PACKAGE_NAME.matches(it) }?.let { fail("$packageName: \"$it\" is not a package name") }
    if (brandColor != null && !BRAND_COLOR.matches(brandColor)) fail("$packageName: brand colour must look like #RRGGBB")
    if (voiceAliases.any { it.isBlank() }) fail("$packageName: a voice alias is empty")
    display.webRoute?.let { if (!it.startsWith("https://")) fail("$packageName: the web route must be an https address") }
    links.search?.validate(packageName, "search", QUERY_PLACEHOLDER)
    links.openTitle?.validate(packageName, "open-title", ID_PLACEHOLDER)
    media?.let {
        if (!PACKAGE_NAME.matches(it.sessionPackage)) fail("$packageName: the media session package is not a package name")
        if (it.seekStepMs <= 0) fail("$packageName: the seek step must be positive")
    }
    selectors.validate(packageName)
    requireDistinct(keyRemaps.map { it.key }) { "$packageName: key $it is remapped twice" }
    store?.validate(packageName)
}

private fun IntentSpec.validate(packageName: String, kind: String, placeholder: String) {
    if (action.isBlank()) fail("$packageName: the $kind link has no action")
    if (!URI_WITH_SCHEME.matches(uri)) fail("$packageName: the $kind link is not a URI")
    if (placeholder !in uri) fail("$packageName: the $kind link needs a $placeholder placeholder")
    PLACEHOLDER.findAll(uri).firstOrNull { it.value != placeholder }?.let {
        fail("$packageName: the $kind link has an unknown placeholder ${it.value}")
    }
    if (targetPackage != null && !PACKAGE_NAME.matches(targetPackage)) {
        fail("$packageName: the $kind link targets \"$targetPackage\", which is not a package name")
    }
}

private fun Selectors.validate(packageName: String) {
    for (rule in rules) {
        if (rule.id.isBlank()) fail("$packageName: a selector rule has no id")
        if (rule.id == PROFILE_RULE_ID) fail("$packageName: the rule id \"$PROFILE_RULE_ID\" is reserved")
        if (rule.press.isEmpty()) fail("$packageName: rule ${rule.id} has nothing to press")
        if (rule.cooldownMs < MIN_COOLDOWN_MS) fail("$packageName: rule ${rule.id} needs a cooldown of at least $MIN_COOLDOWN_MS ms")
        (rule.press + rule.whenVisible).forEach { it.validate(packageName, "rule ${rule.id}") }
    }
    requireDistinct(rules.map { it.id }) { "$packageName: rule id $it is used twice" }
    profile?.let {
        if (it.screen.isEmpty()) fail("$packageName: the profile pick does not say how to recognise the chooser")
        if (it.name != null && it.name.isBlank()) fail("$packageName: the profile name is empty")
        if (it.cooldownMs < MIN_COOLDOWN_MS) fail("$packageName: the profile pick needs a cooldown of at least $MIN_COOLDOWN_MS ms")
        it.screen.forEach { match -> match.validate(packageName, "the profile pick") }
    }
}

private fun NodeMatch.validate(packageName: String, owner: String) {
    if (listOf(viewId, contentDescription, text, textContains).all { it.isNullOrBlank() }) {
        fail("$packageName: $owner has a selector with no view id, content description or text")
    }
}

private fun StoreListing.validate(packageName: String) {
    if (description.isBlank()) fail("$packageName: the store listing has no description")
    if (versionCode != null && versionCode <= 0) fail("$packageName: the store version code must be positive")
    when (install) {
        is InstallRoute.PlayStore ->
            if (!PACKAGE_NAME.matches(install.packageName)) fail("$packageName: the Play Store route has no valid package")
        is InstallRoute.DirectApk -> {
            if (!install.apkUrl.startsWith("https://")) fail("$packageName: the APK address must be https")
            install.releasePage?.let { if (!it.startsWith("https://")) fail("$packageName: the release page must be https") }
        }
    }
}

private fun <T> requireDistinct(values: List<T>, message: (T) -> String) {
    val seen = HashSet<T>()
    values.firstOrNull { !seen.add(it) }?.let { fail(message(it)) }
}
