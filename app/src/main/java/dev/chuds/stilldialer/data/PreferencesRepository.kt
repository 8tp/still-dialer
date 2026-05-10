package dev.chuds.stilldialer.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

data class DialerSettings(
    val fontPreset: FontPreset = FontPreset.System,
    val twentyFourHour: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val defaultSimId: String = "",
)

private val FONT_PRESET_KEY = stringPreferencesKey("pref_font")
private val TWENTY_FOUR_HOUR_KEY = booleanPreferencesKey("pref_24h")
private val HAPTICS_KEY = booleanPreferencesKey("pref_haptics")
private val DEFAULT_SIM_KEY = stringPreferencesKey("pref_default_sim")

class PreferencesRepository(private val context: Context) {

    val settings: Flow<DialerSettings> = context.stillDialerDataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { prefs ->
            DialerSettings(
                fontPreset = prefs[FONT_PRESET_KEY]
                    ?.let { runCatching { FontPreset.valueOf(it) }.getOrNull() }
                    ?: FontPreset.System,
                twentyFourHour = prefs[TWENTY_FOUR_HOUR_KEY] ?: true,
                hapticsEnabled = prefs[HAPTICS_KEY] ?: true,
                defaultSimId = prefs[DEFAULT_SIM_KEY] ?: "",
            )
        }

    suspend fun setFontPreset(value: FontPreset) =
        context.stillDialerDataStore.edit { it[FONT_PRESET_KEY] = value.name }

    suspend fun setTwentyFourHour(value: Boolean) =
        context.stillDialerDataStore.edit { it[TWENTY_FOUR_HOUR_KEY] = value }

    suspend fun setHapticsEnabled(value: Boolean) =
        context.stillDialerDataStore.edit { it[HAPTICS_KEY] = value }

    suspend fun setDefaultSimId(value: String) =
        context.stillDialerDataStore.edit { it[DEFAULT_SIM_KEY] = value }
}
