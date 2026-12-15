package com.focusguard.app.data

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.focusDataStore by preferencesDataStore(name = "focusguard_preferences")

const val PAUSE_DURATION_MS = 15 * 60 * 1000L

data class FocusSettings(
    val blockYoutubeShorts: Boolean = false,
    val coverShortsShelf: Boolean = false,
    val debugMode: Boolean = false,
    val pauseUntilEpochMs: Long = 0L,
) {
    fun isPaused(nowMs: Long = System.currentTimeMillis()): Boolean =
        pauseUntilEpochMs > nowMs
}

object FocusPreferences {
    private const val TAG = "FocusGuard"

    private val KEY_BLOCK_YOUTUBE_SHORTS = booleanPreferencesKey("block_youtube_shorts")
    private val KEY_COVER_SHORTS_SHELF = booleanPreferencesKey("cover_shorts_shelf")
    private val KEY_DEBUG_MODE = booleanPreferencesKey("debug_mode")
    private val KEY_PAUSE_UNTIL_EPOCH_MS = longPreferencesKey("pause_until_epoch_ms")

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
                FocusSettings(
                    blockYoutubeShorts = preferences[KEY_BLOCK_YOUTUBE_SHORTS] ?: false,
                    coverShortsShelf = preferences[KEY_COVER_SHORTS_SHELF] ?: false,
                    debugMode = preferences[KEY_DEBUG_MODE] ?: false,
                    pauseUntilEpochMs = preferences[KEY_PAUSE_UNTIL_EPOCH_MS] ?: 0L,
                )
            }

    suspend fun setBlockYoutubeShorts(context: Context, enabled: Boolean) {
        update(context) { preferences ->
            preferences[KEY_BLOCK_YOUTUBE_SHORTS] = enabled
        }
    }

    suspend fun setCoverShortsShelf(context: Context, enabled: Boolean) {
        update(context) { preferences ->
            preferences[KEY_COVER_SHORTS_SHELF] = enabled
        }
    }

    suspend fun setDebugMode(context: Context, enabled: Boolean) {
        update(context) { preferences ->
            preferences[KEY_DEBUG_MODE] = enabled
        }
    }

    suspend fun pauseBlockingFor15Minutes(context: Context) {
        update(context) { preferences ->
            preferences[KEY_PAUSE_UNTIL_EPOCH_MS] =
                System.currentTimeMillis() + PAUSE_DURATION_MS
        }
    }

    suspend fun clearPause(context: Context) {
        update(context) { preferences ->
            preferences.remove(KEY_PAUSE_UNTIL_EPOCH_MS)
        }
    }

    private suspend fun update(context: Context, change: (MutablePreferences) -> Unit) {
        try {
            context.applicationContext.focusDataStore.edit { preferences -> change(preferences) }
        } catch (error: IOException) {
            Log.w(TAG, "Could not save preferences", error)
        }
    }
}
