package io.github.imrkhn03.cathode.stick.system

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow

private val Context.systemStore: DataStore<Preferences> by preferencesDataStore("system")

internal class SystemStore(private val context: Context) {
    val data: Flow<Preferences> get() = context.systemStore.data

    suspend fun <T> put(key: Preferences.Key<T>, value: T) {
        context.systemStore.edit { it[key] = value }
    }

    companion object {
        val SPEED_TEST_URL = stringPreferencesKey("speed_test_url")
        val VOLUME_LIMIT = intPreferencesKey("volume_limit")
        val PICTURE_SCALE = stringPreferencesKey("picture_scale")
        val NIGHT_LIGHT = intPreferencesKey("night_light")
        val DIMMING = intPreferencesKey("dimming")
        val NIGHT_SOUND = stringPreferencesKey("night_sound")
        val VOLUME_BOOST = stringPreferencesKey("volume_boost")
        val PANEL_OFF = booleanPreferencesKey("panel_off_with_monitor")
        val TEXT_SIZE = stringPreferencesKey("text_size")
        val HIGH_CONTRAST_FOCUS = booleanPreferencesKey("high_contrast_focus")
        val REDUCED_MOTION = booleanPreferencesKey("reduced_motion")
        val SENSORS = booleanPreferencesKey("cameras_and_microphones")
    }
}
