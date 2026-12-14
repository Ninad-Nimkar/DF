package com.focusguard.app.data

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.time.LocalDate

private val Context.focusDataStore by preferencesDataStore(name = "focusguard_preferences")

data class FocusSettings(
    val blockYoutubeShorts: Boolean = false,
    val debugMode: Boolean = false,
    val blockedToday: Int = 0,
)

object FocusPreferences {
    private const val TAG = "FocusGuard"

    private val KEY_BLOCK_YOUTUBE_SHORTS = booleanPreferencesKey("block_youtube_shorts")
    private val KEY_DEBUG_MODE = booleanPreferencesKey("debug_mode")
    private val KEY_BLOCKED_COUNT = intPreferencesKey("blocked_count")
    private val KEY_BLOCKED_DATE = stringPreferencesKey("blocked_date")

    fun settings(context: Context): Flow<FocusSettings> =
        context.applicationContext.focusDataStore.data
            .catch { error ->
                if (error is IOException) {
                    Log.w(TAG, "Could not read preferences; using defaults", error)
                    emit(emptyPreferences())
                } else {
                    throw error
                }
            }
            .map { preferences ->
                val today = todayKey()
                FocusSettings(
                    blockYoutubeShorts = preferences[KEY_BLOCK_YOUTUBE_SHORTS] ?: false,
                    debugMode = preferences[KEY_DEBUG_MODE] ?: false,
                    blockedToday = if (preferences[KEY_BLOCKED_DATE] == today) {
                        preferences[KEY_BLOCKED_COUNT] ?: 0
                    } else {
                        0
                    },
                )
            }

    suspend fun setBlockYoutubeShorts(context: Context, enabled: Boolean) {
        update(context) { preferences ->
            preferences[KEY_BLOCK_YOUTUBE_SHORTS] = enabled
        }
    }

    suspend fun setDebugMode(context: Context, enabled: Boolean) {
        update(context) { preferences ->
            preferences[KEY_DEBUG_MODE] = enabled
        }
    }

    suspend fun incrementBlockedToday(context: Context) {
        update(context) { preferences ->
            val today = todayKey()
            if (preferences[KEY_BLOCKED_DATE] == today) {
                preferences[KEY_BLOCKED_COUNT] = (preferences[KEY_BLOCKED_COUNT] ?: 0) + 1
            } else {
                preferences[KEY_BLOCKED_DATE] = today
                preferences[KEY_BLOCKED_COUNT] = 1
            }
        }
    }

    private suspend fun update(context: Context, change: (MutablePreferences) -> Unit) {
        try {
            context.applicationContext.focusDataStore.edit { preferences -> change(preferences) }
        } catch (error: IOException) {
            Log.w(TAG, "Could not save preferences", error)
        }
    }

    private fun todayKey(): String = LocalDate.now().toString()
}
