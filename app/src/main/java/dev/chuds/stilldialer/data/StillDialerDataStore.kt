package dev.chuds.stilldialer.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore

/**
 * Single DataStore for settings. Block list + screening rules live outside DataStore
 * (filesDir/blocked.json + filesDir/screening-rules.json) so they remain plaintext-cat-able
 * and round-trip through the export flow.
 */
internal val Context.stillDialerDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "stilldialer",
)
