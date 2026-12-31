// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.BloomTrajectory
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.GlidePoint
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.GlideStroke
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.buildBloomTrajectory
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.buildGlideStroke
import com.uncoalesced.stickykeys.keyboardcore.ime.input.InputHistory
import com.uncoalesced.stickykeys.keyboardcore.ime.input.LayoutId
import com.uncoalesced.stickykeys.keyboardcore.ime.input.TouchSample
import com.uncoalesced.stickykeys.keyboardcore.ime.input.Vec2

/**
 * Raw gesture data captured on the main thread so [buildBloomTrajectory] and the fallback
 * [buildGlideStroke] run off the main thread in `PredictionEngine.decodeGlide`.
 */
internal class RawGlideCapture(
    val rawX: FloatArray,
    val rawY: FloatArray,
    val count: Int,
    private val keyRectsSnapshot: Map<Char, Rect>,
    private val keyWidthPx: Float,
) {
    fun buildTrajectory(): BloomTrajectory = buildBloomTrajectory(rawX, rawY, count, 48)

    fun buildLegacyStroke(): GlideStroke {
        val samples =
            ArrayList<GlidePoint>(count).apply {
                for (i in 0 until count) {
                    val px = rawX[i] * keyWidthPx
                    val py = rawY[i] * keyWidthPx
                    var matchedKey: Char? = null
                    for ((key, rect) in keyRectsSnapshot) {
                        if (px >= rect.left &&
                            px < rect.right &&
                            py >= rect.top &&
                            py < rect.bottom
                        ) {
                            matchedKey = key
                            break
                        }
                    }
                    add(GlidePoint(x = rawX[i], y = rawY[i], key = matchedKey))
                }
            }
        return buildGlideStroke(samples)
    }
}

/**
 * Bounded reference-identity handoff store linking lightweight [GlideStroke] handles produced
 * on the main thread to their deferred [RawGlideCapture] and resolved [BloomTrajectory].
 */
internal object PendingGlideStore {
    private const val MAX_ENTRIES = 8
    private val lock = Any()
    private val rawEntries = ArrayDeque<Pair<GlideStroke, RawGlideCapture>>()
    private val trajectoryEntries = ArrayDeque<Pair<GlideStroke, BloomTrajectory>>()

    fun putRaw(
        stroke: GlideStroke,
        capture: RawGlideCapture,
    ) {
        synchronized(lock) {
            if (rawEntries.size >= MAX_ENTRIES) rawEntries.removeFirst()
            rawEntries.addLast(stroke to capture)
        }
    }

    fun takeRaw(stroke: GlideStroke): RawGlideCapture? =
        synchronized(lock) {
            val idx = rawEntries.indexOfFirst { it.first === stroke }
            if (idx < 0) return@synchronized null
            val capture = rawEntries[idx].second
            rawEntries.removeAt(idx)
            capture
        }

    fun putTrajectory(
        stroke: GlideStroke,
        trajectory: BloomTrajectory,
    ) {
        synchronized(lock) {
            if (trajectoryEntries.size >= MAX_ENTRIES) trajectoryEntries.removeFirst()
            trajectoryEntries.addLast(stroke to trajectory)
        }
    }

    fun trajectoryFor(stroke: GlideStroke): BloomTrajectory? =
        synchronized(lock) {
            trajectoryEntries.firstOrNull { it.first === stroke }?.second
        }

    /**
     * Builds and caches a [BloomTrajectory] from the raw capture without removing the raw entry,
     * so a subsequent legacy fallback in `PredictionEngine.decodeGlide` can still call [takeRaw].
     */
    fun peekOrBuildTrajectory(stroke: GlideStroke): BloomTrajectory? {
        trajectoryFor(stroke)?.let { return it }
        val capture =
            synchronized(lock) {
                rawEntries.firstOrNull { it.first === stroke }?.second
            } ?: return null
        val built = capture.buildTrajectory()
        if (built.isUsable) {
            putTrajectory(stroke, built)
        }
        return built
    }
}

/**
 * Collects a glide across the whole key grid.
 *
 * A glide is the one gesture on this keyboard that is not owned by a key. It begins on one and
 * ends on another, so the per-key state machine in `KeyGestures` cannot decide it alone -- but
 * neither can a second pointer handler layered over the grid, because two detectors claiming
 * the same down event is exactly the problem `keyGestures` was written to avoid.
 *
 * So the key that receives the down keeps ownership of the gesture and reports positions here,
 * in root coordinates. This object holds the only thing a single key cannot know: where all the
 * *other* keys are.
 *
 * Registration is by output character rather than by key id because that is what the decoder
 * speaks. Keys that cannot appear in a word -- shift, backspace, the symbol pages -- are simply
 * never registered, so a path crossing them contributes nothing rather than needing a filter.
 */
@Stable
internal class GlideTracker {
    private val keyRects = mutableMapOf<Char, Rect>()

    /** Points collected so far, in root coordinates. */
    private val points = mutableListOf<Offset>()

    /** Pre-allocated ring buffer capturing real timestamps alongside thinned gesture samples. */
    val inputHistory =
        InputHistory(
            maxSamples = InputHistory.DEFAULT_MAX_SAMPLES,
            minIntervalMs = InputHistory.DEFAULT_MIN_INTERVAL_MS,
            minDistanceSqPx = MIN_SAMPLE_DISTANCE_PX * MIN_SAMPLE_DISTANCE_PX,
        )

    private val tapTimestamps = LongArray(CADENCE_WINDOW_SIZE)
    private var tapCount = 0
    private val activeTapPointers = HashSet<Long>(4)
    private var lastTapUpMs = Long.MIN_VALUE / 2

    /**
     * Records a letter key down event and returns the live rolling WPM before this tap is added
     * to the cadence history.
     */
    fun onLetterDown(
        pointerId: Long,
        uptimeMs: Long,
    ): Float {
        activeTapPointers.add(pointerId)
        return computeRollingWpm(tapTimestamps, tapCount, uptimeMs)
    }

    /**
     * Records completion of a letter tap, removing [pointerId] from the active multi-touch set,
     * updating the post-tap cooldown anchor, and appending [downUptimeMs] to the rolling WPM
     * cadence buffer.
     */
    fun onLetterTapUp(
        pointerId: Long,
        downUptimeMs: Long,
        upUptimeMs: Long,
    ) {
        activeTapPointers.remove(pointerId)
        if (upUptimeMs > lastTapUpMs) {
            lastTapUpMs = upUptimeMs
        }
        if (tapCount > 0) {
            val prev = tapTimestamps[tapCount - 1]
            if (downUptimeMs - prev > FAST_TYPING_BURST_GAP_MS || downUptimeMs < prev) {
                tapCount = 0
            }
        }
        if (tapCount == CADENCE_WINDOW_SIZE) {
            System.arraycopy(tapTimestamps, 1, tapTimestamps, 0, CADENCE_WINDOW_SIZE - 1)
            tapTimestamps[CADENCE_WINDOW_SIZE - 1] = downUptimeMs
        } else {
            tapTimestamps[tapCount++] = downUptimeMs
        }
    }

    /** Removes [pointerId] from active tap pointers on hold, glide start, or cancellation. */
    fun onLetterGestureEnd(pointerId: Long) {
        activeTapPointers.remove(pointerId)
    }

    fun activeTapPointerCount(): Int = activeTapPointers.size

    fun lastTapUpUptimeMs(): Long = lastTapUpMs

    /**
     * Live so the view can dim the suggestion strip or show a trail while a glide is running.
     * A plain field would not recompose anything.
     */
    var isGliding = mutableStateOf(false)
        private set

    /** Set once at the start, so [buildGlideStroke] can work in key widths rather than pixels. */
    private var keyWidthPx = 1f

    /**
     * Live path for the trail overlay, root coordinates, same space as [move].
     *
     * A separate list from [points] rather than the same one, so the overlay's read of it
     * cannot be mistaken for a dependency of the decoder -- and so a future change to one
     * (say, downsampling points for decode accuracy) does not silently thin the drawn trail.
     * Read only by the trail's own draw pass; the key grid never touches it, which is what
     * keeps a moving finger from recomposing the grid.
     */
    val trailPoints: SnapshotStateList<Offset> = mutableStateListOf()

    /**
     * Registers where a letter key currently is.
     *
     * Called from each key's own `onGloballyPositioned`, which already runs for the alternates
     * strip. Re-registering on every layout pass is deliberate: the grid changes shape when the
     * number row is toggled, when the height preference moves, and on rotation, and a stale
     * rectangle would silently decode glides against the previous layout.
     */
    fun register(
        key: Char,
        bounds: Rect,
    ) {
        // Lowercased, and this is not cosmetic. A key reports whatever it currently *types*,
        // so while shift is armed the letter keys register as 'H', 'E', 'L'. The dictionary is
        // lowercase, so a path recorded in capitals matches nothing and the glide silently
        // decodes to nothing -- which is exactly what happened on the first device run, where
        // auto-capitalize had armed shift on an empty field and every glide returned null with
        // no error anywhere. Case belongs to rendering; the path is about which key was
        // crossed.
        keyRects[key.lowercaseChar()] = bounds
        if (bounds.width > 0f) keyWidthPx = bounds.width
    }

    fun begin(
        at: Offset,
        uptimeMs: Long = 0L,
        pointerId: Long = -1L,
    ) {
        if (pointerId >= 0L) {
            activeTapPointers.remove(pointerId)
        }
        tapCount = 0
        points.clear()
        points.add(at)
        trailPoints.clear()
        trailPoints.add(at)
        val width = keyWidthPx.coerceAtLeast(1f)
        inputHistory.beginGesture(
            layoutId = LayoutId("active"),
            sample =
                TouchSample(
                    pointerId = 0,
                    rawPx = Vec2(at.x, at.y),
                    layoutNorm = Vec2(at.x / width, at.y / width),
                    uptimeMs = uptimeMs,
                ),
        )
        isGliding.value = true
    }

    fun move(
        to: Offset,
        uptimeMs: Long = 0L,
        force: Boolean = false,
    ) {
        // Sub-pixel jitter from a resting finger would otherwise dominate the sample list and
        // drown the direction changes that identify which letters were aimed at. Always keep
        // forced terminal lift-off samples so the gesture end anchor matches the UP point.
        val last = points.lastOrNull()
        if (!force && last != null && (last - to).getDistance() < MIN_SAMPLE_DISTANCE_PX) return
        points.add(to)
        trailPoints.add(to)
        val width = keyWidthPx.coerceAtLeast(1f)
        inputHistory.append(
            pointerId = 0,
            rawPxX = to.x,
            rawPxY = to.y,
            layoutNormX = to.x / width,
            layoutNormY = to.y / width,
            uptimeMs = uptimeMs,
            force = force,
        )
    }

    /**
     * Ends the gesture on the main thread without running [buildBloomTrajectory] or
     * [buildGlideStroke]. The returned handle carries normalized key centroids immediately;
     * trajectory and fallback stroke construction happen off the main thread in
     * `PredictionEngine.decodeGlide`.
     */
    fun finishDeferred(): GlideStroke? {
        isGliding.value = false
        trailPoints.clear()
        val count = points.size
        if (count < 2) {
            points.clear()
            return null
        }
        val width = keyWidthPx.coerceAtLeast(1f)
        val rawX = FloatArray(count)
        val rawY = FloatArray(count)
        for (i in 0 until count) {
            rawX[i] = points[i].x / width
            rawY[i] = points[i].y / width
        }
        points.clear()

        val centroids = HashMap<Char, Pair<Float, Float>>(keyRects.size)
        val rectSnapshot = HashMap<Char, Rect>(keyRects.size)
        for ((k, rect) in keyRects) {
            centroids[k] = Pair(rect.center.x / width, rect.center.y / width)
            rectSnapshot[k] = rect
        }

        val handle =
            GlideStroke(
                keys = emptyList(),
                pivots = emptySet(),
                keyCentroids = centroids,
            )
        PendingGlideStore.putRaw(
            handle,
            RawGlideCapture(
                rawX = rawX,
                rawY = rawY,
                count = count,
                keyRectsSnapshot = rectSnapshot,
                keyWidthPx = width,
            ),
        )
        return handle
    }

    fun cancel() {
        points.clear()
        trailPoints.clear()
        inputHistory.clear()
        isGliding.value = false
    }

    private companion object {
        /** Roughly a tenth of a key: enough to drop jitter, fine enough to keep corners. */
        const val MIN_SAMPLE_DISTANCE_PX = 6f
        const val CADENCE_WINDOW_SIZE = 8
    }
}
