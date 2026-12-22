package io.github.imrkhn03.cathode.adapters

import java.net.URLEncoder

data class LaunchIntent(val action: String, val uri: String, val targetPackage: String?)

internal const val QUERY_PLACEHOLDER = "{query}"
internal const val ID_PLACEHOLDER = "{id}"

fun AppAdapter.searchIntent(query: String): LaunchIntent? = links.search?.fill(QUERY_PLACEHOLDER, query)

fun AppAdapter.openTitleIntent(id: String): LaunchIntent? = links.openTitle?.fill(ID_PLACEHOLDER, id)

private fun IntentSpec.fill(placeholder: String, value: String): LaunchIntent =
    LaunchIntent(action, uri.replace(placeholder, percentEncode(value)), targetPackage)

internal fun percentEncode(value: String): String =
    URLEncoder.encode(value, "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~")
