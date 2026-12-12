package io.github.dgproman.pihome.plan

import io.github.dgproman.pihome.hub.HousePlan
import io.github.dgproman.pihome.hub.PlanArea
import io.github.dgproman.pihome.hub.PlanPlace
import kotlin.math.roundToInt

/** One area being drawn. [key] tells it apart from the others while it moves and changes. */
data class DraftArea(
    val key: Int,
    val kind: String,
    val label: String,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

/** What the hub would refuse in a plan, as its own rules say. */
enum class DraftProblem {
    LABEL,
    TOO_MANY_AREAS,
    TOO_MANY_PLACES,
    GRID,
}

/**
 * A plan being drawn over [base], the one the hub last gave. Every change is a
 * new draft, kept on the grid: an area never leaves it nor shrinks below a cell.
 * The places are kept as they came, as this draft does not move them.
 */
data class PlanDraft(
    val base: HousePlan,
    val columns: Int,
    val rows: Int,
    val areas: List<DraftArea>,
    val places: List<PlanPlace>,
) {
    /** Differs from [base] in anything but the revision. */
    val dirty: Boolean get() = !sameContent(toPlan(), base)

    fun area(key: Int): DraftArea? = areas.find { it.key == key }

    /** A new area on top of the rest, in the first free space for it, or else at the top left. */
    fun addArea(
        kind: String,
        label: String,
    ): PlanDraft {
        val width = NEW_WIDTH.coerceAtMost(columns).coerceAtLeast(1)
        val height = NEW_HEIGHT.coerceAtMost(rows).coerceAtLeast(1)
        val free =
            (0..rows - height)
                .asSequence()
                .flatMap { y -> (0..columns - width).asSequence().map { x -> x to y } }
                .firstOrNull { (x, y) -> areas.none { it.overlaps(x, y, width, height) } } ?: (0 to 0)
        val key = (areas.maxOfOrNull { it.key } ?: -1) + 1
        return copy(areas = areas + DraftArea(key, kind, label, free.first, free.second, width, height))
    }

    fun moveArea(
        key: Int,
        x: Int,
        y: Int,
    ): PlanDraft =
        change(key) {
            it.copy(x = x.coerceIn(0, (columns - it.width).coerceAtLeast(0)), y = y.coerceIn(0, (rows - it.height).coerceAtLeast(0)))
        }

    fun resizeArea(
        key: Int,
        width: Int,
        height: Int,
    ): PlanDraft =
        change(key) {
            it.copy(
                width = width.coerceIn(1, (columns - it.x).coerceAtLeast(1)),
                height = height.coerceIn(1, (rows - it.y).coerceAtLeast(1)),
            )
        }

    fun nudge(
        key: Int,
        dx: Int,
        dy: Int,
    ): PlanDraft = area(key)?.let { moveArea(key, it.x + dx, it.y + dy) } ?: this

    fun rename(
        key: Int,
        label: String,
    ): PlanDraft = change(key) { it.copy(label = label) }

    fun setKind(
        key: Int,
        kind: String,
    ): PlanDraft = change(key) { it.copy(kind = kind) }

    fun deleteArea(key: Int): PlanDraft = copy(areas = areas.filterNot { it.key == key })

    private fun change(
        key: Int,
        how: (DraftArea) -> DraftArea,
    ): PlanDraft = copy(areas = areas.map { if (it.key == key) how(it) else it })

    /** The plan to send: areas in drawing order, places as the hub orders them, labels trimmed. */
    fun toPlan(): HousePlan =
        HousePlan(
            revision = base.revision,
            columns = columns,
            rows = rows,
            areas = areas.map { PlanArea(it.kind, it.label.trim(), it.x, it.y, it.width, it.height) },
            places = places.sortedWith(PLACE_ORDER),
        )

    /** As the hub would check it; a draft with any of these is not sent. */
    fun problems(): Set<DraftProblem> =
        buildSet {
            if (areas.any {
                    it.label.trim().let { label ->
                        label.isEmpty() || label.codePointCount(0, label.length) > MAX_LABEL
                    }
                }
            ) {
                add(DraftProblem.LABEL)
            }
            if (areas.size > MAX_AREAS) add(DraftProblem.TOO_MANY_AREAS)
            if (places.size > MAX_PLACES) add(DraftProblem.TOO_MANY_PLACES)
            if (columns !in MIN_SIZE..MAX_SIZE || rows !in MIN_SIZE..MAX_SIZE) add(DraftProblem.GRID)
        }

    companion object {
        fun of(plan: HousePlan): PlanDraft =
            PlanDraft(
                base = plan,
                columns = plan.columns,
                rows = plan.rows,
                areas = plan.areas.mapIndexed { i, a -> DraftArea(i, a.kind, a.label, a.x, a.y, a.width, a.height) },
                places = plan.places,
            )
    }
}

private fun DraftArea.overlaps(
    x: Int,
    y: Int,
    width: Int,
    height: Int,
): Boolean = this.x < x + width && x < this.x + this.width && this.y < y + height && y < this.y + this.height

private val PLACE_ORDER = compareBy<PlanPlace>({ it.kind }, { it.id })

/** Whether two plans draw the same house, whatever their revisions. */
fun sameContent(
    a: HousePlan,
    b: HousePlan,
): Boolean =
    a.columns == b.columns &&
        a.rows == b.rows &&
        a.areas == b.areas &&
        a.places.sortedWith(PLACE_ORDER) == b.places.sortedWith(PLACE_ORDER)

/** A distance in pixels as whole cells, the nearest. 0 where there is no cell to count in. */
fun snap(
    distancePx: Float,
    cellPx: Float,
): Int {
    if (!(cellPx > 0f) || distancePx.isNaN()) return 0
    val cells = distancePx / cellPx
    return if (cells.isInfinite()) 0 else cells.roundToInt()
}

/** A draft, and the ones before it to go back to: one for each change made. */
data class History(
    val draft: PlanDraft,
    val earlier: List<PlanDraft> = emptyList(),
) {
    val canUndo: Boolean get() = earlier.isNotEmpty()

    /** [next] as the draft, unless it changes nothing. */
    fun then(next: PlanDraft): History = if (next == draft) this else History(next, (earlier + draft).takeLast(MAX_UNDO))

    fun undo(): History = if (earlier.isEmpty()) this else History(earlier.last(), earlier.dropLast(1))

    /** The same drafts, over [base]. */
    fun rebase(base: HousePlan): History = History(draft.copy(base = base), earlier.map { it.copy(base = base) })
}

// As the hub's own limits.
const val MAX_AREAS = 50
const val MAX_PLACES = 200
const val MAX_LABEL = 100
const val MIN_SIZE = 4
const val MAX_SIZE = 64

private const val NEW_WIDTH = 4
private const val NEW_HEIGHT = 3
private const val MAX_UNDO = 50
