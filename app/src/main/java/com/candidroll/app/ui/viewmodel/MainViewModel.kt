package com.candidroll.app.ui.viewmodel

import android.app.Application
import androidx.camera.core.ImageCapture
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.candidroll.app.CandidRollApp
import com.candidroll.app.camera.burst.BurstFrameDebugInfo
import com.candidroll.app.data.local.FilmPhotoEntity
import com.candidroll.app.data.local.FilmRollEntity
import com.candidroll.app.data.model.FilmStock
import com.candidroll.app.data.model.FlashModeOption
import com.candidroll.app.data.model.PrintFrameStyle
import com.candidroll.app.data.quota.QuotaAndMilestonesState
import com.candidroll.app.data.repository.CaptureOutcome
import com.candidroll.app.settings.developer.DeveloperAuthConfig
import com.candidroll.app.worker.RollReadyWorker
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AppTab {
    CAMERA,
    ROLLS,
    SETTINGS
}

data class BurstHudTelemetry(
    val captureLatencyMs: Long,
    val bestFrameIndex: Int,
    val mergeNote: String,
    val frameScores: List<BurstFrameDebugInfo>
)

data class CameraUiState(
    val selectedTab: AppTab = AppTab.CAMERA,
    val selectedRollDetailId: String? = null,
    val flashMode: FlashModeOption = FlashModeOption.AUTO,
    val isFrontCamera: Boolean = false,
    val isCapturing: Boolean = false,
    val showShutterBlink: Boolean = false,
    val showCameraBagSheet: Boolean = false,
    val showMilestonesSheet: Boolean = false,
    val showSealEarlyDialog: Boolean = false,
    val pendingDeleteRoll: FilmRollEntity? = null,
    val isExportingGallery: Boolean = false,
    val bannerMessage: String? = null,
    val lastBurstHudTelemetry: BurstHudTelemetry? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as CandidRollApp
    private val repository = app.repository
    private val preferences = app.preferences
    private val quotaManager = app.quotaManager
    private val burstCaptureManager = app.burstCaptureManager
    private val galleryExporter = app.galleryExporter

    val activeRoll: StateFlow<FilmRollEntity?> = repository.observeActiveRoll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val allRolls: StateFlow<List<FilmRollEntity>> = repository.observeAllRolls()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val quotaState: StateFlow<QuotaAndMilestonesState> = quotaManager.state
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), QuotaAndMilestonesState())

    val dateStampEnabled: StateFlow<Boolean> = preferences.dateStampEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val shutterHapticsEnabled: StateFlow<Boolean> = preferences.shutterHapticsEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val gridOverlayEnabled: StateFlow<Boolean> = preferences.gridOverlayEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val isDeveloperUnlocked: StateFlow<Boolean> = preferences.isDeveloperUnlocked
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val instantShotToPhotoEnabled: StateFlow<Boolean> = preferences.instantShotToPhotoEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val unlockAllCameras: StateFlow<Boolean> = preferences.unlockAllCameras
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val burstHudEnabled: StateFlow<Boolean> = preferences.burstHudEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            repository.ensureInitialRollExists()
            repository.syncUnlockedRolls()
        }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update {
            it.copy(
                selectedTab = tab,
                selectedRollDetailId = if (tab != AppTab.ROLLS) null else it.selectedRollDetailId
            )
        }
    }

    fun openRollDetail(rollId: String) {
        _uiState.update {
            it.copy(
                selectedTab = AppTab.ROLLS,
                selectedRollDetailId = rollId
            )
        }
    }

    fun closeRollDetail() {
        _uiState.update { it.copy(selectedRollDetailId = null) }
    }

    fun observeRollById(rollId: String): Flow<FilmRollEntity?> = repository.observeRollById(rollId)

    fun observeUnlockedPhotos(rollId: String): Flow<List<FilmPhotoEntity>> =
        repository.observeUnlockedPhotos(rollId)

    fun cycleFlashMode() {
        _uiState.update { it.copy(flashMode = it.flashMode.next()) }
    }

    fun toggleCameraLens() {
        _uiState.update { it.copy(isFrontCamera = !it.isFrontCamera) }
    }

    fun toggleGridOverlay() {
        viewModelScope.launch {
            preferences.setGridOverlayEnabled(!gridOverlayEnabled.value)
        }
    }

    fun toggleDateStamp() {
        viewModelScope.launch {
            preferences.setDateStampEnabled(!dateStampEnabled.value)
        }
    }

    fun setCameraBagVisible(visible: Boolean) {
        _uiState.update { it.copy(showCameraBagSheet = visible) }
    }

    fun setMilestonesSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(showMilestonesSheet = visible) }
    }

    fun setSealEarlyDialogVisible(visible: Boolean) {
        _uiState.update { it.copy(showSealEarlyDialog = visible) }
    }

    fun requestDeleteRoll(roll: FilmRollEntity) {
        _uiState.update { it.copy(pendingDeleteRoll = roll) }
    }

    fun dismissDeleteRoll() {
        _uiState.update { it.copy(pendingDeleteRoll = null) }
    }

    fun confirmDeleteRoll() {
        val roll = _uiState.value.pendingDeleteRoll ?: return
        viewModelScope.launch {
            val replacement = repository.deleteRoll(roll.rollId)
            _uiState.update {
                it.copy(
                    pendingDeleteRoll = null,
                    selectedRollDetailId = if (it.selectedRollDetailId == roll.rollId) null else it.selectedRollDetailId,
                    bannerMessage = if (replacement != null) {
                        "Roll #${roll.rollNumber.toString().padStart(2, '0')} deleted. Loaded Roll #${replacement.rollNumber.toString().padStart(2, '0')}."
                    } else {
                        "Roll #${roll.rollNumber.toString().padStart(2, '0')} permanently deleted."
                    }
                )
            }
        }
    }

    fun clearBanner() {
        _uiState.update { it.copy(bannerMessage = null) }
    }

    fun showBannerMessage(message: String) {
        _uiState.update { it.copy(bannerMessage = message) }
    }

    fun captureBurstShot(
        imageCapture: ImageCapture,
        onBeforeRollSeals: () -> Unit
    ) {
        if (_uiState.value.isCapturing) return
        val currentRoll = activeRoll.value ?: return
        if (currentRoll.remainingShots <= 0) return

        if (currentRoll.shotCount >= currentRoll.maxShots - 1) {
            onBeforeRollSeals()
        }

        _uiState.update { it.copy(isCapturing = true, showShutterBlink = true) }
        viewModelScope.launch {
            launch {
                delay(145L)
                _uiState.update { it.copy(showShutterBlink = false) }
            }

            try {
                val batch = burstCaptureManager.captureBurst(imageCapture, targetFrames = 3)
                if (batch.frames.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            isCapturing = false,
                            bannerMessage = "Shutter capture timed out. Try again."
                        )
                    }
                    return@launch
                }

                when (
                    val outcome = repository.captureBurstAndProcessPhoto(
                        burstBatch = batch,
                        isFrontCamera = _uiState.value.isFrontCamera,
                        dateStampEnabled = dateStampEnabled.value
                    )
                ) {
                    is CaptureOutcome.ShotSaved -> {
                        val telemetry = BurstHudTelemetry(
                            captureLatencyMs = outcome.captureLatencyMs,
                            bestFrameIndex = outcome.bestFrameIndex,
                            mergeNote = outcome.mergeNote,
                            frameScores = outcome.frameScores
                        )
                        val unlockedTitle = outcome.newlyUnlockedMilestones.firstOrNull()?.title
                        val msg = when {
                            unlockedTitle != null ->
                                "Milestone unlocked: $unlockedTitle!"
                            outcome.rollCompleted && instantShotToPhotoEnabled.value ->
                                "Roll #${outcome.roll.rollNumber} finished & instantly developed!"
                            outcome.rollCompleted ->
                                "Roll #${outcome.roll.rollNumber} finished (24/24). Developing until 9:00 AM."
                            instantShotToPhotoEnabled.value ->
                                "Instant shot #${outcome.roll.shotCount} ready in Rolls."
                            else -> null
                        }
                        _uiState.update {
                            it.copy(
                                isCapturing = false,
                                lastBurstHudTelemetry = telemetry,
                                bannerMessage = msg ?: it.bannerMessage
                            )
                        }
                    }

                    CaptureOutcome.RollFullOrLocked -> {
                        _uiState.update {
                            it.copy(
                                isCapturing = false,
                                bannerMessage = "Roll is full or sealed. Load a new roll to keep shooting."
                            )
                        }
                    }

                    is CaptureOutcome.Error -> {
                        _uiState.update {
                            it.copy(
                                isCapturing = false,
                                bannerMessage = outcome.message
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isCapturing = false,
                        showShutterBlink = false,
                        bannerMessage = "Capture failed: ${e.message ?: "error"}"
                    )
                }
            }
        }
    }

    fun isStockUnlocked(stock: FilmStock): Boolean {
        if (!stock.requiresUnlock || unlockAllCameras.value) return true
        return stock in quotaState.value.unlockedRewardStocks
    }

    fun loadNewRoll(
        filmStock: FilmStock,
        frameStyle: PrintFrameStyle = filmStock.defaultFrameStyle
    ) {
        if (!isStockUnlocked(filmStock)) {
            _uiState.update {
                it.copy(
                    bannerMessage = "${filmStock.displayName} unlocks via Milestones (or Developer Mode)."
                )
            }
            return
        }

        val currentActive = activeRoll.value
        val needsNewRollQuota = (currentActive == null || currentActive.shotCount > 0) &&
            !instantShotToPhotoEnabled.value &&
            !unlockAllCameras.value

        if (needsNewRollQuota && quotaState.value.availableRolls <= 0) {
            _uiState.update {
                it.copy(
                    showCameraBagSheet = false,
                    bannerMessage = "Weekly roll quota reached (3 + unused/2 weekly). Reset in Developer Mode or wait for next week."
                )
            }
            return
        }

        viewModelScope.launch {
            val roll = repository.loadNewRoll(filmStock, frameStyle)
            _uiState.update {
                it.copy(
                    showCameraBagSheet = false,
                    bannerMessage = "Loaded Roll #${roll.rollNumber.toString().padStart(2, '0')}: ${filmStock.displayName}"
                )
            }
        }
    }

    fun updateActiveFrameStyle(frameStyle: PrintFrameStyle) {
        viewModelScope.launch {
            repository.updateActiveRollFrameStyle(frameStyle)
            _uiState.update {
                it.copy(bannerMessage = "Print frame set to ${frameStyle.displayName}")
            }
        }
    }

    fun sealActiveRollEarly() {
        val current = activeRoll.value ?: return
        viewModelScope.launch {
            val sealed = repository.sealRollEarly(current.rollId)
            _uiState.update {
                it.copy(
                    showSealEarlyDialog = false,
                    bannerMessage = when {
                        sealed == null -> "Take at least 1 photo before developing this roll."
                        instantShotToPhotoEnabled.value -> "Roll #${sealed.rollNumber} developed immediately!"
                        else -> "Roll #${sealed.rollNumber} entered darkroom. Unlocks at 9:00 AM."
                    }
                )
            }
        }
    }

    fun syncUnlockedRolls() {
        viewModelScope.launch {
            repository.syncUnlockedRolls()
        }
    }

    fun setDateStampEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setDateStampEnabled(enabled) }
    }

    fun setShutterHapticsEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setShutterHapticsEnabled(enabled) }
    }

    fun setGridOverlayEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setGridOverlayEnabled(enabled) }
    }

    // --- PIN-Protected Developer Mode ---

    fun verifyDeveloperPin(pin: String): Boolean {
        return if (pin == DeveloperAuthConfig.DEV_PIN) {
            viewModelScope.launch {
                preferences.setDeveloperUnlocked(true)
            }
            true
        } else {
            false
        }
    }

    fun lockDeveloperMode() {
        viewModelScope.launch {
            preferences.setDeveloperUnlocked(false)
            _uiState.update { it.copy(bannerMessage = "Developer Mode locked") }
        }
    }

    fun setInstantShotToPhoto(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setInstantShotToPhotoEnabled(enabled)
        }
    }

    fun setUnlockAllCameras(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setUnlockAllCameras(enabled)
        }
    }

    fun setBurstHudEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setBurstHudEnabled(enabled)
        }
    }

    fun forceDevelopAllPendingRolls() {
        viewModelScope.launch {
            val count = repository.forceDevelopAllPendingRolls()
            _uiState.update {
                it.copy(
                    bannerMessage = if (count > 0) {
                        "Developed $count pending roll(s) immediately."
                    } else {
                        "No pending rolls to develop."
                    }
                )
            }
        }
    }

    fun resetWeeklyRollQuota() {
        viewModelScope.launch {
            quotaManager.resetWeeklyRollQuota()
            _uiState.update {
                it.copy(bannerMessage = "Weekly roll quota restored (${DeveloperAuthConfig.BASE_WEEKLY_ROLLS} rolls).")
            }
        }
    }

    fun sendTestDarkroomNotification() {
        val sampleRoll = allRolls.value.firstOrNull()
        val sent = RollReadyWorker.fireDarkroomReadyNotification(
            context = app,
            rollId = sampleRoll?.rollId,
            rollNumber = sampleRoll?.rollNumber ?: 1
        )
        _uiState.update {
            it.copy(
                bannerMessage = if (sent) {
                    "Sent test darkroom notification!"
                } else {
                    "Enable notification permission in Settings to preview alerts."
                }
            )
        }
    }

    fun swapBestBurstShot(photoId: String, targetBurstIndex: Int) {
        viewModelScope.launch {
            val ok = repository.swapBestBurstShot(
                photoId = photoId,
                targetBurstIndex = targetBurstIndex,
                dateStampEnabled = dateStampEnabled.value
            )
            _uiState.update {
                it.copy(
                    bannerMessage = if (ok) {
                        "Updated print to Burst Frame #${targetBurstIndex + 1}"
                    } else {
                        "Alternate burst frame unavailable"
                    }
                )
            }
        }
    }

    fun deleteSinglePhoto(photoId: String) {
        viewModelScope.launch {
            val ok = repository.deleteSinglePhoto(photoId)
            _uiState.update {
                it.copy(
                    bannerMessage = if (ok) "Frame deleted" else "Could not delete frame"
                )
            }
        }
    }

    fun saveAllToGallery(roll: FilmRollEntity) {
        if (_uiState.value.isExportingGallery) return
        viewModelScope.launch {
            _uiState.update { it.copy(isExportingGallery = true) }
            val photos = repository.getUnlockedPhotos(roll.rollId)
            val result = galleryExporter.saveRollToGallery(
                roll = roll,
                photos = photos,
                allowInstantOverride = instantShotToPhotoEnabled.value
            )
            _uiState.update {
                it.copy(
                    isExportingGallery = false,
                    bannerMessage = if (result.totalCount == 0) {
                        "Roll is still locked or has no photos."
                    } else {
                        "Saved ${result.savedCount} of ${result.totalCount} photos to Pictures/CandidRoll"
                    }
                )
            }
        }
    }

    fun saveSinglePhotoToGallery(roll: FilmRollEntity, photo: FilmPhotoEntity) {
        viewModelScope.launch {
            val ok = galleryExporter.saveSinglePhotoToGallery(
                roll = roll,
                photo = photo,
                allowInstantOverride = instantShotToPhotoEnabled.value
            )
            _uiState.update {
                it.copy(
                    bannerMessage = if (ok) {
                        "Frame #${photo.shotNumber.toString().padStart(2, '0')} saved to Gallery"
                    } else {
                        "Could not save photo to Gallery"
                    }
                )
            }
        }
    }
}
