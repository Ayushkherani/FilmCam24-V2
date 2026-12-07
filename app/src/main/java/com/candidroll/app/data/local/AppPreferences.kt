package com.candidroll.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "candid_roll_prefs")

class AppPreferences(private val context: Context) {

    val dateStampEnabled: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_DATE_STAMP_ENABLED] ?: true
    }

    val shutterHapticsEnabled: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_SHUTTER_HAPTICS_ENABLED] ?: true
    }

    val gridOverlayEnabled: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_GRID_OVERLAY_ENABLED] ?: false
    }

    val isDeveloperUnlocked: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[KEY_DEVELOPER_UNLOCKED] ?: false
    }

    val instantShotToPhotoEnabled: Flow<Boolean> = context.dataStore.data.map { prefs ->
        (prefs[KEY_DEVELOPER_UNLOCKED] ?: false) && (prefs[KEY_INSTANT_SHOT_TO_PHOTO] ?: false)
    }

    val unlockAllCameras: Flow<Boolean> = context.dataStore.data.map { prefs ->
        (prefs[KEY_DEVELOPER_UNLOCKED] ?: false) && (prefs[KEY_UNLOCK_ALL_CAMERAS] ?: false)
    }

    val burstHudEnabled: Flow<Boolean> = context.dataStore.data.map { prefs ->
        (prefs[KEY_DEVELOPER_UNLOCKED] ?: false) && (prefs[KEY_BURST_HUD_ENABLED] ?: false)
    }

    suspend fun setDateStampEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_DATE_STAMP_ENABLED] = enabled }
    }

    suspend fun setShutterHapticsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_SHUTTER_HAPTICS_ENABLED] = enabled }
    }

    suspend fun setGridOverlayEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_GRID_OVERLAY_ENABLED] = enabled }
    }

    suspend fun setDeveloperUnlocked(unlocked: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[KEY_DEVELOPER_UNLOCKED] = unlocked
            if (!unlocked) {
                prefs[KEY_INSTANT_SHOT_TO_PHOTO] = false
                prefs[KEY_UNLOCK_ALL_CAMERAS] = false
                prefs[KEY_BURST_HUD_ENABLED] = false
            }
        }
    }

    suspend fun setInstantShotToPhotoEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_INSTANT_SHOT_TO_PHOTO] = enabled }
    }

    suspend fun setUnlockAllCameras(enabled: Boolean) {
        context.dataStore.edit { it[KEY_UNLOCK_ALL_CAMERAS] = enabled }
    }

    suspend fun setBurstHudEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_BURST_HUD_ENABLED] = enabled }
    }

    private companion object {
        val KEY_DATE_STAMP_ENABLED = booleanPreferencesKey("date_stamp_enabled")
        val KEY_SHUTTER_HAPTICS_ENABLED = booleanPreferencesKey("shutter_haptics_enabled")
        val KEY_GRID_OVERLAY_ENABLED = booleanPreferencesKey("grid_overlay_enabled")
        val KEY_DEVELOPER_UNLOCKED = booleanPreferencesKey("developer_unlocked")
        val KEY_INSTANT_SHOT_TO_PHOTO = booleanPreferencesKey("instant_shot_to_photo")
        val KEY_UNLOCK_ALL_CAMERAS = booleanPreferencesKey("unlock_all_cameras")
        val KEY_BURST_HUD_ENABLED = booleanPreferencesKey("burst_hud_enabled")
    }
}
