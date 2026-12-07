package com.candidroll.app.data.quota

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.candidroll.app.data.model.FilmStock
import com.candidroll.app.settings.developer.DeveloperAuthConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.ZoneId

private val Context.quotaDataStore: DataStore<Preferences> by preferencesDataStore(name = "candid_roll_quota")

enum class AchievementMilestone(
    val title: String,
    val description: String,
    val rewardStock: FilmStock?,
    val targetCount: Int
) {
    FIRST_ROLL_DEVELOPED(
        title = "First Roll Developed",
        description = "Develop your first roll of film.",
        rewardStock = FilmStock.SUPERIA_400,
        targetCount = 1
    ),
    FULL_24_PURIST(
        title = "Full 24-Shot Purist",
        description = "Complete all 24 exposures on a single roll.",
        rewardStock = FilmStock.NYC_STREET_90S,
        targetCount = 1
    ),
    NIGHT_OWL(
        title = "Night Owl",
        description = "Capture 10 exposures after 8:00 PM.",
        rewardStock = FilmStock.SX_70_CLASSIC,
        targetCount = 10
    ),
    ANALOG_EXPLORER(
        title = "Analog Explorer",
        description = "Shoot with 3 different camera/film stocks.",
        rewardStock = FilmStock.COOLPIX_DIGICAM,
        targetCount = 3
    ),
    INSTANT_COLLECTOR(
        title = "Instant Collector",
        description = "Develop 5 rolls in the darkroom.",
        rewardStock = null,
        targetCount = 5
    )
}

data class MilestoneProgressItem(
    val milestone: AchievementMilestone,
    val unlocked: Boolean,
    val currentCount: Int,
    val targetCount: Int
)

data class QuotaAndMilestonesState(
    val availableRolls: Int = DeveloperAuthConfig.BASE_WEEKLY_ROLLS,
    val nextWeekResetMillis: Long = 0L,
    val rollsDevelopedCount: Int = 0,
    val nightShotsCount: Int = 0,
    val full24RollsCount: Int = 0,
    val distinctStocksCount: Int = 0,
    val unlockedMilestones: Set<AchievementMilestone> = emptySet(),
    val unlockedRewardStocks: Set<FilmStock> = emptySet()
) {
    val milestoneItems: List<MilestoneProgressItem>
        get() = listOf(
            MilestoneProgressItem(
                milestone = AchievementMilestone.FIRST_ROLL_DEVELOPED,
                unlocked = AchievementMilestone.FIRST_ROLL_DEVELOPED in unlockedMilestones,
                currentCount = rollsDevelopedCount.coerceAtMost(1),
                targetCount = 1
            ),
            MilestoneProgressItem(
                milestone = AchievementMilestone.FULL_24_PURIST,
                unlocked = AchievementMilestone.FULL_24_PURIST in unlockedMilestones,
                currentCount = full24RollsCount.coerceAtMost(1),
                targetCount = 1
            ),
            MilestoneProgressItem(
                milestone = AchievementMilestone.NIGHT_OWL,
                unlocked = AchievementMilestone.NIGHT_OWL in unlockedMilestones,
                currentCount = nightShotsCount.coerceAtMost(10),
                targetCount = 10
            ),
            MilestoneProgressItem(
                milestone = AchievementMilestone.ANALOG_EXPLORER,
                unlocked = AchievementMilestone.ANALOG_EXPLORER in unlockedMilestones,
                currentCount = distinctStocksCount.coerceAtMost(3),
                targetCount = 3
            ),
            MilestoneProgressItem(
                milestone = AchievementMilestone.INSTANT_COLLECTOR,
                unlocked = AchievementMilestone.INSTANT_COLLECTOR in unlockedMilestones,
                currentCount = rollsDevelopedCount.coerceAtMost(5),
                targetCount = 5
            )
        )
}

/**
 * Manages the weekly roll quota (`3 + (remaining / 2)` carryover formula)
 * and offline Camera Era unlock milestones.
 */
class QuotaAndAchievementsManager(private val context: Context) {

    val state: Flow<QuotaAndMilestonesState> = context.quotaDataStore.data.map { prefs ->
        val now = System.currentTimeMillis()
        val weekStart = prefs[KEY_WEEK_START] ?: 0L
        val storedRemaining = prefs[KEY_AVAILABLE_ROLLS] ?: DeveloperAuthConfig.BASE_WEEKLY_ROLLS

        val computed = computeRollover(storedRemaining, weekStart, now)
        val unlockedNames = prefs[KEY_UNLOCKED_MILESTONES] ?: emptySet()
        val unlockedSet = unlockedNames.mapNotNull { name ->
            AchievementMilestone.entries.firstOrNull { it.name == name }
        }.toSet()
        val rewardStocks = unlockedSet.mapNotNull { it.rewardStock }.toSet()

        QuotaAndMilestonesState(
            availableRolls = computed.first,
            nextWeekResetMillis = computed.second + WEEK_MILLIS,
            rollsDevelopedCount = prefs[KEY_ROLLS_DEVELOPED] ?: 0,
            nightShotsCount = prefs[KEY_NIGHT_SHOTS] ?: 0,
            full24RollsCount = prefs[KEY_FULL_24_ROLLS] ?: 0,
            distinctStocksCount = (prefs[KEY_DISTINCT_STOCKS] ?: emptySet()).size,
            unlockedMilestones = unlockedSet,
            unlockedRewardStocks = rewardStocks
        )
    }

    suspend fun syncWeeklyRolloverIfNeeded() {
        val now = System.currentTimeMillis()
        context.quotaDataStore.edit { prefs ->
            val weekStart = prefs[KEY_WEEK_START] ?: 0L
            if (weekStart == 0L) {
                prefs[KEY_WEEK_START] = now
                prefs[KEY_AVAILABLE_ROLLS] = DeveloperAuthConfig.BASE_WEEKLY_ROLLS
                return@edit
            }
            val elapsedWeeks = ((now - weekStart) / WEEK_MILLIS).toInt()
            if (elapsedWeeks >= 1) {
                var remaining = prefs[KEY_AVAILABLE_ROLLS] ?: DeveloperAuthConfig.BASE_WEEKLY_ROLLS
                repeat(elapsedWeeks) {
                    remaining = DeveloperAuthConfig.BASE_WEEKLY_ROLLS + (remaining / 2)
                }
                prefs[KEY_AVAILABLE_ROLLS] = remaining
                prefs[KEY_WEEK_START] = weekStart + elapsedWeeks * WEEK_MILLIS
            }
        }
    }

    suspend fun tryConsumeRollFromQuota(): Boolean {
        syncWeeklyRolloverIfNeeded()
        var consumed = false
        context.quotaDataStore.edit { prefs ->
            val available = prefs[KEY_AVAILABLE_ROLLS] ?: DeveloperAuthConfig.BASE_WEEKLY_ROLLS
            if (available > 0) {
                prefs[KEY_AVAILABLE_ROLLS] = available - 1
                consumed = true
            }
        }
        return consumed
    }

    suspend fun hasAvailableQuota(): Boolean {
        return state.first().availableRolls > 0
    }

    suspend fun resetWeeklyRollQuota() {
        context.quotaDataStore.edit { prefs ->
            prefs[KEY_WEEK_START] = System.currentTimeMillis()
            prefs[KEY_AVAILABLE_ROLLS] = DeveloperAuthConfig.BASE_WEEKLY_ROLLS
        }
    }

    suspend fun recordShotCaptured(
        filmStock: FilmStock,
        capturedAtMillis: Long
    ): List<AchievementMilestone> {
        val newlyUnlocked = mutableListOf<AchievementMilestone>()
        val hour = Instant.ofEpochMilli(capturedAtMillis)
            .atZone(ZoneId.systemDefault())
            .hour

        context.quotaDataStore.edit { prefs ->
            val unlocked = (prefs[KEY_UNLOCKED_MILESTONES] ?: emptySet()).toMutableSet()

            val stocks = (prefs[KEY_DISTINCT_STOCKS] ?: emptySet()).toMutableSet()
            stocks.add(filmStock.name)
            prefs[KEY_DISTINCT_STOCKS] = stocks

            if (stocks.size >= AchievementMilestone.ANALOG_EXPLORER.targetCount &&
                unlocked.add(AchievementMilestone.ANALOG_EXPLORER.name)
            ) {
                newlyUnlocked.add(AchievementMilestone.ANALOG_EXPLORER)
            }

            if (hour >= 20) {
                val nightCount = (prefs[KEY_NIGHT_SHOTS] ?: 0) + 1
                prefs[KEY_NIGHT_SHOTS] = nightCount
                if (nightCount >= AchievementMilestone.NIGHT_OWL.targetCount &&
                    unlocked.add(AchievementMilestone.NIGHT_OWL.name)
                ) {
                    newlyUnlocked.add(AchievementMilestone.NIGHT_OWL)
                }
            }

            prefs[KEY_UNLOCKED_MILESTONES] = unlocked
        }
        return newlyUnlocked
    }

    suspend fun recordRollDeveloped(
        shotCount: Int,
        maxShots: Int
    ): List<AchievementMilestone> {
        val newlyUnlocked = mutableListOf<AchievementMilestone>()
        context.quotaDataStore.edit { prefs ->
            val unlocked = (prefs[KEY_UNLOCKED_MILESTONES] ?: emptySet()).toMutableSet()
            val developed = (prefs[KEY_ROLLS_DEVELOPED] ?: 0) + 1
            prefs[KEY_ROLLS_DEVELOPED] = developed

            if (developed >= AchievementMilestone.FIRST_ROLL_DEVELOPED.targetCount &&
                unlocked.add(AchievementMilestone.FIRST_ROLL_DEVELOPED.name)
            ) {
                newlyUnlocked.add(AchievementMilestone.FIRST_ROLL_DEVELOPED)
            }

            if (developed >= AchievementMilestone.INSTANT_COLLECTOR.targetCount &&
                unlocked.add(AchievementMilestone.INSTANT_COLLECTOR.name)
            ) {
                newlyUnlocked.add(AchievementMilestone.INSTANT_COLLECTOR)
            }

            if (shotCount >= maxShots) {
                val fullCount = (prefs[KEY_FULL_24_ROLLS] ?: 0) + 1
                prefs[KEY_FULL_24_ROLLS] = fullCount
                if (unlocked.add(AchievementMilestone.FULL_24_PURIST.name)) {
                    newlyUnlocked.add(AchievementMilestone.FULL_24_PURIST)
                }
            }

            prefs[KEY_UNLOCKED_MILESTONES] = unlocked
        }
        return newlyUnlocked
    }

    private fun computeRollover(
        storedRemaining: Int,
        weekStart: Long,
        now: Long
    ): Pair<Int, Long> {
        if (weekStart == 0L) return DeveloperAuthConfig.BASE_WEEKLY_ROLLS to now
        val elapsedWeeks = ((now - weekStart) / WEEK_MILLIS).toInt()
        if (elapsedWeeks <= 0) return storedRemaining to weekStart

        var remaining = storedRemaining
        repeat(elapsedWeeks) {
            remaining = DeveloperAuthConfig.BASE_WEEKLY_ROLLS + (remaining / 2)
        }
        return remaining to (weekStart + elapsedWeeks * WEEK_MILLIS)
    }

    private companion object {
        const val WEEK_MILLIS = 7L * 24L * 60L * 60L * 1000L

        val KEY_AVAILABLE_ROLLS = intPreferencesKey("available_rolls")
        val KEY_WEEK_START = longPreferencesKey("week_start_millis")
        val KEY_ROLLS_DEVELOPED = intPreferencesKey("rolls_developed_count")
        val KEY_NIGHT_SHOTS = intPreferencesKey("night_shots_count")
        val KEY_FULL_24_ROLLS = intPreferencesKey("full_24_rolls_count")
        val KEY_DISTINCT_STOCKS = stringSetPreferencesKey("distinct_stocks_used")
        val KEY_UNLOCKED_MILESTONES = stringSetPreferencesKey("unlocked_milestones")
    }
}
