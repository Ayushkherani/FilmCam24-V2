package com.candidroll.app.data.repository

import android.content.Context
import android.graphics.Bitmap
import com.candidroll.app.camera.burst.BurstAnalyzer
import com.candidroll.app.camera.burst.BurstCaptureManager
import com.candidroll.app.camera.burst.BurstFrameDebugInfo
import com.candidroll.app.camera.burst.BurstMerger
import com.candidroll.app.camera.burst.BurstMetadataSerializer
import com.candidroll.app.camera.burst.RawBurstCapture
import com.candidroll.app.camera.effects.FilmEffectProcessor
import com.candidroll.app.data.local.AppPreferences
import com.candidroll.app.data.local.FilmPhotoEntity
import com.candidroll.app.data.local.FilmRollDao
import com.candidroll.app.data.local.FilmRollEntity
import com.candidroll.app.data.model.FilmStock
import com.candidroll.app.data.model.PrintFrameStyle
import com.candidroll.app.data.model.RollStatus
import com.candidroll.app.data.quota.AchievementMilestone
import com.candidroll.app.data.quota.QuotaAndAchievementsManager
import com.candidroll.app.worker.DevelopScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

sealed class CaptureOutcome {
    data class ShotSaved(
        val roll: FilmRollEntity,
        val rollCompleted: Boolean,
        val captureLatencyMs: Long,
        val frameScores: List<BurstFrameDebugInfo>,
        val bestFrameIndex: Int,
        val mergeNote: String,
        val newlyUnlockedMilestones: List<AchievementMilestone>
    ) : CaptureOutcome()

    data object RollFullOrLocked : CaptureOutcome()
    data class Error(val message: String) : CaptureOutcome()
}

class FilmRollRepository(
    private val context: Context,
    private val dao: FilmRollDao,
    private val preferences: AppPreferences,
    private val quotaManager: QuotaAndAchievementsManager,
    private val burstAnalyzer: BurstAnalyzer,
    private val burstMerger: BurstMerger,
    private val effectProcessor: FilmEffectProcessor,
    private val scheduler: DevelopScheduler
) {
    private val captureMutex = Mutex()

    fun observeAllRolls(): Flow<List<FilmRollEntity>> = dao.observeAllRolls()

    fun observeActiveRoll(): Flow<FilmRollEntity?> = dao.observeActiveRoll()

    fun observeRollById(rollId: String): Flow<FilmRollEntity?> = dao.observeRollById(rollId)

    /**
     * Enforces the 9:00 AM darkroom lock at the data layer unless PIN-verified
     * Instant Shot-to-Photo is enabled in Developer Mode.
     */
    fun observeUnlockedPhotos(rollId: String): Flow<List<FilmPhotoEntity>> {
        return combine(
            dao.observeRollById(rollId),
            dao.observePhotosForRoll(rollId),
            preferences.instantShotToPhotoEnabled
        ) { roll, photos, instantBypass ->
            if (roll != null && (roll.isUnlocked(System.currentTimeMillis()) || instantBypass)) {
                photos
            } else {
                emptyList()
            }
        }
    }

    suspend fun getUnlockedPhotos(rollId: String): List<FilmPhotoEntity> = withContext(Dispatchers.IO) {
        val roll = dao.getRollById(rollId) ?: return@withContext emptyList()
        val instantBypass = preferences.instantShotToPhotoEnabled.first()
        if (!roll.isUnlocked(System.currentTimeMillis()) && !instantBypass) {
            return@withContext emptyList()
        }
        dao.getPhotosForRoll(rollId)
    }

    suspend fun ensureInitialRollExists() = withContext(Dispatchers.IO) {
        quotaManager.syncWeeklyRolloverIfNeeded()
        captureMutex.withLock {
            if (dao.getRollCount() == 0) {
                val initialRoll = FilmRollEntity(
                    rollId = UUID.randomUUID().toString(),
                    rollNumber = 1,
                    filmStock = FilmStock.WARM_DAYLIGHT_400,
                    shotCount = 0,
                    maxShots = FilmRollEntity.MAX_ROLL_SHOTS,
                    status = RollStatus.ACTIVE,
                    createdAt = System.currentTimeMillis(),
                    frameStyle = FilmStock.WARM_DAYLIGHT_400.defaultFrameStyle
                )
                dao.insertRoll(initialRoll)
            }
        }
    }

    suspend fun loadNewRoll(
        filmStock: FilmStock,
        frameStyle: PrintFrameStyle = filmStock.defaultFrameStyle
    ): FilmRollEntity = withContext(Dispatchers.IO) {
        captureMutex.withLock {
            val instantBypass = preferences.instantShotToPhotoEnabled.first()
            val unlockAll = preferences.unlockAllCameras.first()
            val currentActive = dao.getActiveRoll()
            if (currentActive != null) {
                if (currentActive.shotCount == 0) {
                    val updated = currentActive.copy(
                        filmStock = filmStock,
                        frameStyle = frameStyle
                    )
                    dao.updateRoll(updated)
                    return@withLock updated
                } else {
                    sealRollInternal(currentActive, instantDevelop = instantBypass)
                }
            }

            if (!instantBypass && !unlockAll) {
                quotaManager.tryConsumeRollFromQuota()
            }

            val nextNumber = dao.getNextRollNumber()
            val newRoll = FilmRollEntity(
                rollId = UUID.randomUUID().toString(),
                rollNumber = nextNumber,
                filmStock = filmStock,
                shotCount = 0,
                maxShots = FilmRollEntity.MAX_ROLL_SHOTS,
                status = RollStatus.ACTIVE,
                createdAt = System.currentTimeMillis(),
                frameStyle = frameStyle
            )
            dao.insertRoll(newRoll)
            newRoll
        }
    }

    suspend fun updateActiveRollFrameStyle(frameStyle: PrintFrameStyle) = withContext(Dispatchers.IO) {
        captureMutex.withLock {
            val active = dao.getActiveRoll() ?: return@withLock
            dao.updateRoll(active.copy(frameStyle = frameStyle))
        }
    }

    suspend fun captureBurstAndProcessPhoto(
        burstBatch: BurstCaptureManager.BurstCaptureBatch,
        isFrontCamera: Boolean,
        dateStampEnabled: Boolean
    ): CaptureOutcome = withContext(Dispatchers.IO) {
        captureMutex.withLock {
            val activeRoll = dao.getActiveRoll() ?: return@withLock CaptureOutcome.RollFullOrLocked
            if (activeRoll.status != RollStatus.ACTIVE || activeRoll.shotCount >= activeRoll.maxShots) {
                return@withLock CaptureOutcome.RollFullOrLocked
            }
            if (burstBatch.frames.isEmpty()) {
                return@withLock CaptureOutcome.Error("Camera returned no frames")
            }

            val nextShotNumber = activeRoll.shotCount + 1
            val capturedAt = System.currentTimeMillis()
            val instantBypass = preferences.instantShotToPhotoEnabled.first()

            val rollDir = File(context.filesDir, "rolls/${activeRoll.rollId}").apply {
                if (!exists()) mkdirs()
            }
            val outputFile = File(
                rollDir,
                "frame_${nextShotNumber.toString().padStart(2, '0')}.jpg"
            )
            val burstDir = File(
                rollDir,
                "burst_${nextShotNumber.toString().padStart(2, '0')}"
            )

            try {
                val samples = burstAnalyzer.analyzeFrames(burstBatch.frames)
                if (samples.isEmpty()) {
                    return@withLock CaptureOutcome.Error("Failed to decode captured burst frames")
                }

                val mergeResult = burstMerger.mergeBurst(
                    samples = samples,
                    isFrontCamera = isFrontCamera,
                    captureLatencyMs = burstBatch.latencyMs
                )

                effectProcessor.applyEffectAndSave(
                    sourceBitmap = mergeResult.mergedBitmap,
                    filmStock = activeRoll.filmStock,
                    frameStyle = activeRoll.frameStyle,
                    dateStampEnabled = dateStampEnabled,
                    capturedAtMillis = capturedAt,
                    shotNumber = nextShotNumber,
                    outputFile = outputFile,
                    recycleSource = true
                )

                val savedDebugInfos = saveBurstAlternates(
                    frames = burstBatch.frames,
                    scoreInfos = mergeResult.frameScores,
                    burstDir = burstDir,
                    isFrontCamera = isFrontCamera
                )

                val metadataJson = BurstMetadataSerializer.encode(
                    captureLatencyMs = mergeResult.captureLatencyMs,
                    mergeNote = mergeResult.mergeNote,
                    frames = savedDebugInfos
                )

                val photoEntity = FilmPhotoEntity(
                    photoId = UUID.randomUUID().toString(),
                    rollId = activeRoll.rollId,
                    shotNumber = nextShotNumber,
                    filePath = outputFile.absolutePath,
                    capturedAt = capturedAt,
                    burstMetadataJson = metadataJson,
                    selectedBurstIndex = mergeResult.bestFrameIndex,
                    wasBurstMerged = mergeResult.wasMerged
                )
                dao.insertPhoto(photoEntity)

                val unlockedFromShot = quotaManager.recordShotCaptured(
                    filmStock = activeRoll.filmStock,
                    capturedAtMillis = capturedAt
                ).toMutableList()

                val isLastShot = nextShotNumber >= activeRoll.maxShots
                val updatedRoll = if (isLastShot) {
                    val sealed = activeRoll.copy(shotCount = nextShotNumber)
                    val finalized = sealRollInternal(sealed, instantDevelop = instantBypass)
                    if (finalized.status == RollStatus.DEVELOPED) {
                        unlockedFromShot.addAll(
                            quotaManager.recordRollDeveloped(finalized.shotCount, finalized.maxShots)
                        )
                    }
                    finalized
                } else {
                    val progressed = activeRoll.copy(shotCount = nextShotNumber)
                    dao.updateRoll(progressed)
                    progressed
                }

                CaptureOutcome.ShotSaved(
                    roll = updatedRoll,
                    rollCompleted = isLastShot,
                    captureLatencyMs = mergeResult.captureLatencyMs,
                    frameScores = savedDebugInfos,
                    bestFrameIndex = mergeResult.bestFrameIndex,
                    mergeNote = mergeResult.mergeNote,
                    newlyUnlockedMilestones = unlockedFromShot
                )
            } catch (e: Exception) {
                if (outputFile.exists()) outputFile.delete()
                if (burstDir.exists()) burstDir.deleteRecursively()
                CaptureOutcome.Error(e.message ?: "Failed to process film frame")
            }
        }
    }

    private fun saveBurstAlternates(
        frames: List<RawBurstCapture>,
        scoreInfos: List<BurstFrameDebugInfo>,
        burstDir: File,
        isFrontCamera: Boolean
    ): List<BurstFrameDebugInfo> {
        if (frames.size <= 1) return scoreInfos
        burstDir.mkdirs()
        return scoreInfos.map { info ->
            val raw = frames.firstOrNull { it.index == info.index }
            if (raw == null) {
                info
            } else {
                val altFile = File(burstDir, "alt_${info.index}.jpg")
                val decoded = BurstMerger.decodeOrientedBitmap(
                    jpegBytes = raw.jpegBytes,
                    fallbackRotationDegrees = raw.rotationDegrees,
                    mirrorHorizontal = isFrontCamera,
                    maxDimension = 1280
                )
                if (decoded != null) {
                    FileOutputStream(altFile).use { out ->
                        decoded.compress(Bitmap.CompressFormat.JPEG, 86, out)
                        out.flush()
                    }
                    decoded.recycle()
                    info.copy(alternateFilePath = altFile.absolutePath)
                } else {
                    info
                }
            }
        }
    }

    suspend fun swapBestBurstShot(
        photoId: String,
        targetBurstIndex: Int,
        dateStampEnabled: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        captureMutex.withLock {
            val photo = dao.getPhotoById(photoId) ?: return@withLock false
            val roll = dao.getRollById(photo.rollId) ?: return@withLock false
            val metadata = BurstMetadataSerializer.decode(photo.burstMetadataJson) ?: return@withLock false
            val targetFrame = metadata.frames.firstOrNull { it.index == targetBurstIndex }
                ?: return@withLock false
            val altPath = targetFrame.alternateFilePath ?: return@withLock false
            val altFile = File(altPath)
            if (!altFile.exists()) return@withLock false

            val rollDir = File(context.filesDir, "rolls/${roll.rollId}").apply { mkdirs() }
            val newOutput = File(
                rollDir,
                "frame_${photo.shotNumber.toString().padStart(2, '0')}_b${targetBurstIndex}_${System.currentTimeMillis()}.jpg"
            )
            effectProcessor.reprocessAlternateJpeg(
                alternateJpegFile = altFile,
                filmStock = roll.filmStock,
                frameStyle = roll.frameStyle,
                dateStampEnabled = dateStampEnabled,
                capturedAtMillis = photo.capturedAt,
                shotNumber = photo.shotNumber,
                outputFile = newOutput
            )

            val oldFile = File(photo.filePath)
            if (oldFile.exists() && oldFile.absolutePath != newOutput.absolutePath) {
                oldFile.delete()
            }

            dao.updatePhoto(
                photo.copy(
                    filePath = newOutput.absolutePath,
                    selectedBurstIndex = targetBurstIndex,
                    wasBurstMerged = false
                )
            )
            true
        }
    }

    suspend fun sealRollEarly(rollId: String): FilmRollEntity? = withContext(Dispatchers.IO) {
        captureMutex.withLock {
            val roll = dao.getRollById(rollId) ?: return@withLock null
            if (roll.status != RollStatus.ACTIVE || roll.shotCount <= 0) {
                return@withLock null
            }
            val instantBypass = preferences.instantShotToPhotoEnabled.first()
            val sealed = sealRollInternal(roll, instantDevelop = instantBypass)
            if (sealed.status == RollStatus.DEVELOPED) {
                quotaManager.recordRollDeveloped(sealed.shotCount, sealed.maxShots)
            }
            sealed
        }
    }

    private suspend fun sealRollInternal(
        roll: FilmRollEntity,
        instantDevelop: Boolean
    ): FilmRollEntity {
        val now = System.currentTimeMillis()
        if (instantDevelop) {
            val developed = roll.copy(
                status = RollStatus.DEVELOPED,
                sealedAt = now,
                unlockTimestamp = now
            )
            dao.updateRoll(developed)
            scheduler.cancelScheduledNotification(developed.rollId)
            return developed
        }

        val unlockAt = calculateNext9AmRevealMillis(now)
        val sealed = roll.copy(
            status = RollStatus.DEVELOPING,
            sealedAt = now,
            unlockTimestamp = unlockAt
        )
        dao.updateRoll(sealed)
        scheduler.scheduleRollUnlockNotification(
            rollId = sealed.rollId,
            rollNumber = sealed.rollNumber,
            filmStockName = sealed.filmStock.displayName,
            shotCount = sealed.shotCount,
            unlockTimestamp = unlockAt
        )
        return sealed
    }

    suspend fun forceDevelopAllPendingRolls(): Int = withContext(Dispatchers.IO) {
        captureMutex.withLock {
            val now = System.currentTimeMillis()
            var count = 0
            val developing = dao.getDevelopingRolls()
            for (roll in developing) {
                val developed = roll.copy(
                    status = RollStatus.DEVELOPED,
                    sealedAt = roll.sealedAt ?: now,
                    unlockTimestamp = now
                )
                dao.updateRoll(developed)
                scheduler.cancelScheduledNotification(roll.rollId)
                quotaManager.recordRollDeveloped(developed.shotCount, developed.maxShots)
                count++
            }
            val active = dao.getActiveRoll()
            if (active != null && active.shotCount > 0) {
                val developed = active.copy(
                    status = RollStatus.DEVELOPED,
                    sealedAt = now,
                    unlockTimestamp = now
                )
                dao.updateRoll(developed)
                scheduler.cancelScheduledNotification(active.rollId)
                quotaManager.recordRollDeveloped(developed.shotCount, developed.maxShots)
                count++
            }
            count
        }
    }

    suspend fun syncUnlockedRolls() = withContext(Dispatchers.IO) {
        quotaManager.syncWeeklyRolloverIfNeeded()
        val now = System.currentTimeMillis()
        val developingRolls = dao.getDevelopingRolls()
        for (roll in developingRolls) {
            val unlockAt = roll.unlockTimestamp ?: continue
            if (now >= unlockAt) {
                dao.updateRoll(roll.copy(status = RollStatus.DEVELOPED))
                quotaManager.recordRollDeveloped(roll.shotCount, roll.maxShots)
            }
        }
    }

    suspend fun markRollDevelopedIfReady(rollId: String): FilmRollEntity? = withContext(Dispatchers.IO) {
        val roll = dao.getRollById(rollId) ?: return@withContext null
        val now = System.currentTimeMillis()
        val unlockAt = roll.unlockTimestamp ?: return@withContext roll
        if (roll.status == RollStatus.DEVELOPING && now >= unlockAt) {
            val updated = roll.copy(status = RollStatus.DEVELOPED)
            dao.updateRoll(updated)
            quotaManager.recordRollDeveloped(updated.shotCount, updated.maxShots)
            updated
        } else {
            roll
        }
    }

    /**
     * Deletes a roll from any state (ACTIVE, DEVELOPING, or DEVELOPED):
     * 1) Cancels any WorkManager job,
     * 2) Deletes Room roll & photo records,
     * 3) Recursively deletes raw/burst/developed files in internal storage,
     * 4) Automatically loads a fresh roll if the deleted roll was active and quota permits.
     */
    suspend fun deleteRoll(rollId: String): FilmRollEntity? = withContext(Dispatchers.IO) {
        captureMutex.withLock {
            val existing = dao.getRollById(rollId) ?: return@withLock null
            val wasActive = existing.status == RollStatus.ACTIVE

            scheduler.cancelScheduledNotification(rollId)
            dao.deleteRoll(rollId)

            val rollDir = File(context.filesDir, "rolls/$rollId")
            if (rollDir.exists()) {
                rollDir.deleteRecursively()
            }

            if (wasActive && dao.getActiveRoll() == null) {
                val instantBypass = preferences.instantShotToPhotoEnabled.first()
                val unlockAll = preferences.unlockAllCameras.first()
                val canAutoLoad = instantBypass || unlockAll || quotaManager.hasAvailableQuota()
                if (canAutoLoad) {
                    val nextNum = dao.getNextRollNumber()
                    val replacement = FilmRollEntity(
                        rollId = UUID.randomUUID().toString(),
                        rollNumber = nextNum,
                        filmStock = existing.filmStock,
                        shotCount = 0,
                        maxShots = FilmRollEntity.MAX_ROLL_SHOTS,
                        status = RollStatus.ACTIVE,
                        createdAt = System.currentTimeMillis(),
                        frameStyle = existing.frameStyle
                    )
                    dao.insertRoll(replacement)
                    return@withLock replacement
                }
            }
            null
        }
    }

    suspend fun deleteSinglePhoto(photoId: String): Boolean = withContext(Dispatchers.IO) {
        captureMutex.withLock {
            val photo = dao.getPhotoById(photoId) ?: return@withLock false
            val file = File(photo.filePath)
            if (file.exists()) file.delete()

            val burstDir = File(
                context.filesDir,
                "rolls/${photo.rollId}/burst_${photo.shotNumber.toString().padStart(2, '0')}"
            )
            if (burstDir.exists()) burstDir.deleteRecursively()

            dao.deletePhotoById(photoId)

            val roll = dao.getRollById(photo.rollId)
            if (roll != null && roll.shotCount > 0) {
                val remainingCount = dao.getPhotosForRoll(roll.rollId).size
                dao.updateRoll(roll.copy(shotCount = remainingCount))
            }
            true
        }
    }

    companion object {
        /**
         * Schedules darkroom reveal for 9:00 AM (LocalTime.of(9, 0)),
         * enforcing a minimum 6-hour development window.
         */
        fun calculateNext9AmRevealMillis(
            nowMillis: Long = System.currentTimeMillis(),
            zoneId: ZoneId = ZoneId.systemDefault()
        ): Long {
            val nowZoned = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
            val minUnlockZoned = nowZoned.plusHours(6)
            var candidate = nowZoned.toLocalDate()
                .atTime(LocalTime.of(9, 0))
                .atZone(zoneId)
            while (candidate.isBefore(minUnlockZoned)) {
                candidate = candidate.plusDays(1)
            }
            return candidate.toInstant().toEpochMilli()
        }
    }
}
