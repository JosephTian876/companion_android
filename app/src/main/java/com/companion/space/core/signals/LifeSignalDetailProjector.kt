package com.companion.space.core.signals

import com.companion.space.core.model.LifeSignalCardPayload
import com.companion.space.core.model.LifeSignalDetailLevel
import com.companion.space.core.model.PrivacySettings

/**
 * Projects an [ExtractedLifeSignal] into an outbound [LifeSignalCardPayload] strictly honoring
 * the user's chosen [LifeSignalDetailLevel] and TTL / persistence settings:
 *
 * 1. [LifeSignalDetailLevel.FULL_RAW]: full raw title/text + every extracted field untouched.
 * 2. [LifeSignalDetailLevel.RICH_COMPANION]: compact structured extraction keeping ALL human-warmth
 *    details (`05车12A`, `8B检票口`, `A218`, parcel code, destination, store, plate tail, seat, ETA).
 * 3. [LifeSignalDetailLevel.BALANCED] (default): keeps rich companion details while masking
 *    ID card numbers & full payment amounts.
 * 4. [LifeSignalDetailLevel.MINIMAL]: enum stage & ETA bucket only.
 */
object LifeSignalDetailProjector {

    private val ID_CARD_18_REGEX = Regex("""(?<!\d)([1-9]\d{5}(?:19|20)\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])\d{3}[\dXx])(?!\d)""")
    private val ID_CARD_15_REGEX = Regex("""(?<!\d)([1-9]\d{5}\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])\d{3})(?!\d)""")
    private val PAYMENT_AMOUNT_PREFIX_REGEX = Regex("""(?:¥|￥|RMB\s*|CNY\s*|USD\s*|\$)\s*\d+(?:\.\d{1,2})?""", RegexOption.IGNORE_CASE)
    private val PAYMENT_AMOUNT_SUFFIX_REGEX = Regex("""(?<!\d)\d+(?:\.\d{1,2})?\s*(?:元|人民币|块钱)""")

    fun project(
        signal: ExtractedLifeSignal,
        settings: PrivacySettings,
    ): LifeSignalCardPayload = project(
        signal = signal,
        detailLevel = settings.lifeSignalDetailLevel,
        transientTtlHours = settings.lifeSignalTransientTtlHours,
        persistTransient = settings.lifeSignalPersistTransient,
    )

    fun project(
        signal: ExtractedLifeSignal,
        detailLevel: LifeSignalDetailLevel,
        transientTtlHours: Int = 4,
        persistTransient: Boolean = false,
    ): LifeSignalCardPayload {
        val clampedHours = transientTtlHours.coerceIn(2, 6)
        val ttlSeconds = if (persistTransient) {
            0
        } else if (signal.isTransientCodeCard) {
            clampedHours * 3600
        } else {
            maxOf(clampedHours, 6) * 3600
        }
        val etaBucket = bucketizeEta(signal.etaMinutes)
        val capturedAtSec = if (detailLevel == LifeSignalDetailLevel.MINIMAL) {
            signal.capturedAtMs / 300_000L * 300.0
        } else signal.capturedAtMs / 1000.0
        val safeKey = java.util.UUID.randomUUID().toString()
        if (signal.category == null || signal.category.isSensitiveOptIn) {
            return LifeSignalCardPayload(
                cardKey = safeKey, category = signal.categoryWire, stage = signal.stage, kind = signal.kind,
                appPackage = "", appLabel = "", detailLevel = LifeSignalDetailLevel.MINIMAL.wireValue,
                extractionTier = signal.extractedTier.wireValue, isOngoing = signal.isOngoing,
                capturedAt = signal.capturedAtMs / 300_000L * 300.0, ttlSeconds = clampedHours * 3600, persist = false,
                status = signal.stage, cardType = signal.kind,
            )
        }
        val sourceHint = signal.appLabel.ifBlank { signal.packageName }.takeIf { it.isNotBlank() }

        return when (detailLevel) {
            LifeSignalDetailLevel.FULL_RAW -> LifeSignalCardPayload(
                cardKey = safeKey,
                kind = signal.kind,
                category = signal.categoryWire,
                stage = signal.stage,
                appPackage = signal.packageName,
                appLabel = signal.appLabel,
                detailLevel = detailLevel.wireValue,
                extractionTier = signal.extractedTier.wireValue,
                isOngoing = signal.isOngoing,
                etaMinutes = signal.etaMinutes,
                etaBucket = etaBucket,
                progressPercent = signal.progressPercent,
                destination = signal.destination,
                trainOrFlightNo = signal.trainOrFlightNo,
                carriageSeat = signal.carriageSeat,
                gatePlatform = signal.gatePlatform,
                pickupCode = signal.pickupCode,
                parcelCode = signal.parcelCode,
                storeOrBrand = signal.storeOrBrand,
                plateTail = signal.plateTail,
                movieOrMealSeat = signal.movieOrMealSeat,
                delayMinutes = signal.delayMinutes,
                weatherAlertType = signal.weatherAlertType,
                weatherSeverity = signal.weatherSeverity,
                summary = signal.summary,
                rawTitle = signal.rawTitle.takeIf { it.isNotBlank() },
                rawText = signal.rawText.takeIf { it.isNotBlank() },
                ttlSeconds = ttlSeconds,
                persist = persistTransient,
                capturedAt = capturedAtSec,
                status = signal.stage,
                source = sourceHint,
                cardType = signal.kind,
                progressPct = signal.progressPercent,
            )

            LifeSignalDetailLevel.RICH_COMPANION -> LifeSignalCardPayload(
                cardKey = safeKey,
                kind = signal.kind,
                category = signal.categoryWire,
                stage = signal.stage,
                appPackage = signal.packageName,
                appLabel = signal.appLabel,
                detailLevel = detailLevel.wireValue,
                extractionTier = signal.extractedTier.wireValue,
                isOngoing = signal.isOngoing,
                etaMinutes = signal.etaMinutes,
                etaBucket = etaBucket,
                progressPercent = signal.progressPercent,
                destination = signal.destination,
                trainOrFlightNo = signal.trainOrFlightNo,
                carriageSeat = signal.carriageSeat,
                gatePlatform = signal.gatePlatform,
                pickupCode = signal.pickupCode,
                parcelCode = signal.parcelCode,
                storeOrBrand = signal.storeOrBrand,
                plateTail = signal.plateTail,
                movieOrMealSeat = signal.movieOrMealSeat,
                delayMinutes = signal.delayMinutes,
                weatherAlertType = signal.weatherAlertType,
                weatherSeverity = signal.weatherSeverity,
                summary = signal.summary,
                rawTitle = null,
                rawText = null,
                ttlSeconds = ttlSeconds,
                persist = persistTransient,
                capturedAt = capturedAtSec,
                status = signal.stage,
                source = sourceHint,
                cardType = signal.kind,
                progressPct = signal.progressPercent,
            )

            LifeSignalDetailLevel.BALANCED -> LifeSignalCardPayload(
                cardKey = safeKey,
                kind = signal.kind,
                category = signal.categoryWire,
                stage = signal.stage,
                appPackage = signal.packageName,
                appLabel = signal.appLabel,
                detailLevel = detailLevel.wireValue,
                extractionTier = signal.extractedTier.wireValue,
                isOngoing = signal.isOngoing,
                etaMinutes = signal.etaMinutes,
                etaBucket = etaBucket,
                progressPercent = signal.progressPercent,
                destination = maskBalancedText(signal.destination),
                trainOrFlightNo = signal.trainOrFlightNo,
                carriageSeat = signal.carriageSeat,
                gatePlatform = signal.gatePlatform,
                pickupCode = null,
                parcelCode = null,
                storeOrBrand = maskBalancedText(signal.storeOrBrand),
                plateTail = signal.plateTail,
                movieOrMealSeat = signal.movieOrMealSeat,
                delayMinutes = signal.delayMinutes,
                weatherAlertType = signal.weatherAlertType,
                weatherSeverity = signal.weatherSeverity,
                summary = null,
                rawTitle = null,
                rawText = null,
                ttlSeconds = ttlSeconds,
                persist = persistTransient,
                capturedAt = capturedAtSec,
                status = signal.stage,
                source = sourceHint,
                cardType = signal.kind,
                progressPct = signal.progressPercent,
            )

            LifeSignalDetailLevel.MINIMAL -> LifeSignalCardPayload(
                cardKey = safeKey,
                kind = signal.kind,
                category = signal.categoryWire,
                stage = signal.stage,
                appPackage = "",
                appLabel = "",
                detailLevel = detailLevel.wireValue,
                extractionTier = signal.extractedTier.wireValue,
                isOngoing = signal.isOngoing,
                etaMinutes = null,
                etaBucket = etaBucket,
                progressPercent = null,
                destination = null,
                trainOrFlightNo = null,
                carriageSeat = null,
                gatePlatform = null,
                pickupCode = null,
                parcelCode = null,
                storeOrBrand = null,
                plateTail = null,
                movieOrMealSeat = null,
                delayMinutes = null,
                weatherAlertType = null,
                weatherSeverity = null,
                summary = null,
                rawTitle = null,
                rawText = null,
                ttlSeconds = clampedHours * 3600,
                persist = false,
                capturedAt = capturedAtSec,
                status = signal.stage,
                source = null,
                cardType = signal.kind,
                progressPct = null,
            )
        }
    }

    /**
     * Masks Chinese ID card numbers (18-digit / 15-digit) and full payment amounts while preserving
     * all companion warmth details (seats, gates, pickup/parcel codes, destinations, ETAs).
     */
    fun maskBalancedText(raw: String?): String? {
        if (raw.isNullOrBlank()) return raw
        var out = ID_CARD_18_REGEX.replace(raw, "[证件号已遮蔽]")
        out = ID_CARD_15_REGEX.replace(out, "[证件号已遮蔽]")
        out = PAYMENT_AMOUNT_PREFIX_REGEX.replace(out, "[金额已遮蔽]")
        out = PAYMENT_AMOUNT_SUFFIX_REGEX.replace(out, "[金额已遮蔽]")
        return out
    }

    fun bucketizeEta(etaMinutes: Int?): String? {
        val min = etaMinutes ?: return null
        return when {
            min <= 5 -> "<=5m"
            min <= 15 -> "<=15m"
            min <= 30 -> "<=30m"
            min <= 60 -> "<=60m"
            else -> ">60m"
        }
    }
}
