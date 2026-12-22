package io.github.imrkhn03.cathode.tv.overlay

import io.github.imrkhn03.cathode.design.TvGlyph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** [live] makes the glyph pulse, for the moments the TV is listening or working on an answer. */
data class OverlayCard(
    val title: String,
    val body: String? = null,
    val overline: String? = null,
    val glyph: TvGlyph = TvGlyph.MIC,
    val live: Boolean = false,
)

/** The card at the bottom of the TV that carries what was heard and what the TV says back. It stays until cleared. */
object OverlayCards {
    private val state = MutableStateFlow<OverlayCard?>(null)

    val card: StateFlow<OverlayCard?> get() = state

    fun show(card: OverlayCard) {
        state.value = card
    }

    fun clear() {
        state.value = null
    }
}
