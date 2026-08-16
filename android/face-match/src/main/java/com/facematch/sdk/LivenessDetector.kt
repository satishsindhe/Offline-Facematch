package com.facematch.sdk

import kotlin.math.abs

enum class LivenessAction(val wireName: String, val instruction: String) {
    CIRCLE("circle", "Slowly move your head clockwise around the circle"),
    // Retained for callers that explicitly request the legacy challenges.
    LEFT("left", "Turn your head slightly left"),
    RIGHT("right", "Turn your head slightly right"),
    UP("up", "Look slightly up"),
    DOWN("down", "Look slightly down"),
    BLINK("blink", "Blink once naturally")
}

data class LivenessProgress(
    val currentAction: LivenessAction?,
    val completedActions: List<LivenessAction>,
    val isComplete: Boolean,
    val instruction: String,
    val cueAction: LivenessAction? = null,
    /** Current checkpoint in the clockwise circle, used only by the native overlay. */
    val circleStage: Int = 0,
    /** Clockwise ring completion in the inclusive range 0..1. */
    val circleProgress: Float = 0f
)

/**
 * Deterministic active-liveness state machine. The default challenge is one
 * continuous, paced clockwise head circuit followed by an open -> closed ->
 * open blink. The reopened-eye frame completes liveness and is therefore the
 * frame from which automatic capture is requested.
 */
class LivenessDetector {
    private var actions = DEFAULT_ACTIONS
    private var currentIndex = 0
    private var needsNeutral = true
    private var stableFrames = 0
    private var neutralFrames = 0
    private var blinkClosedDetected = false
    private var circleStage = 0
    private var circleStageStartedAtMs = 0L
    private var circleProgressValue = 0f

    fun reset(requested: List<String>? = null): LivenessProgress {
        actions = requested
            ?.mapNotNull { name -> LivenessAction.entries.firstOrNull { it.wireName == name.lowercase() } }
            ?.distinct()
            ?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_ACTIONS
        currentIndex = 0
        needsNeutral = true
        stableFrames = 0
        neutralFrames = 0
        blinkClosedDetected = false
        circleStage = 0
        circleStageStartedAtMs = 0L
        circleProgressValue = 0f
        return progress("Slowly follow the dot with your head")
    }

    fun update(frame: FaceFrameResult): LivenessProgress {
        if (!frame.hasFace) {
            pauseCurrentSignal()
            return progress("Place your face inside the circle")
        }
        if (frame.hasMultipleFaces) {
            resetAllProgress()
            return progress("Multiple faces detected • Only one person is allowed")
        }
        when (frame.antiSpoof?.status) {
            AntiSpoofStatus.REAL -> Unit
            AntiSpoofStatus.SPOOF -> {
                pauseCurrentSignal()
                return progress("Hold steady while we verify your face")
            }
            AntiSpoofStatus.ERROR -> {
                resetAllProgress()
                return progress("Anti-spoof unavailable • Capture blocked")
            }
            null -> {
                pauseCurrentSignal()
                return progress("Hold steady while we verify your face")
            }
        }
        if (currentIndex >= actions.size) return progress("✓ Liveness complete • Capturing")
        if (!frame.isPositioned) {
            pauseCurrentSignal()
            return progress("Keep your face near the center")
        }
        if (abs(frame.roll) > 25f) {
            pauseCurrentSignal()
            return progress("Keep your head upright")
        }

        val leftEye = frame.leftEyeOpenProbability
        val rightEye = frame.rightEyeOpenProbability
        val eyesOpen = (leftEye ?: 1f) >= EYE_OPEN_THRESHOLD &&
            (rightEye ?: 1f) >= EYE_OPEN_THRESHOLD
        val eyesClosed = leftEye != null && rightEye != null &&
            leftEye <= EYE_CLOSED_MAXIMUM && rightEye <= EYE_CLOSED_MAXIMUM &&
            (leftEye + rightEye) / 2f <= EYE_CLOSED_AVERAGE
        val neutral = abs(frame.yaw) < NEUTRAL_DEGREES &&
            abs(frame.pitch) < NEUTRAL_DEGREES && eyesOpen

        if (needsNeutral) {
            neutralFrames = if (neutral) neutralFrames + 1 else 0
            if (neutralFrames >= REQUIRED_STABLE_FRAMES) {
                needsNeutral = false
                neutralFrames = 0
                circleStageStartedAtMs = nowMs()
            }
            return if (needsNeutral) {
                progress("Look straight at the camera")
            } else {
                progress(actionInstruction(actions[currentIndex]), actions[currentIndex])
            }
        }

        return when (val action = actions[currentIndex]) {
            LivenessAction.CIRCLE -> updateCircle(frame, neutral)
            LivenessAction.BLINK -> updateBlink(eyesOpen, eyesClosed, neutral, action)
            else -> updateLegacyDirection(frame, action)
        }
    }

    fun isComplete(): Boolean = currentIndex >= actions.size

    private fun updateCircle(frame: FaceFrameResult, neutral: Boolean): LivenessProgress {
        val matches = when (circleStage) {
            0, 4 -> frame.pitch >= CIRCLE_PITCH_DEGREES
            1 -> frame.yaw <= -CIRCLE_YAW_DEGREES
            2 -> frame.pitch <= -CIRCLE_PITCH_DEGREES
            3 -> frame.yaw >= CIRCLE_YAW_DEGREES
            else -> neutral
        }
        circleProgressValue = maxOf(circleProgressValue, circleProgress(frame))
        stableFrames = if (matches) stableFrames + 1 else 0
        val stageOldEnough = nowMs() - circleStageStartedAtMs >= MIN_CIRCLE_STAGE_MS
        if (stableFrames >= REQUIRED_STABLE_FRAMES && stageOldEnough) {
            circleStage++
            stableFrames = 0
            circleStageStartedAtMs = nowMs()
            circleProgressValue = completedStageProgress(circleStage)
            if (circleStage > LAST_CIRCLE_STAGE) return completeCurrentAction()
        }
        return progress(
            circleInstruction(),
            LivenessAction.CIRCLE,
            circleProgressValue
        )
    }

    private fun updateBlink(
        eyesOpen: Boolean,
        eyesClosed: Boolean,
        neutral: Boolean,
        action: LivenessAction
    ): LivenessProgress {
        if (!blinkClosedDetected) {
            if (eyesClosed) {
                blinkClosedDetected = true
                stableFrames = 0
                return progress("Open your eyes and look straight", action)
            }
            return progress(actionInstruction(action), action)
        }

        // Do not capture on the first reopened-eye frame. Landmark locations
        // fluctuate during a blink and a single frame can still contain motion
        // blur or a turned head. Waiting for a few neutral, open-eye frames
        // makes the high-resolution identity crop substantially more repeatable.
        stableFrames = if (eyesOpen && neutral) stableFrames + 1 else 0
        if (stableFrames >= FINAL_CAPTURE_STABLE_FRAMES) return completeCurrentAction()
        return progress(
            if (eyesOpen) "Hold still and look straight" else "Open your eyes and look straight",
            action
        )
    }

    private fun updateLegacyDirection(
        frame: FaceFrameResult,
        action: LivenessAction
    ): LivenessProgress {
        val matches = when (action) {
            // The preview is mirrored, so these signs follow the user's screen direction.
            LivenessAction.LEFT -> frame.yaw >= CIRCLE_YAW_DEGREES
            LivenessAction.RIGHT -> frame.yaw <= -CIRCLE_YAW_DEGREES
            LivenessAction.UP -> frame.pitch >= CIRCLE_PITCH_DEGREES
            LivenessAction.DOWN -> frame.pitch <= -CIRCLE_PITCH_DEGREES
            LivenessAction.CIRCLE, LivenessAction.BLINK -> false
        }
        stableFrames = if (matches) stableFrames + 1 else 0
        if (stableFrames >= REQUIRED_STABLE_FRAMES) return completeCurrentAction()
        return progress(actionInstruction(action), action)
    }

    private fun completeCurrentAction(): LivenessProgress {
        val completed = actions[currentIndex]
        currentIndex++
        stableFrames = 0
        neutralFrames = 0
        blinkClosedDetected = false
        circleStage = 0
        circleStageStartedAtMs = 0L
        circleProgressValue = 0f
        needsNeutral = currentIndex < actions.size
        return if (currentIndex >= actions.size) {
            progress("✓ Liveness complete • Capturing")
        } else if (completed == LivenessAction.CIRCLE) {
            progress("Look straight, then blink once")
        } else {
            progress("✓ ${completed.wireName.replaceFirstChar { it.uppercase() }} done • Face forward")
        }
    }

    /** Preserve completed circle checkpoints across brief tracking misses. */
    private fun pauseCurrentSignal() {
        stableFrames = 0
        neutralFrames = 0
        blinkClosedDetected = false
    }

    private fun resetCurrentSignal() {
        pauseCurrentSignal()
        circleStage = 0
        circleStageStartedAtMs = 0L
        circleProgressValue = 0f
        needsNeutral = true
    }

    private fun resetAllProgress() {
        currentIndex = 0
        resetCurrentSignal()
    }

    private fun circleInstruction(): String = when (circleStage) {
        0 -> "Gently look up"
        1 -> "Gently look right"
        2 -> "Gently look down"
        3 -> "Gently look left"
        4 -> "Gently look up"
        else -> "Look straight at the camera"
    }

    private fun circleProgress(frame: FaceFrameResult): Float {
        fun fraction(value: Float, threshold: Float) = (value / threshold).coerceIn(0f, 1f)
        return when (circleStage) {
            // Reaching the initial top checkpoint positions the user at the
            // beginning of the ring; filling begins as they move clockwise.
            0 -> 0f
            1 -> 0.25f * fraction(-frame.yaw, CIRCLE_YAW_DEGREES)
            2 -> 0.25f + 0.25f * fraction(-frame.pitch, CIRCLE_PITCH_DEGREES)
            3 -> 0.50f + 0.25f * fraction(frame.yaw, CIRCLE_YAW_DEGREES)
            4 -> 0.75f + 0.25f * fraction(frame.pitch, CIRCLE_PITCH_DEGREES)
            else -> 1f
        }
    }

    private fun completedStageProgress(stage: Int): Float = when (stage) {
        0, 1 -> 0f
        2 -> 0.25f
        3 -> 0.50f
        4 -> 0.75f
        else -> 1f
    }

    private fun actionInstruction(action: LivenessAction): String = when (action) {
        LivenessAction.CIRCLE -> circleInstruction()
        LivenessAction.BLINK -> action.instruction
        else -> "Step ${currentIndex + 1}/${actions.size} • ${action.instruction}"
    }

    private fun progress(
        instruction: String,
        cueAction: LivenessAction? = null,
        circleProgress: Float = circleProgressValue
    ) = LivenessProgress(
        currentAction = actions.getOrNull(currentIndex),
        completedActions = actions.take(currentIndex),
        isComplete = currentIndex >= actions.size,
        instruction = instruction,
        cueAction = cueAction,
        circleStage = circleStage,
        circleProgress = circleProgress.coerceIn(0f, 1f)
    )

    private fun nowMs(): Long = System.nanoTime() / 1_000_000L

    private companion object {
        val DEFAULT_ACTIONS = listOf(LivenessAction.CIRCLE, LivenessAction.BLINK)
        const val REQUIRED_STABLE_FRAMES = 1
        const val MIN_CIRCLE_STAGE_MS = 250L
        const val CIRCLE_YAW_DEGREES = 10f
        const val CIRCLE_PITCH_DEGREES = 8f
        const val NEUTRAL_DEGREES = 14f
        const val EYE_OPEN_THRESHOLD = 0.50f
        const val EYE_CLOSED_MAXIMUM = 0.62f
        const val EYE_CLOSED_AVERAGE = 0.48f
        const val FINAL_CAPTURE_STABLE_FRAMES = 3
        const val LAST_CIRCLE_STAGE = 5
    }
}
