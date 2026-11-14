// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import kotlin.math.sqrt

/**
 * Which keys a finger can plausibly hit instead of the one it was aiming for.
 *
 * Autocorrect without this treats every substitution as equally likely, so a candidate is
 * chosen on raw dictionary frequency alone. Measured against real typos that produces
 * "vall" -> "all" (deleting a letter) rather than "call" (the key physically under 'v'), and
 * "gine" -> "line" rather than "gone". Both wrong answers are the *more frequent* word, which
 * is exactly what a frequency-only tie-break will always pick.
 *
 * Derived from the shipped QWERTY geometry rather than hand-listed per letter: the rows are
 * offset by the same stagger the layout draws, and neighbours are every key whose centre is
 * within a key and a half. Hand-listing would drift the moment a row changed, and gets the
 * diagonals wrong -- which is where most mispresses land.
 */
internal object KeyProximity {
    private val ROWS =
        listOf(
            "qwertyuiop",
            "asdfghjkl",
            "zxcvbnm",
        )

    /**
     * Horizontal offset of each row, in key widths. These are the real proportions of the
     * layout this keyboard draws: the home row is inset by a quarter key and the bottom row
     * by three quarters, which is what makes 'v' sit under the gap between 'f' and 'g'.
     */
    private val ROW_OFFSET = listOf(0f, 0.25f, 0.75f)

    /** Centre-to-centre distance, in key widths, at which two keys count as neighbours. */
    private const val NEIGHBOUR_RADIUS = 1.3f

    data class KeyPos(
        val x: Float,
        val y: Float,
    )

    val keyPositions: Map<Char, KeyPos> =
        buildMap {
            ROWS.forEachIndexed { rowIndex, row ->
                row.forEachIndexed { column, c ->
                    put(c, KeyPos(column + ROW_OFFSET[rowIndex], rowIndex.toFloat()))
                }
            }
        }

    private val neighbours: Map<Char, Set<Char>> =
        keyPositions.mapValues { (char, pos) ->
            keyPositions
                .filter { (otherChar, otherPos) ->
                    if (otherChar == char) return@filter false
                    val dx = otherPos.x - pos.x
                    val dy = otherPos.y - pos.y
                    dx * dx + dy * dy <= NEIGHBOUR_RADIUS * NEIGHBOUR_RADIUS
                }.keys
        }

    /** True when [typed] and [intended] are close enough that a mispress explains the swap. */
    fun areAdjacent(
        typed: Char,
        intended: Char,
    ): Boolean = neighbours[typed]?.contains(intended) == true

    /**
     * Continuous Euclidean distance in key units between two keys.
     * Returns Float.MAX_VALUE if either character is not present on the keyboard layout.
     */
    fun distance(
        c1: Char,
        c2: Char,
    ): Float {
        if (c1 == c2) return 0f
        val p1 = keyPositions[c1] ?: return Float.MAX_VALUE
        val p2 = keyPositions[c2] ?: return Float.MAX_VALUE
        val dx = p1.x - p2.x
        val dy = p1.y - p2.y
        return sqrt(dx * dx + dy * dy)
    }

    /**
     * Substitution cost for edit distance search:
     * - Same key: 0
     * - Adjacent key (distance <= 1.3 key units): 2
     * - Non-adjacent key: 6 (heavily penalized, prevents jumping across keyboard)
     */
    fun substitutionCost(
        typed: Char,
        intended: Char,
    ): Int {
        if (typed == intended) return 0
        return if (areAdjacent(typed, intended)) 2 else 6
    }

    /**
     * Letters sitting along the space bar's top edge.
     *
     * A thumb that lands low on the board hits one of these instead of the space, producing a
     * run-on with one junk letter where the gap belonged ("thank" + "b" + "you"). No amount of
     * edit-distance search finds that: the result is not a misspelled word, it is two correct
     * words joined by a character.
     */
    val spaceNeighbours: Set<Char> = setOf('b', 'n', 'v', 'c', 'm')
}
