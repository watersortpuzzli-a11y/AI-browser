package com.example.domain

import com.example.data.local.QueueItemEntity
import com.example.data.local.WorkflowRuleEntity
import com.example.data.model.QueueItemState
import com.example.data.model.WorkflowMode
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

data class StepOutcome(
    val nextState: QueueItemState,
    val statusCode: Int?,
    val delayUsedMs: Long,
    val nextEligibleAtMs: Long,
    val stopReason: String = "",
    val isBlockOrChallenge: Boolean = false,
    val shouldTripBreaker: Boolean = false,
    val newConsecutiveErrors: Int = 0
)

/**
 * Pure state-machine calculation engine for jitter delays, exponential backoff,
 * daily quota safety checks, override detection, and circuit-breaker tripping.
 */
object QueueEngine {
    const val MAX_BACKOFF_MS: Long = 30L * 60L * 1000L // 30 minutes cap
    const val BASE_BACKOFF_MS: Long = 30L * 1000L // 30 seconds base
    const val MAX_ITEM_ATTEMPTS: Int = 3

    fun computeJitterDelayMs(
        minJitterSec: Int,
        maxJitterSec: Int,
        random: Random = Random.Default
    ): Long {
        val safeMin = minJitterSec.coerceAtLeast(1)
        val safeMax = maxJitterSec.coerceAtLeast(safeMin)
        if (safeMin == safeMax) return safeMin * 1000L
        val pickedSec = random.nextInt(safeMin, safeMax + 1)
        return pickedSec * 1000L
    }

    fun computeBackoffMs(
        attemptCount: Int,
        statusCode: Int? = null,
        baseBackoffMs: Long = BASE_BACKOFF_MS,
        maxBackoffMs: Long = MAX_BACKOFF_MS
    ): Long {
        val safeAttempt = attemptCount.coerceAtLeast(1)
        val statusMultiplier = when (statusCode) {
            429 -> 2.0
            403 -> 3.0
            else -> 1.0
        }
        val exponent = (safeAttempt - 1).coerceAtMost(8)
        val raw = (baseBackoffMs * 2.0.pow(exponent) * statusMultiplier).toLong()
        return min(raw, maxBackoffMs).coerceAtLeast(baseBackoffMs)
    }

    fun isQuotaReached(rule: WorkflowRuleEntity): Boolean =
        rule.dailyCompletedCount >= rule.dailyCap.coerceAtLeast(0)

    fun requiresOverrideWarning(mode: WorkflowMode, rule: WorkflowRuleEntity): Boolean =
        rule.dailyCap > mode.safeMaxDailyCap ||
            rule.minJitterSec < mode.safeMinDelaySec ||
            rule.circuitBreakerLimit > 5

    fun isBlockStatus(statusCode: Int?): Boolean =
        statusCode == 401 || statusCode == 403 || statusCode == 429

    fun isEligibleToRun(item: QueueItemEntity, nowMs: Long): Boolean {
        val state = runCatching { QueueItemState.valueOf(item.state) }.getOrNull() ?: return false
        return when (state) {
            QueueItemState.PENDING -> true
            QueueItemState.COOLDOWN -> item.nextEligibleAtMs <= nowMs
            else -> false
        }
    }

    fun evaluateTransition(
        item: QueueItemEntity,
        rule: WorkflowRuleEntity,
        statusCode: Int?,
        isChallengeDetected: Boolean,
        currentConsecutiveErrors: Int,
        nowMs: Long,
        random: Random = Random.Default
    ): StepOutcome {
        val attemptsAfter = item.attemptCount + 1

        if (isChallengeDetected || isBlockStatus(statusCode)) {
            val newConsecutive = currentConsecutiveErrors + 1
            val limit = rule.circuitBreakerLimit.coerceAtLeast(1)
            val trip = newConsecutive >= limit
            val reason = when {
                isChallengeDetected -> "Login or captcha challenge detected"
                statusCode == 401 -> "HTTP 401 Unauthorized — sign-in required"
                statusCode == 403 -> "HTTP 403 Forbidden — action blocked"
                statusCode == 429 -> "HTTP 429 Rate limited — backing off"
                else -> "Action blocked"
            }
            val backoff = computeBackoffMs(attemptsAfter, statusCode)
            val nextState = if (trip || isChallengeDetected || statusCode == 401 || attemptsAfter >= MAX_ITEM_ATTEMPTS) {
                QueueItemState.NEEDS_USER
            } else {
                QueueItemState.COOLDOWN
            }
            return StepOutcome(
                nextState = nextState,
                statusCode = statusCode,
                delayUsedMs = backoff,
                nextEligibleAtMs = if (nextState == QueueItemState.COOLDOWN) nowMs + backoff else 0L,
                stopReason = if (trip) "Circuit breaker tripped ($newConsecutive/$limit): $reason" else reason,
                isBlockOrChallenge = true,
                shouldTripBreaker = trip,
                newConsecutiveErrors = newConsecutive
            )
        }

        if (statusCode != null && statusCode in 500..599) {
            val backoff = computeBackoffMs(attemptsAfter, statusCode)
            val nextState = if (attemptsAfter >= MAX_ITEM_ATTEMPTS) QueueItemState.NEEDS_USER else QueueItemState.COOLDOWN
            return StepOutcome(
                nextState = nextState,
                statusCode = statusCode,
                delayUsedMs = backoff,
                nextEligibleAtMs = if (nextState == QueueItemState.COOLDOWN) nowMs + backoff else 0L,
                stopReason = "HTTP $statusCode transient error — retrying after cooldown",
                isBlockOrChallenge = false,
                shouldTripBreaker = false,
                newConsecutiveErrors = currentConsecutiveErrors
            )
        }

        val jitter = computeJitterDelayMs(rule.minJitterSec, rule.maxJitterSec, random)
        return StepOutcome(
            nextState = QueueItemState.DONE,
            statusCode = statusCode ?: 200,
            delayUsedMs = jitter,
            nextEligibleAtMs = 0L,
            stopReason = "",
            isBlockOrChallenge = false,
            shouldTripBreaker = false,
            newConsecutiveErrors = 0
        )
    }
}
