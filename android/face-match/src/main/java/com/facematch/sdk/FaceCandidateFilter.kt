package com.facematch.sdk

import android.graphics.RectF

/**
 * Removes the small, incomplete and overlapping detections that ML Kit can
 * occasionally report around a single high-resolution face. The largest face
 * is the subject; another detection is counted only when it is a credible,
 * spatially distinct second person.
 */
object FaceCandidateFilter {
    fun <T> significant(
        candidates: List<T>,
        bounds: (T) -> RectF,
        hasFullLandmarks: (T) -> Boolean
    ): List<T> {
        if (candidates.isEmpty()) return emptyList()

        val sorted = candidates.sortedByDescending { area(bounds(it)) }
        val primary = sorted.first()
        val primaryBounds = bounds(primary)
        if (!isValid(primaryBounds)) return emptyList()

        val accepted = mutableListOf(primary)
        sorted.drop(1).forEach { candidate ->
            val candidateBounds = bounds(candidate)
            val isCredibleSecondFace =
                isValid(candidateBounds) &&
                    hasFullLandmarks(candidate) &&
                    area(candidateBounds) >= area(primaryBounds) * MIN_SECONDARY_AREA_RATIO &&
                    minSide(candidateBounds) >= minSide(primaryBounds) * MIN_SECONDARY_SIDE_RATIO &&
                    aspectRatio(candidateBounds) in MIN_ASPECT_RATIO..MAX_ASPECT_RATIO &&
                    accepted.none { overlapOverSmaller(candidateBounds, bounds(it)) >= MAX_DUPLICATE_OVERLAP }

            if (isCredibleSecondFace) accepted += candidate
        }
        return accepted
    }

    private fun isValid(rect: RectF): Boolean =
        rect.left.isFinite() && rect.top.isFinite() &&
            rect.right.isFinite() && rect.bottom.isFinite() &&
            rect.width() > 1f && rect.height() > 1f

    private fun area(rect: RectF): Float = rect.width() * rect.height()

    private fun minSide(rect: RectF): Float = minOf(rect.width(), rect.height())

    private fun aspectRatio(rect: RectF): Float = rect.width() / rect.height()

    private fun overlapOverSmaller(first: RectF, second: RectF): Float {
        val intersectionWidth = (minOf(first.right, second.right) -
            maxOf(first.left, second.left)).coerceAtLeast(0f)
        val intersectionHeight = (minOf(first.bottom, second.bottom) -
            maxOf(first.top, second.top)).coerceAtLeast(0f)
        val smallerArea = minOf(area(first), area(second))
        return if (smallerArea <= 0f) 0f else intersectionWidth * intersectionHeight / smallerArea
    }

    private const val MIN_SECONDARY_AREA_RATIO = 0.28f
    private const val MIN_SECONDARY_SIDE_RATIO = 0.45f
    private const val MIN_ASPECT_RATIO = 0.55f
    private const val MAX_ASPECT_RATIO = 1.65f
    private const val MAX_DUPLICATE_OVERLAP = 0.35f
}
