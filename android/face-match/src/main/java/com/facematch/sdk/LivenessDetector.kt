package com.facematch.sdk

import kotlin.math.abs

enum class LivenessAction(val wireName: String, val instruction: String) {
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
    val cueAction: LivenessAction? = null
)

/**
 * Deterministic active-liveness state machine. Every gesture must start from a
 * neutral pose, which prevents one held pose from satisfying multiple actions.
 * A decisive matching frame completes directional actions immediately. Blink
 * uses an explicit open -> closed -> open transition so a normal short blink
 * is not missed between analysis frames and capture starts with open eyes.
 */
class LivenessDetector {
    private var actions = LivenessAction.entries.toList()
    private var currentIndex = 0
    private var needsNeutral = true
    private var stableFrames = 0
    private var neutralFrames = 0
    private var blinkClosedDetected = false

    fun reset(requested: List<String>? = null): LivenessProgress {
        actions = requested
            ?.mapNotNull { name -> LivenessAction.entries.firstOrNull { it.wireName == name.lowercase() } }
            ?.distinct()
            ?.takeIf { it.isNotEmpty() }
            ?: LivenessAction.entries.toList()
        currentIndex = 0
        needsNeutral = true
        stableFrames = 0
        neutralFrames = 0
        blinkClosedDetected = false
        return progress("Center your face • Steps start automatically")
    }

    fun update(frame: FaceFrameResult): LivenessProgress {
        if (!frame.hasFace) {
            resetCurrentSignal()
            return progress("No face detected • Move into the guide")
        }
        if (frame.hasMultipleFaces) {
            resetAllProgress()
            return progress("Multiple faces detected • Only one person is allowed")
        }
        when (frame.antiSpoof?.status) {
            AntiSpoofStatus.REAL -> Unit
            AntiSpoofStatus.SPOOF -> {
                resetAllProgress()
                return progress("Spoof detected • Use a live face")
            }
            AntiSpoofStatus.ERROR -> {
                resetAllProgress()
                return progress("Anti-spoof unavailable • Capture blocked")
            }
            null -> {
                resetCurrentSignal()
                return progress("Checking live face • Hold still")
            }
        }
        if (currentIndex >= actions.size) return progress("✓ Liveness complete • Hold still")
        if (!frame.isPositioned) {
            resetCurrentSignal()
            return progress("Center your face inside the guide")
        }
        if (abs(frame.roll) > 25f) {
            resetCurrentSignal()
            return progress("Keep your head upright")
        }

        val leftEye = frame.leftEyeOpenProbability
        val rightEye = frame.rightEyeOpenProbability
        val eyesOpen = (leftEye ?: 1f) >= 0.52f && (rightEye ?: 1f) >= 0.52f
        val eyesClosed = leftEye != null && rightEye != null &&
            leftEye <= 0.50f && rightEye <= 0.50f && (leftEye + rightEye) / 2f <= 0.42f
        val neutral = abs(frame.yaw) < 11f && abs(frame.pitch) < 11f && eyesOpen

        if (needsNeutral) {
            neutralFrames = if (neutral) neutralFrames + 1 else 0
            if (neutralFrames >= 1) {
                needsNeutral = false
                neutralFrames = 0
            }
            return if (needsNeutral) {
                progress("Face forward • Next: ${actions[currentIndex].instruction.lowercase()}")
            } else {
                progress(actionInstruction(actions[currentIndex]), actions[currentIndex])
            }
        }

        val action = actions[currentIndex]
        if (action == LivenessAction.BLINK) {
            if (!blinkClosedDetected) {
                if (eyesClosed) {
                    blinkClosedDetected = true
                    return progress("Step ${currentIndex + 1}/${actions.size} • Open your eyes", action)
                }
                return progress(actionInstruction(action), action)
            }

            if (eyesOpen) return completeCurrentAction()
            return progress("Step ${currentIndex + 1}/${actions.size} • Open your eyes", action)
        }

        val matches = when (action) {
            // The preview is mirrored, so these signs follow the user's screen direction.
            LivenessAction.LEFT -> frame.yaw >= 15f
            LivenessAction.RIGHT -> frame.yaw <= -15f
            LivenessAction.UP -> frame.pitch >= 12f
            LivenessAction.DOWN -> frame.pitch <= -12f
            LivenessAction.BLINK -> false
        }

        stableFrames = if (matches) stableFrames + 1 else 0
        if (stableFrames >= 1) return completeCurrentAction()
        return progress(actionInstruction(action), action)
    }

    fun isComplete(): Boolean = currentIndex >= actions.size

    private fun completeCurrentAction(): LivenessProgress {
        val completed = actions[currentIndex]
        currentIndex++
        stableFrames = 0
        neutralFrames = 0
        blinkClosedDetected = false
        needsNeutral = currentIndex < actions.size
        return if (currentIndex >= actions.size) {
            progress("✓ Liveness complete • Hold still")
        } else {
            progress("✓ ${completed.wireName.replaceFirstChar { it.uppercase() }} done • Face forward")
        }
    }

    private fun resetCurrentSignal() {
        stableFrames = 0
        neutralFrames = 0
        blinkClosedDetected = false
        needsNeutral = true
    }

    private fun resetAllProgress() {
        currentIndex = 0
        resetCurrentSignal()
    }

    private fun actionInstruction(action: LivenessAction): String =
        "Step ${currentIndex + 1}/${actions.size} • ${action.instruction}"

    private fun progress(instruction: String, cueAction: LivenessAction? = null) = LivenessProgress(
        currentAction = actions.getOrNull(currentIndex),
        completedActions = actions.take(currentIndex),
        isComplete = currentIndex >= actions.size,
        instruction = instruction,
        cueAction = cueAction
    )
}
