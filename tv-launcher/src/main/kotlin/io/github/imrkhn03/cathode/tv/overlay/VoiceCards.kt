package io.github.imrkhn03.cathode.tv.overlay

import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.stick.features.StickVoice
import io.github.imrkhn03.cathode.stick.features.StickWeb
import io.github.imrkhn03.cathode.voice.CardVisual
import io.github.imrkhn03.cathode.voice.ReplyCard
import io.github.imrkhn03.cathode.voice.VoiceProgress
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** What the TV heard, what it is doing about it, and its answer, on the card at the bottom of the screen. */
internal suspend fun showVoice(voice: StickVoice) = coroutineScope {
    launch {
        var heard = ""
        voice.pipeline.progress.collectLatest { progress ->
            when (progress) {
                is VoiceProgress.Heard -> {
                    heard = progress.text
                    OverlayCards.show(OverlayCard(title = quoted(heard), overline = if (progress.final) "Heard" else "Listening", live = true))
                }
                VoiceProgress.Thinking -> OverlayCards.show(OverlayCard(title = quoted(heard), body = "Thinking…", overline = "Heard", live = true))
                is VoiceProgress.CallingTool -> OverlayCards.show(
                    OverlayCard(title = quoted(heard), body = doing(progress.tool), overline = "Heard", live = true),
                )
                is VoiceProgress.Done -> {
                    val card = progress.reply.card
                    val body = bodyOf(card)
                    val repeatsQuestion = body != null && plain(card.title) == plain(heard)
                    OverlayCards.show(
                        OverlayCard(
                            title = if (repeatsQuestion) body.orEmpty() else card.title,
                            body = if (repeatsQuestion) null else body,
                            overline = quoted(heard),
                            glyph = if (card.error) TvGlyph.ALERT else TvGlyph.CHECK,
                        ),
                    )
                    delay(READ_MS + body.orEmpty().length * MS_PER_CHAR)
                    OverlayCards.clear()
                }
                VoiceProgress.Cancelled -> OverlayCards.clear()
            }
        }
    }
    launch {
        voice.questions.question.collect { question ->
            if (question != null) {
                OverlayCards.show(
                    OverlayCard(title = question, body = "Answer yes or no on your remote", overline = "Before I go on", glyph = TvGlyph.ALERT),
                )
            } else if (OverlayCards.card.value?.overline == "Before I go on") {
                OverlayCards.clear()
            }
        }
    }
}

private fun plain(text: String): String = text.lowercase().filter(Char::isLetterOrDigit)

private fun quoted(text: String): String = if (text.isBlank()) "" else "“$text”"

private fun bodyOf(card: ReplyCard): String? {
    val items = (card.visual as? CardVisual.Items)?.items.orEmpty().take(MAX_ITEMS)
    val list = items.mapIndexed { at, item -> "${at + 1}. ${item.title}" + (item.detail?.let { " · $it" } ?: "") }
    return (listOf(card.body).filter(String::isNotBlank) + list).joinToString("\n").ifBlank { null }
}

private fun doing(tool: String): String = when (tool) {
    "open_app" -> "Opening the app…"
    "search_titles" -> "Searching…"
    "play_title" -> "Finding it…"
    "smart_home" -> "Talking to your home…"
    "agent_task" -> "Working the app…"
    "screen_context" -> "Looking at the screen…"
    else -> "On it…"
}

private const val READ_MS = 6_000L
private const val MS_PER_CHAR = 40L
private const val MAX_ITEMS = 5

/** The admin page's sign-in code, shown until it is used or runs out. */
internal suspend fun showAdminCode(web: StickWeb) {
    web.adminCode.collect { code ->
        if (code != null) {
            val minutes = ((code.expiresAtMs - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1)
            OverlayCards.show(
                OverlayCard(
                    title = code.code.chunked(3).joinToString(" "),
                    body = "Type this code on the admin page. It works for $minutes ${if (minutes == 1L) "minute" else "minutes"}.",
                    overline = ADMIN_OVERLINE,
                    glyph = TvGlyph.GEAR,
                ),
            )
        } else if (OverlayCards.card.value?.overline == ADMIN_OVERLINE) {
            OverlayCards.clear()
        }
    }
}

private const val ADMIN_OVERLINE = "Admin page"

/** "Hey Cathode" was heard: the mic card stays up until the request ends. */
internal suspend fun showWakeListening(voice: StickVoice) {
    voice.wake.wake.map { it.listening }.distinctUntilChanged().collect { listening ->
        if (listening) {
            OverlayCards.show(OverlayCard(title = "Listening", body = "Say what you would like", overline = WAKE_OVERLINE, glyph = TvGlyph.MIC))
        } else if (OverlayCards.card.value?.overline == WAKE_OVERLINE) {
            OverlayCards.clear()
        }
    }
}

private const val WAKE_OVERLINE = "Hey Cathode"
