package com.focusguard.app.data

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.time.LocalDate

private val Context.focusDataStore by preferencesDataStore(name = "focusguard_preferences")

const val DEFAULT_ESTIMATED_SECONDS_PER_SHORT = 30
const val MIN_ESTIMATED_SECONDS_PER_SHORT = 1
const val MAX_ESTIMATED_SECONDS_PER_SHORT = 600
const val PAUSE_DURATION_MS = 15 * 60 * 1000L

data class FocusSettings(
    val blockYoutubeShorts: Boolean = false,
    val coverShortsShelf: Boolean = false,
    val debugMode: Boolean = false,
    val estimatedSecondsPerShort: Int = DEFAULT_ESTIMATED_SECONDS_PER_SHORT,
    val pauseUntilEpochMs: Long = 0L,
    val dailyCounts: Map<LocalDate, Int> = emptyMap(),
) {
    /** Compatibility accessor used by the V1 counter UI. */
    val blockedToday: Int
        get() = dailyCounts[LocalDate.now()] ?: 0

    fun isPaused(nowMs: Long = System.currentTimeMillis()): Boolean =
        pauseUntilEpochMs > nowMs
}

object FocusPreferences {
    private const val TAG = "FocusGuard"

    private val KEY_BLOCK_YOUTUBE_SHORTS = booleanPreferencesKey("block_youtube_shorts")
    private val KEY_COVER_SHORTS_SHELF = booleanPreferencesKey("cover_shorts_shelf")
    private val KEY_DEBUG_MODE = booleanPreferencesKey("debug_mode")
    private val KEY_ESTIMATED_SECONDS_PER_SHORT = intPreferencesKey("estimated_seconds_per_short")
    private val KEY_PAUSE_UNTIL_EPOCH_MS = longPreferencesKey("pause_until_epoch_ms")
    private val KEY_DAILY_COUNTS = stringPreferencesKey("daily_counts")

    // V1 keys, read only to migrate the current day's count into daily_counts.
    private val KEY_LEGACY_BLOCKED_COUNT = intPreferencesKey("blocked_count")
    private val KEY_LEGACY_BLOCKED_DATE = stringPreferencesKey("blocked_date")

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
                val today = LocalDate.now()
                FocusSettings(
                    blockYoutubeShorts = preferences[KEY_BLOCK_YOUTUBE_SHORTS] ?: false,
                    coverShortsShelf = preferences[KEY_COVER_SHORTS_SHELF] ?: false,
                    debugMode = preferences[KEY_DEBUG_MODE] ?: false,
                    estimatedSecondsPerShort = (
                        preferences[KEY_ESTIMATED_SECONDS_PER_SHORT]
                            ?: DEFAULT_ESTIMATED_SECONDS_PER_SHORT
                        ).coerceIn(
                        MIN_ESTIMATED_SECONDS_PER_SHORT,
                        MAX_ESTIMATED_SECONDS_PER_SHORT,
                    ),
                    pauseUntilEpochMs = preferences[KEY_PAUSE_UNTIL_EPOCH_MS] ?: 0L,
                    dailyCounts = BlockStats.prune(readHistory(preferences), today),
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

    suspend fun setEstimatedSecondsPerShort(context: Context, seconds: Int) {
        update(context) { preferences ->
            preferences[KEY_ESTIMATED_SECONDS_PER_SHORT] = seconds.coerceIn(
                MIN_ESTIMATED_SECONDS_PER_SHORT,
                MAX_ESTIMATED_SECONDS_PER_SHORT,
            )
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

    suspend fun incrementBlockedToday(context: Context) {
        update(context) { preferences ->
            val today = LocalDate.now()
            val history = BlockStats.prune(readHistory(preferences), today).toMutableMap()
            history[today] = (history[today] ?: 0) + 1
            preferences[KEY_DAILY_COUNTS] = BlockStats.encode(history)
            removeLegacyCounter(preferences)
        }
    }

    /** Clears the 30-day history (and the V1 counter keys) but leaves every toggle alone. */
    suspend fun resetStats(context: Context) {
        update(context) { preferences ->
            preferences.remove(KEY_DAILY_COUNTS)
            removeLegacyCounter(preferences)
        }
    }

    private fun readHistory(preferences: Preferences): Map<LocalDate, Int> {
        val decoded = BlockStats.decode(preferences[KEY_DAILY_COUNTS])
        if (decoded.isNotEmpty()) return decoded
        return legacyHistory(preferences)
    }

    private fun legacyHistory(preferences: Preferences): Map<LocalDate, Int> {
        val count = preferences[KEY_LEGACY_BLOCKED_COUNT] ?: return emptyMap()
        if (count <= 0) return emptyMap()
        val date = preferences[KEY_LEGACY_BLOCKED_DATE]?.let { value ->
            runCatching { LocalDate.parse(value) }.getOrNull()
        } ?: return emptyMap()
        return mapOf(date to count)
    }

    private fun removeLegacyCounter(preferences: MutablePreferences) {
        preferences.remove(KEY_LEGACY_BLOCKED_COUNT)
        preferences.remove(KEY_LEGACY_BLOCKED_DATE)
    }

    private suspend fun update(context: Context, change: (MutablePreferences) -> Unit) {
        try {
            context.applicationContext.focusDataStore.edit { preferences -> change(preferences) }
        } catch (error: IOException) {
            Log.w(TAG, "Could not save preferences", error)
        }
    }
}
