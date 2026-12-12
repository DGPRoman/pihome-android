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
 * new draft, kept on the grid: an area never leaves it nor shrinks below a cell,
 * and a place is put in the middle of a cell. Places of a kind this app does
 * not know are kept as they came.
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

    /** [key] in the middle of the cell at [fx], [fy], fractions of the plan; moved there if already on it. */
    fun place(
        key: PlaceKey,
        fx: Double,
        fy: Double,
    ): PlanDraft {
        if (fx.isNaN() || fy.isNaN()) return this
        return at(key, cellOf(fx, columns), cellOf(fy, rows))
    }

    /** [key] in the free cell nearest [fx], [fy], or in the nearest cell when none is free. */
    fun placeNear(
        key: PlaceKey,
        fx: Double,
        fy: Double,
    ): PlanDraft {
        if (fx.isNaN() || fy.isNaN()) return this
        val (column, row) = nearestFree(fx, fy, except = key) ?: (cellOf(fx, columns) to cellOf(fy, rows))
        return at(key, column, row)
    }

    /** [key] moved by whole cells, kept on the plan. */
    fun nudgePlace(
        key: PlaceKey,
        dx: Int,
        dy: Int,
    ): PlanDraft {
        val place = place(key) ?: return this
        val column = (cellOf(place.x, columns) + dx).coerceIn(0, (columns - 1).coerceAtLeast(0))
        val row = (cellOf(place.y, rows) + dy).coerceIn(0, (rows - 1).coerceAtLeast(0))
        return at(key, column, row)
    }

    fun unplace(key: PlaceKey): PlanDraft = copy(places = places.filterNot { it.key == key })

    fun place(key: PlaceKey): PlanPlace? = places.find { it.key == key }

    /** The relays and sensors placed that are not among these. A place of any other kind is never missing. */
    fun missing(
        relayIds: Set<String>,
        sensorIds: Set<String>,
    ): List<PlanPlace> =
        places.filter {
            (it.kind == PlanPlace.RELAY && it.id !in relayIds) || (it.kind == PlanPlace.SENSOR && it.id !in sensorIds)
        }

    fun forgetMissing(
        relayIds: Set<String>,
        sensorIds: Set<String>,
    ): PlanDraft = missing(relayIds, sensorIds).toSet().let { gone -> copy(places = places.filterNot { it in gone }) }

    /**
     * The cell, as column and row, with no place in it but [except] whose middle is
     * nearest [fx], [fy]; the first in reading order of equals. Null when all are taken.
     */
    fun nearestFree(
        fx: Double,
        fy: Double,
        except: PlaceKey? = null,
    ): Pair<Int, Int>? {
        if (fx.isNaN() || fy.isNaN() || columns <= 0 || rows <= 0) return null
        val taken = places.filter { it.key != except }.map { cellOf(it.x, columns) to cellOf(it.y, rows) }.toSet()
        val px = fx.coerceIn(0.0, 1.0) * columns
        val py = fy.coerceIn(0.0, 1.0) * rows
        return (0 until rows)
            .asSequence()
            .flatMap { y -> (0 until columns).asSequence().map { x -> x to y } }
            .filter { it !in taken }
            .minByOrNull { (x, y) -> (x + 0.5 - px).let { it * it } + (y + 0.5 - py).let { it * it } }
    }

    /**
     * The grid as [columns] by [rows], grown or shrunk at the right and bottom:
     * areas keep their cells and places their spot. Null when that is out of
     * bounds or would leave anything off the grid.
     */
    fun setGrid(
        columns: Int,
        rows: Int,
    ): PlanDraft? {
        if (columns !in MIN_SIZE..MAX_SIZE || rows !in MIN_SIZE..MAX_SIZE) return null
        if (areas.any { it.x + it.width > columns || it.y + it.height > rows }) return null
        val moved = places.map { it.copy(x = scaled(it.x, this.columns, columns), y = scaled(it.y, this.rows, rows)) }
        if (moved.any { it.x > 1.0 || it.y > 1.0 }) return null
        return copy(columns = columns, rows = rows, places = moved)
    }

    private fun at(
        key: PlaceKey,
        column: Int,
        row: Int,
    ): PlanDraft {
        if (columns <= 0 || rows <= 0) return this
        val moved = PlanPlace(key.kind, key.id, (column + 0.5) / columns, (row + 0.5) / rows)
        val i = places.indexOfFirst { it.key == key }
        return copy(places = if (i < 0) places + moved else places.toMutableList().also { it[i] = moved })
    }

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

/** Which relay or sensor a place is: a plan places each once. */
data class PlaceKey(
    val kind: String,
    val id: String,
)

val PlanPlace.key: PlaceKey get() = PlaceKey(kind, id)

/** The cell a fraction of the plan falls in, of [cells]. */
private fun cellOf(
    f: Double,
    cells: Int,
): Int = if (f.isNaN()) 0 else (f.coerceIn(0.0, 1.0) * cells).toInt().coerceIn(0, (cells - 1).coerceAtLeast(0))

/**
 * A fraction of [old] cells as one of [new], at the same spot. Unchanged for the same count;
 * a cell's middle stays exact and anything else is rounded, so resizing back gives it back.
 */
private fun scaled(
    f: Double,
    old: Int,
    new: Int,
): Double {
    if (old == new) return f
    val cell = cellOf(f, old)
    if (f == (cell + 0.5) / old) return (cell + 0.5) / new
    return Math.round(f * old / new * 1e9) / 1e9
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
