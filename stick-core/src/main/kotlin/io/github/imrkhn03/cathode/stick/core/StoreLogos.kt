package io.github.imrkhn03.cathode.stick.core

private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
private val OG_IMAGE = Regex("<meta\\s+property=\"og:image\"\\s+content=\"([^\"]+)\"")
private const val ICON_HOST = "play-lh.googleusercontent.com"

/** The store page an app's icon is read from, or null when [packageName] is not a package name. */
fun storePageUrl(packageName: String): String? =
    if (PACKAGE.matches(packageName)) "https://play.google.com/store/apps/details?id=$packageName&hl=en&gl=US" else null

/** The address of the app's icon at [sizePx], read from its store page, or null when the page names none on Google's image host. */
fun storeIconUrl(page: String, sizePx: Int): String? {
    val found = OG_IMAGE.find(page)?.groupValues?.get(1)?.replace("&amp;", "&") ?: return null
    val base = found.substringBefore('=')
    val host = base.removePrefix("https://").substringBefore('/')
    if (!base.startsWith("https://") || host != ICON_HOST || base.length <= "https://$ICON_HOST/".length) return null
    return "$base=s$sizePx"
}
