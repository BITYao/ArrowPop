package com.example.arrowpop

import android.content.Context
import android.content.SharedPreferences

class GameProgress(context: Context) {
    private val preferences: SharedPreferences =
        context.getSharedPreferences("arrow_pop_progress", Context.MODE_PRIVATE)

    var selectedLevel: Int
        get() = preferences.getInt(KEY_SELECTED_LEVEL, 1).coerceAtLeast(1)
        set(value) = preferences.edit().putInt(KEY_SELECTED_LEVEL, value.coerceAtLeast(1)).apply()

    var maxUnlockedLevel: Int
        get() = preferences.getInt(KEY_MAX_LEVEL, 1).coerceAtLeast(1)
        private set(value) = preferences.edit().putInt(KEY_MAX_LEVEL, value.coerceAtLeast(1)).apply()

    var soundEnabled: Boolean
        get() = preferences.getBoolean(KEY_SOUND, true)
        set(value) = preferences.edit().putBoolean(KEY_SOUND, value).apply()

    var musicEnabled: Boolean
        get() = preferences.getBoolean(KEY_MUSIC, true)
        set(value) = preferences.edit().putBoolean(KEY_MUSIC, value).apply()

    var hapticsEnabled: Boolean
        get() = preferences.getBoolean(KEY_HAPTICS, true)
        set(value) = preferences.edit().putBoolean(KEY_HAPTICS, value).apply()

    var colorTheme: Int
        get() = preferences.getInt(KEY_THEME, 0).coerceIn(0, 3)
        set(value) = preferences.edit().putInt(KEY_THEME, value.coerceIn(0, 3)).apply()

    /** Shared by the manual hint and automatic clear actions. */
    var assistCredits: Int
        get() {
            if (preferences.contains(KEY_ASSISTS)) {
                return preferences.getInt(KEY_ASSISTS, 4).coerceAtLeast(0)
            }
            val migrated = preferences.getInt(KEY_HINTS, 3).coerceAtLeast(0) +
                preferences.getInt(KEY_BOOSTERS, 1).coerceAtLeast(0)
            preferences.edit().putInt(KEY_ASSISTS, migrated).apply()
            return migrated
        }
        set(value) = preferences.edit().putInt(KEY_ASSISTS, value.coerceAtLeast(0)).apply()

    var coinBalance: Int
        get() = preferences.getInt(KEY_COINS, 0).coerceAtLeast(0)
        private set(value) = preferences.edit().putInt(KEY_COINS, value.coerceAtLeast(0)).apply()

    fun savedRun(level: Int): SavedRun? {
        // Generator/collision revisions change piece ids. Never apply an older in-progress run
        // to a newly generated board, otherwise valid arrows can appear to be missing.
        if (preferences.getInt(KEY_RUN_VERSION, -1) != RUN_VERSION) return null
        if (preferences.getInt(KEY_RUN_LEVEL, -1) != level) return null
        val ids = preferences.getString(KEY_REMOVED_IDS, "").orEmpty()
            .split(',')
            .mapNotNull(String::toIntOrNull)
            .toSet()
        return SavedRun(
            ids,
            preferences.getInt(KEY_HEARTS, 3).coerceIn(0, 3),
            preferences.getLong(KEY_ELAPSED_MS, 0L).coerceAtLeast(0L),
            preferences.getBoolean(KEY_USED_HINT, false),
        )
    }

    fun saveRun(
        level: Int,
        removedIds: Set<Int>,
        hearts: Int,
        elapsedMs: Long,
        usedHint: Boolean,
    ) {
        preferences.edit()
            .putInt(KEY_RUN_VERSION, RUN_VERSION)
            .putInt(KEY_RUN_LEVEL, level)
            .putString(KEY_REMOVED_IDS, removedIds.sorted().joinToString(","))
            .putInt(KEY_HEARTS, hearts.coerceIn(0, 3))
            .putLong(KEY_ELAPSED_MS, elapsedMs.coerceAtLeast(0L))
            .putBoolean(KEY_USED_HINT, usedHint)
            .apply()
    }

    fun clearRun() {
        preferences.edit()
            .remove(KEY_RUN_LEVEL)
            .remove(KEY_RUN_VERSION)
            .remove(KEY_REMOVED_IDS)
            .remove(KEY_HEARTS)
            .remove(KEY_ELAPSED_MS)
            .remove(KEY_USED_HINT)
            .apply()
    }

    fun bestStars(level: Int): Int =
        preferences.getInt("$KEY_STARS_PREFIX${level.coerceAtLeast(1)}", 0).coerceIn(0, 3)

    fun totalStars(): Int = (1 until maxUnlockedLevel).sumOf(::bestStars)

    @Synchronized
    fun purchaseAssists(amount: Int, cost: Int): Boolean {
        val safeAmount = amount.coerceAtLeast(0)
        val safeCost = cost.coerceAtLeast(0)
        val balance = coinBalance
        if (safeAmount == 0 || balance < safeCost) return false
        preferences.edit()
            .putInt(KEY_COINS, balance - safeCost)
            .putInt(KEY_ASSISTS, assistCredits + safeAmount)
            .apply()
        return true
    }

    fun completeLevel(level: Int, coinsEarned: Int, starsEarned: Int) {
        val firstCompletion = level >= maxUnlockedLevel
        if (firstCompletion) {
            maxUnlockedLevel = level + 1
            assistCredits = assistCredits + 1 + if (level % 3 == 0) 1 else 0
        }
        val starKey = "$KEY_STARS_PREFIX${level.coerceAtLeast(1)}"
        val best = maxOf(bestStars(level), starsEarned.coerceIn(0, 3))
        preferences.edit().putInt(starKey, best).apply()
        coinBalance = coinBalance + coinsEarned.coerceAtLeast(0)
        clearRun()
    }

    data class SavedRun(
        val removedPieceIds: Set<Int>,
        val hearts: Int,
        val elapsedMs: Long,
        val usedHint: Boolean,
    )

    private companion object {
        const val KEY_SELECTED_LEVEL = "selected_level"
        const val KEY_MAX_LEVEL = "max_unlocked_level"
        const val KEY_SOUND = "sound_enabled"
        const val KEY_MUSIC = "music_enabled"
        const val KEY_HAPTICS = "haptics_enabled"
        const val KEY_THEME = "color_theme"
        const val KEY_HINTS = "hint_credits"
        const val KEY_BOOSTERS = "booster_credits"
        const val KEY_ASSISTS = "assist_credits"
        const val KEY_STARS_PREFIX = "best_stars_"
        const val KEY_COINS = "coin_balance"
        const val KEY_RUN_LEVEL = "run_level"
        const val KEY_RUN_VERSION = "run_version"
        const val KEY_REMOVED_IDS = "removed_ids"
        const val KEY_HEARTS = "hearts"
        const val KEY_ELAPSED_MS = "elapsed_ms"
        const val KEY_USED_HINT = "used_hint"
        const val RUN_VERSION = 8
    }
}
