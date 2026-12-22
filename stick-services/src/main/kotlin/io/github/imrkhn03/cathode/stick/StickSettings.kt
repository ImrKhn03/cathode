package io.github.imrkhn03.cathode.stick

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.imrkhn03.cathode.stick.core.RolePreference
import io.github.imrkhn03.cathode.stick.core.StrategyPreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.stickStore: DataStore<Preferences> by preferencesDataStore("stick")

data class StickPrefs(
    val id: String,
    val name: String,
    val role: RolePreference,
    val strategy: StrategyPreference,
    val youtube: YouTubeRoute,
)

/** YouTube's TV page takes casting by TV code and is built for a D-pad; the phone app is the fallback. */
enum class YouTubeRoute { TV_PAGE, APP }

class StickSettings(private val context: Context) {
    val prefs: Flow<StickPrefs> = context.stickStore.data.map(::read)

    suspend fun current(): StickPrefs {
        val stored = context.stickStore.data.first()
        if (stored[ID] != null) return read(stored)
        return read(context.stickStore.edit { it[ID] = UUID.randomUUID().toString() })
    }

    suspend fun setName(name: String) {
        context.stickStore.edit { it[NAME] = name.trim().take(MAX_NAME_LENGTH) }
    }

    suspend fun setRole(role: RolePreference) {
        context.stickStore.edit { it[ROLE] = role.name }
    }

    suspend fun setStrategy(strategy: StrategyPreference) {
        context.stickStore.edit { it[STRATEGY] = strategy.name }
    }

    suspend fun setYouTube(route: YouTubeRoute) {
        context.stickStore.edit { it[YOUTUBE] = route.name }
    }

    private fun read(stored: Preferences) = StickPrefs(
        id = stored[ID].orEmpty(),
        name = stored[NAME]?.takeIf { it.isNotBlank() } ?: defaultName(),
        role = RolePreference.entries.firstOrNull { it.name == stored[ROLE] } ?: RolePreference.AUTO,
        strategy = StrategyPreference.entries.firstOrNull { it.name == stored[STRATEGY] } ?: StrategyPreference.AUTO,
        youtube = YouTubeRoute.entries.firstOrNull { it.name == stored[YOUTUBE] } ?: YouTubeRoute.TV_PAGE,
    )

    private fun defaultName(): String =
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL

    private companion object {
        const val MAX_NAME_LENGTH = 40
        val ID = stringPreferencesKey("id")
        val NAME = stringPreferencesKey("name")
        val ROLE = stringPreferencesKey("role")
        val STRATEGY = stringPreferencesKey("strategy")
        val YOUTUBE = stringPreferencesKey("youtube")
    }
}
