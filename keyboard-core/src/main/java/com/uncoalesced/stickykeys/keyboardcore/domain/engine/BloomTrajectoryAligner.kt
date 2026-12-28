// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import kotlin.math.min
import kotlin.math.sqrt

/**
 * Continuous Dynamic Time Warping (DTW) curve-to-polyline trajectory aligner for BloomType.
 *
 * Evaluates candidate words by computing the monotonic, continuous spatial alignment
 * between the resampled gesture trajectory and the ideal polyline of adapted key centroids.
 *
 * Guaranteed monotonic progression: avoids backwards word matching or letter scrambling.
 * Extracts the exact trajectory sample corresponding to each character for biomechanical learning.
 * Operates with 0 heap allocations during scoring via pre-allocated flat arrays.
 */
class BloomTrajectoryAligner {
    companion object {
        private const val MAX_TRAJECTORY_POINTS = 48
        private const val MAX_VERTICES = 32
        private const val MAX_ENDPOINT_DISTANCE = 2.2f
        private const val MAX_ENDPOINT_DISTANCE_SQ = MAX_ENDPOINT_DISTANCE * MAX_ENDPOINT_DISTANCE
        private const val INFLECTION_MATCH_DISTANCE = 0.85f
        private const val INFLECTION_MATCH_DISTANCE_SQ =
            INFLECTION_MATCH_DISTANCE * INFLECTION_MATCH_DISTANCE
        private const val UNEXPLAINED_PIVOT_DISTANCE = 1.35f
        private const val UNEXPLAINED_PIVOT_DISTANCE_SQ =
            UNEXPLAINED_PIVOT_DISTANCE * UNEXPLAINED_PIVOT_DISTANCE
        private const val UNEXPLAINED_PIVOT_PENALTY = 2.0f
        private const val EXPLAINED_PIVOT_CREDIT = 0.6f
        private const val SIGMA_ENDPOINT = 0.55f
        private const val SIGMA_NEIGHBOR_ENDPOINT = 0.80f
        private const val NEIGHBOR_ENDPOINT_MAX_DIST_SQ = 1.35f * 1.35f
        private const val MIN_NORM_SPAN = 0.25f
        private const val INF_COST = 1e6f

        /**
         * Dynamic SHARK² channel weighting (Kristensson & Zhai):
         * returns `(locationWeight, shapeWeight)` summing to `1.0f`.
         *
         * Short words (`len <= 4`) are dominated by absolute key **location** because distinct
         * short shapes overlap easily; longer words smoothly shift weight toward translation-
         * and scale-invariant **shape**.
         */
        internal fun shark2WeightsForLength(wordLength: Int): Pair<Float, Float> {
            val shapeWeight =
                when {
                    wordLength <= 4 -> 0.15f
                    wordLength == 5 -> 0.27f
                    wordLength == 6 -> 0.36f
                    wordLength == 7 -> 0.42f
                    else -> 0.45f
                }
            return (1.0f - shapeWeight) to shapeWeight
        }
    }

    private val lock = Any()
    private val vx = FloatArray(MAX_VERTICES)
    private val vy = FloatArray(MAX_VERTICES)
    private val vertexChars = CharArray(MAX_VERTICES)

    // Pre-allocated SHARK² normalized shape-channel buffers (zero heap allocs per candidate)
    private val normTrajX = FloatArray(MAX_TRAJECTORY_POINTS)
    private val normTrajY = FloatArray(MAX_TRAJECTORY_POINTS)
    private val normVx = FloatArray(MAX_VERTICES)
    private val normVy = FloatArray(MAX_VERTICES)

    // Flat DP table: row = trajectory sample (0..47), col = vertex (0..M-1)
    private val dpTable = FloatArray(MAX_TRAJECTORY_POINTS * MAX_VERTICES)
    private val traceTable = ByteArray(MAX_TRAJECTORY_POINTS * MAX_VERTICES)

    /**
     * Scores how well [word] matches [trajectory].
     * Returns a continuous score where **lower is better**, or null if geometrically incompatible.
     */
    fun scoreCandidate(
        trajectory: BloomTrajectory,
        word: String,
        keyCentroids: (Char) -> Pair<Float, Float>?,
        profile: BloomSpatialProfile,
    ): Float? = alignAndScore(trajectory, word, keyCentroids, profile, null)

    /**
     * Continuous DTW alignment and scoring. Optionally populates [outSampleIndices] with
     * the best-matched trajectory sample index (0..47) for each character in [word].
     */
    fun alignAndScore(
        trajectory: BloomTrajectory,
        word: String,
        keyCentroids: (Char) -> Pair<Float, Float>?,
        profile: BloomSpatialProfile,
        outSampleIndices: IntArray? = null,
    ): Float? {
        if (!trajectory.isUsable || word.length < 2 || word.length >= MAX_VERTICES) return null

        val wordLen = word.length
        val tCount = trajectory.count.coerceAtMost(MAX_TRAJECTORY_POINTS)

        synchronized(lock) {
            // 1. Build polyline vertices
            var vertexCount = 0
            for (i in 0 until wordLen) {
                val c = word[i]
                if (i > 0 && c == word[i - 1]) {
                    // Doubled letter collapses into the same vertex
                    continue
                }
                val nominal = keyCentroids(c) ?: return null
                val adaptedX = profile.getAdaptedX(c, nominal.first)
                val adaptedY = profile.getAdaptedY(c, nominal.second)
                vx[vertexCount] = adaptedX
                vy[vertexCount] = adaptedY
                vertexChars[vertexCount] = c
                vertexCount++
            }

            if (vertexCount < 2) return null

            val startX = trajectory.getX(0)
            val startY = trajectory.getY(0)
            val endX = trajectory.getX(tCount - 1)
            val endY = trajectory.getY(tCount - 1)

            // 2. Endpoint constraints with Gaussian priors
            val startDx = startX - vx[0]
            val startDy = startY - vy[0]
            val startDistSq = startDx * startDx + startDy * startDy
            if (startDistSq > MAX_ENDPOINT_DISTANCE_SQ) return null

            val lastV = vertexCount - 1
            val endDx = endX - vx[lastV]
            val endDy = endY - vy[lastV]
            val endDistSq = endDx * endDx + endDy * endDy
            if (endDistSq > MAX_ENDPOINT_DISTANCE_SQ) return null
            val startDist = sqrt(startDistSq)

            val startCost = softEndpointCost(startX, startY, vx[0], vy[0], startDistSq)
            val endCost = softEndpointCost(endX, endY, vx[lastV], vy[lastV], endDistSq)

            // 3. Monotonic DTW Matrix Initialization
            val numCols = vertexCount
            for (i in 0 until tCount * numCols) {
                dpTable[i] = INF_COST
                traceTable[i] = 0
            }

            // Base cell (sample 0, vertex 0)
            dpTable[0] = startDist * 0.5f
            var weightSum = trajectory.pointWeights.getOrElse(0) { 1.0f }

            // 4. Dynamic Programming forward pass
            for (s in 1 until tCount) {
                val px = trajectory.getX(s)
                val py = trajectory.getY(s)
                val rowOffset = s * numCols
                val prevRowOffset = (s - 1) * numCols
                val sampleWeight = trajectory.pointWeights.getOrElse(s) { 1.0f }
                weightSum += sampleWeight

                for (v in 0 until numCols) {
                    val vdx = px - vx[v]
                    val vdy = py - vy[v]
                    val vertexDistSq = vdx * vdx + vdy * vdy
                    val localDist =
                        if (v == 0) {
                            sqrt(vertexDistSq)
                        } else {
                            val segDistSq =
                                distToSegmentSq(px, py, vx[v - 1], vy[v - 1], vx[v], vy[v])
                            sqrt(min(vertexDistSq, segDistSq))
                        }

                    val weightedDist = localDist * sampleWeight

                    // Candidate 1: Dwell (from s-1, v)
                    var bestPrev = dpTable[prevRowOffset + v] + (weightedDist * 0.85f)
                    var bestAction: Byte = 1

                    // Candidate 2: Advance from previous vertex (from s-1, v-1)
                    if (v > 0) {
                        val advCost = dpTable[prevRowOffset + (v - 1)] + weightedDist
                        if (advCost < bestPrev) {
                            bestPrev = advCost
                            bestAction = 2
                        }
                    }

                    // Candidate 3: Corner-cutting skip (from s-1, v-2)
                    if (v > 1) {
                        val skipDistSq =
                            distToSegmentSq(
                                vx[v - 1],
                                vy[v - 1],
                                vx[v - 2],
                                vy[v - 2],
                                vx[v],
                                vy[v],
                            )
                        val skipDist = kotlin.math.sqrt(skipDistSq)
                        val skipPenalty = skipDist * 1.25f
                        val skipCost = dpTable[prevRowOffset + (v - 2)] + weightedDist + skipPenalty
                        if (skipCost < bestPrev) {
                            bestPrev = skipCost
                            bestAction = 3
                        }
                    }

                    dpTable[rowOffset + v] = bestPrev
                    traceTable[rowOffset + v] = bestAction
                }
            }

            val finalDtwCost = dpTable[(tCount - 1) * numCols + lastV]
            if (finalDtwCost >= INF_COST / 2f) return null

            val normalizedDtwCost = finalDtwCost / weightSum.coerceAtLeast(1.0f)

            // 4b. SHARK² Shape channel (translation + scale invariant, curvature/dwell weighted)
            val normalizedShapeCost = computeShapeChannelCost(trajectory, tCount, vertexCount)
            val (locWeight, shapeWeight) = shark2WeightsForLength(wordLen)
            val blendedDtwCost = locWeight * normalizedDtwCost + shapeWeight * normalizedShapeCost

            // 5. Backtracking to extract best sample index per vertex
            if (outSampleIndices != null) {
                var currS = tCount - 1
                var currV = lastV
                // -1 means "no sample": a letter the path skipped by cutting the corner. It used
                // to start at the lift-off sample, so a skipped letter learned that its key sits
                // where the stroke ended. learnGlideWord ignores indices outside the trajectory.
                val vertexBestSample = IntArray(vertexCount) { -1 }

                while (currS > 0 && currV >= 0) {
                    vertexBestSample[currV] = currS
                    val action = traceTable[currS * numCols + currV].toInt()
                    when (action) {
                        1 -> currS--
                        2 -> {
                            currS--
                            currV--
                        }
                        3 -> {
                            currS--
                            currV -= 2
                        }
                        else -> currS--
                    }
                }
                vertexBestSample[0] = 0

                // Map collapsed vertices back to original characters
                var vIdx = 0
                for (w in 0 until wordLen) {
                    if (w > 0 && word[w] == word[w - 1]) {
                        outSampleIndices[w] = vertexBestSample[vIdx - 1]
                    } else {
                        outSampleIndices[w] = vertexBestSample[vIdx]
                        vIdx++
                    }
                }
            }

            // 6. Inflection & pivot matching
            var pivotDelta = 0f
            for (i in 0 until trajectory.inflections.size) {
                val inflIdx = trajectory.inflections[i]
                val inflWeight = trajectory.inflectionWeights[i]
                val ix = trajectory.getX(inflIdx)
                val iy = trajectory.getY(inflIdx)

                var closestDistSq = Float.MAX_VALUE
                for (v in 0 until vertexCount) {
                    val dx = ix - vx[v]
                    val dy = iy - vy[v]
                    val dSq = dx * dx + dy * dy
                    if (dSq < closestDistSq) closestDistSq = dSq
                }

                if (closestDistSq <= INFLECTION_MATCH_DISTANCE_SQ) {
                    pivotDelta -= EXPLAINED_PIVOT_CREDIT * inflWeight
                } else if (closestDistSq > UNEXPLAINED_PIVOT_DISTANCE_SQ) {
                    pivotDelta += UNEXPLAINED_PIVOT_PENALTY * inflWeight
                }
            }

            // A doubled letter collapses onto the same vertex at no cost; see COST_DOUBLE_LETTER.
            return startCost + endCost + (blendedDtwCost * 2.2f) + pivotDelta
        }
    }

    /**
     * Soft endpoint prior supporting +/-1 neighboring-key touchdown/liftoff tolerance.
     * Within 1.0 key width uses the crisp [SIGMA_ENDPOINT] Gaussian; between 1.0 and 1.35 key
     * widths (adjacent key neighborhood) widens smoothly to [SIGMA_NEIGHBOR_ENDPOINT] rather
     * than harshly pruning slight misses.
     */
    private fun softEndpointCost(
        sampleX: Float,
        sampleY: Float,
        targetX: Float,
        targetY: Float,
        distSq: Float,
    ): Float {
        // Monotonic, C0-continuous piecewise Gaussian: crisp within 1.0 key width, gentler
        // neighbor slope across (1.0, 1.35], then crisp again beyond 1.35.
        val sharpInv = 1f / (2f * SIGMA_ENDPOINT * SIGMA_ENDPOINT)
        val softInv = 1f / (2f * SIGMA_NEIGHBOR_ENDPOINT * SIGMA_NEIGHBOR_ENDPOINT)
        if (distSq <= 1.0f) {
            return distSq * sharpInv
        }
        val baseAtOne = 1.0f * sharpInv
        if (distSq <= NEIGHBOR_ENDPOINT_MAX_DIST_SQ) {
            return baseAtOne + (distSq - 1.0f) * softInv
        }
        val baseAtNeighbor = baseAtOne + (NEIGHBOR_ENDPOINT_MAX_DIST_SQ - 1.0f) * softInv
        return baseAtNeighbor + (distSq - NEIGHBOR_ENDPOINT_MAX_DIST_SQ) * sharpInv
    }

    /**
     * Computes translation- and scale-invariant SHARK² shape channel cost between the resampled
     * trajectory and the candidate word polyline using pre-allocated flat buffers and sample
     * [BloomTrajectory.pointWeights] (curvature + dwell anchor weighting).
     *
     * Caller holds [lock].
     */
    private fun computeShapeChannelCost(
        trajectory: BloomTrajectory,
        tCount: Int,
        vertexCount: Int,
    ): Float {
        // Normalize trajectory by centroid + max bbox span
        var txSum = 0f
        var tySum = 0f
        var tMinX = Float.MAX_VALUE
        var tMaxX = -Float.MAX_VALUE
        var tMinY = Float.MAX_VALUE
        var tMaxY = -Float.MAX_VALUE
        for (s in 0 until tCount) {
            val px = trajectory.getX(s)
            val py = trajectory.getY(s)
            txSum += px
            tySum += py
            if (px < tMinX) tMinX = px
            if (px > tMaxX) tMaxX = px
            if (py < tMinY) tMinY = py
            if (py > tMaxY) tMaxY = py
        }
        val tMeanX = txSum / tCount
        val tMeanY = tySum / tCount
        val tScale = maxOf(tMaxX - tMinX, tMaxY - tMinY, MIN_NORM_SPAN)
        val invTScale = 1f / tScale
        for (s in 0 until tCount) {
            normTrajX[s] = (trajectory.getX(s) - tMeanX) * invTScale
            normTrajY[s] = (trajectory.getY(s) - tMeanY) * invTScale
        }

        // Normalize candidate polyline vertices by centroid + max bbox span
        var vxSum = 0f
        var vySum = 0f
        var vMinX = Float.MAX_VALUE
        var vMaxX = -Float.MAX_VALUE
        var vMinY = Float.MAX_VALUE
        var vMaxY = -Float.MAX_VALUE
        for (v in 0 until vertexCount) {
            val x = vx[v]
            val y = vy[v]
            vxSum += x
            vySum += y
            if (x < vMinX) vMinX = x
            if (x > vMaxX) vMaxX = x
            if (y < vMinY) vMinY = y
            if (y > vMaxY) vMaxY = y
        }
        val vMeanX = vxSum / vertexCount
        val vMeanY = vySum / vertexCount
        val vScale = maxOf(vMaxX - vMinX, vMaxY - vMinY, MIN_NORM_SPAN)
        val invVScale = 1f / vScale
        for (v in 0 until vertexCount) {
            normVx[v] = (vx[v] - vMeanX) * invVScale
            normVy[v] = (vy[v] - vMeanY) * invVScale
        }

        // Weighted point-to-polyline normalized distance (higher weight on corners & dwells)
        var weightedCostSum = 0f
        var totalWeight = 0f
        for (s in 0 until tCount) {
            val px = normTrajX[s]
            val py = normTrajY[s]
            var minDistSq = Float.MAX_VALUE
            for (v in 1 until vertexCount) {
                val segDistSq =
                    distToSegmentSq(px, py, normVx[v - 1], normVy[v - 1], normVx[v], normVy[v])
                if (segDistSq < minDistSq) minDistSq = segDistSq
            }
            val w = trajectory.pointWeights.getOrElse(s) { 1.0f }
            weightedCostSum += sqrt(minDistSq) * w
            totalWeight += w
        }
        // Scale back toward key-width location cost magnitude (~4x normalized unit span)
        return (weightedCostSum / totalWeight.coerceAtLeast(1.0f)) * 4.0f
    }

    /** Minimum squared distance from point (px, py) to line segment (x1, y1) -> (x2, y2). */
    private fun distToSegmentSq(
        px: Float,
        py: Float,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
    ): Float {
        val dx = x2 - x1
        val dy = y2 - y1
        val lenSq = dx * dx + dy * dy
        if (lenSq < 0.0001f) {
            val dpx = px - x1
            val dpy = py - y1
            return dpx * dpx + dpy * dpy
        }
        val t = (((px - x1) * dx + (py - y1) * dy) / lenSq).coerceIn(0f, 1f)
        val projX = x1 + t * dx
        val projY = y1 + t * dy
        val ex = px - projX
        val ey = py - projY
        return ex * ex + ey * ey
    }
}
