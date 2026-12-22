package io.github.imrkhn03.cathode.stick.apps

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.imrkhn03.cathode.stick.core.ShelfPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private val Context.shelfStore: DataStore<Preferences> by preferencesDataStore("shelf")

class ShelfStore(private val context: Context, scope: CoroutineScope) {
    val prefs: StateFlow<ShelfPrefs> =
        context.shelfStore.data.map(::read).stateIn(scope, SharingStarted.Eagerly, ShelfPrefs())

    suspend fun update(change: (ShelfPrefs) -> ShelfPrefs) {
        context.shelfStore.edit { stored ->
            val next = change(read(stored))
            stored[RECENTS] = next.recents.joinToString(SEPARATOR)
            stored[PINNED] = next.pinned.joinToString(SEPARATOR)
            stored[HIDDEN] = next.hidden.joinToString(SEPARATOR)
        }
    }

    private fun read(stored: Preferences) = ShelfPrefs(
        recents = names(stored[RECENTS]),
        pinned = names(stored[PINNED]),
        hidden = names(stored[HIDDEN]).toSet(),
    )

    private fun names(joined: String?): List<String> = joined?.split(SEPARATOR)?.filter { it.isNotEmpty() }.orEmpty()

    private companion object {
        const val SEPARATOR = "\n"
        val RECENTS = stringPreferencesKey("recents")
        val PINNED = stringPreferencesKey("pinned")
        val HIDDEN = stringPreferencesKey("hidden")
    }
}
