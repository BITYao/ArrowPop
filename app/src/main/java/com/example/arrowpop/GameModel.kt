package com.example.arrowpop

import java.util.ArrayDeque
import java.util.LinkedHashMap
import java.util.Random
import kotlin.math.max
import kotlin.math.min

data class Cell(val row: Int, val col: Int) {
    fun move(direction: Direction, distance: Int = 1) =
        Cell(row + direction.dy * distance, col + direction.dx * distance)
}

enum class Direction(val dx: Int, val dy: Int) {
    UP(0, -1), RIGHT(1, 0), DOWN(0, 1), LEFT(-1, 0);

    val opposite: Direction
        get() = entries[(ordinal + 2) % entries.size]
}

data class ArrowPiece(
    val id: Int,
    val cells: List<Cell>,
    val direction: Direction,
) {
    val head: Cell get() = cells.last()
}

data class GeneratedLevel(
    val number: Int,
    val rows: Int,
    val columns: Int,
    val pieces: List<ArrowPiece>,
)

/**
 * Generates a deterministic board in reverse removal order. Every new arrow can leave through
 * the arrows already on the board; arrows added later may then cross its forward ray and block it.
 * Removing pieces in reverse insertion order is therefore always a solution. This construction
 * permits dense, deeply nested boards without permanently reserving wide empty exit corridors.
 */
object LevelGenerator {
    private val levelCache = object : LinkedHashMap<Int, GeneratedLevel>(12, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, GeneratedLevel>?): Boolean =
            size > 12
    }

    @Synchronized
    fun generate(levelNumber: Int): GeneratedLevel {
        val level = max(1, levelNumber)
        levelCache[level]?.let { return it }
        // A portrait 24 x 40 board is the baseline experience. Later levels increase the number of
        // intertwined arrows rather than changing the physical board size, so the player's
        // spatial frame of reference stays stable.
        val rows = 40
        val columns = 24
        val totalCells = rows * columns
        // Aim for roughly 90% coverage. This is deliberately a soft target: keeping every board
        // solvable and every arrow readable is more important than filling the final few pockets.
        val desiredOccupiedCells = (totalCells * 0.90f).toInt()
        val maximumPieces = min(180, 140 + (level - 1) / 4)
        val random = Random(0xA22F0FL xor (level.toLong() * 7_919L))

        val occupied = mutableSetOf<Cell>()
        var clearNestingRays = emptySet<Cell>()
        val pieces = mutableListOf<ArrowPiece>()
        var straightPieceCount = 0
        var spiralPieceCount = 0
        var consecutiveMisses = 0
        var exitOptions = availableExitHeads(occupied, rows, columns)
        var centralExitOptions = exitOptions.filter { (cell, _) ->
            cell.row in 5..34 && cell.col in 2..21
        }

        while (pieces.size < maximumPieces &&
            occupied.size < desiredOccupiedCells &&
            consecutiveMisses < 12_000
        ) {
            if (exitOptions.isEmpty()) break
            val optionPool = if (centralExitOptions.isNotEmpty() && random.nextInt(100) < 58) {
                centralExitOptions
            } else {
                exitOptions
            }
            val (head, direction) = optionPool[random.nextInt(optionPool.size)]
            val styleRoll = random.nextInt(100)
            val pathStyle = when {
                pieces.size < 2 -> PathStyle.STRAIGHT
                spiralPieceCount < 14 -> PathStyle.SPIRAL
                occupied.size > totalCells * 0.55f && styleRoll < 72 -> PathStyle.FILLER
                styleRoll < 7 && straightPieceCount < 8 -> PathStyle.STRAIGHT
                styleRoll < 29 -> PathStyle.COMPACT
                styleRoll < 70 -> PathStyle.SPIRAL
                else -> PathStyle.WINDING
            }
            val previous = head.move(direction.opposite)
            if (!inside(head, rows, columns) || !inside(previous, rows, columns) ||
                head in occupied || previous in occupied ||
                !rayIsClear(head, direction, occupied, rows, columns)
            ) {
                consecutiveMisses++
                continue
            }

            val headToTail = mutableListOf(head, previous)
            val targetLength = when (pathStyle) {
                PathStyle.STRAIGHT -> 3 + random.nextInt(8)
                PathStyle.COMPACT -> 5 + random.nextInt(6)
                PathStyle.SPIRAL -> 12 + random.nextInt(if (level < 8) 10 else 14)
                PathStyle.WINDING -> 8 + random.nextInt(if (level < 8) 8 else 11)
                PathStyle.FILLER -> 3 + random.nextInt(4)
            }
            var current = previous
            var cameFrom = head
            var previousWalkDirection = direction.opposite
            val clockwise = random.nextBoolean()
            var turnsMade = 0
            var stepsInSegment = 1
            val baseSpiralRadius = 2 + random.nextInt(2)
            var segmentTarget = when (pathStyle) {
                PathStyle.STRAIGHT -> targetLength
                PathStyle.COMPACT -> 2 + random.nextInt(3)
                PathStyle.SPIRAL -> baseSpiralRadius
                PathStyle.WINDING -> 2 + random.nextInt(3)
                PathStyle.FILLER -> 1 + random.nextInt(3)
            }

            while (headToTail.size < targetLength) {
                val candidates = Direction.entries.mapNotNull { walkDirection ->
                    val candidate = current.move(walkDirection)
                    if (inside(candidate, rows, columns) &&
                        candidate !in occupied &&
                        candidate !in headToTail &&
                        candidate != cameFrom
                    ) walkDirection to candidate else null
                }
                if (candidates.isEmpty()) break
                val turns = candidates.filter { it.first != previousWalkDirection }
                val pool = when (pathStyle) {
                    PathStyle.STRAIGHT -> candidates.filter { it.first == previousWalkDirection }
                    PathStyle.COMPACT -> {
                        if (stepsInSegment < segmentTarget) {
                            candidates.filter { it.first == previousWalkDirection }
                        } else {
                            turns.ifEmpty { candidates.filter { it.first == previousWalkDirection } }
                        }
                    }
                    PathStyle.SPIRAL -> {
                        if (stepsInSegment < segmentTarget) {
                            candidates.filter { it.first == previousWalkDirection }
                        } else {
                            val spiralTurn = previousWalkDirection.rotate(clockwise)
                            candidates.filter { it.first == spiralTurn }
                        }
                    }
                    PathStyle.WINDING -> {
                        val straight = candidates.filter { it.first == previousWalkDirection }
                        when {
                            stepsInSegment < 2 -> straight
                            stepsInSegment >= segmentTarget -> turns.ifEmpty { straight }
                            turns.isNotEmpty() && random.nextInt(100) < 34 -> turns
                            else -> straight.ifEmpty { turns }
                        }
                    }
                    PathStyle.FILLER -> {
                        val straight = candidates.filter { it.first == previousWalkDirection }
                        when {
                            stepsInSegment >= segmentTarget && turns.isNotEmpty() -> turns
                            straight.isNotEmpty() && random.nextInt(100) < 62 -> straight
                            else -> candidates
                        }
                    }
                }
                if (pool.isEmpty()) break
                val (walkDirection, next) = pool[random.nextInt(pool.size)]
                if (walkDirection == previousWalkDirection) {
                    stepsInSegment++
                } else {
                    turnsMade++
                    stepsInSegment = 1
                    segmentTarget = when (pathStyle) {
                        PathStyle.SPIRAL -> baseSpiralRadius + turnsMade / 2
                        PathStyle.COMPACT -> 2 + random.nextInt(4)
                        PathStyle.WINDING -> 2 + random.nextInt(4)
                        PathStyle.FILLER -> 1 + random.nextInt(3)
                        PathStyle.STRAIGHT -> targetLength
                    }
                }
                cameFrom = current
                current = next
                previousWalkDirection = walkDirection
                headToTail += next
            }

            val cells = headToTail.asReversed()
            val candidate = ArrowPiece(pieces.size, cells, direction)
            val ownBody = cells.dropLast(1).toSet()
            val turns = turnCount(cells)
            val minimumLength = when (pathStyle) {
                PathStyle.STRAIGHT, PathStyle.COMPACT -> 3
                PathStyle.SPIRAL -> if (occupied.size < totalCells * 0.68f) 9 else 6
                PathStyle.WINDING -> if (pieces.size < 40) 7 else 5
                PathStyle.FILLER -> 3
            }
            val enoughTurns = when (pathStyle) {
                PathStyle.STRAIGHT -> turns == 0
                PathStyle.COMPACT -> turns >= 1
                PathStyle.SPIRAL -> turns >= 3
                PathStyle.WINDING -> turns in 2..5
                PathStyle.FILLER -> turns <= 2
            }
            val crossesOlderExit = cells.any { it in clearNestingRays }
            val preferNested = pieces.size < 3 || crossesOlderExit ||
                occupied.size > totalCells * 0.55f || random.nextInt(100) < 8
            if (cells.size >= minimumLength && enoughTurns &&
                (turns > 0 || straightPieceCount < 12) &&
                canExit(candidate, ownBody, rows, columns) &&
                canExit(candidate, occupied, rows, columns) &&
                preferNested
            ) {
                pieces += candidate
                if (turns == 0) straightPieceCount++
                if (pathStyle == PathStyle.SPIRAL) spiralPieceCount++
                occupied += cells
                consecutiveMisses = 0
                exitOptions = availableExitHeads(occupied, rows, columns)
                centralExitOptions = exitOptions.filter { (cell, _) ->
                    cell.row in 5..34 && cell.col in 2..21
                }
                clearNestingRays = clearExitRays(pieces, occupied, rows, columns)
            } else {
                consecutiveMisses++
            }
        }

        // The reverse-order pass can leave interior pockets that no longer have a direct line to
        // an edge. Fill those pockets with short nested arrows, retaining only additions for
        // which the complete board still has a verified solution.
        var pocketMisses = 0
        var verifiedSolution = pieces.indices.reversed().toList()
        var pocketEmptyCells = allEmptyCells(occupied, rows, columns)
        while (pieces.size < maximumPieces &&
            occupied.size < desiredOccupiedCells &&
            pocketMisses < 2_500
        ) {
            val cells = buildPocketPath(random, pocketEmptyCells, occupied, rows, columns)
            if (cells == null) {
                pocketMisses++
                continue
            }
            val beforeHead = cells[cells.lastIndex - 1]
            val head = cells.last()
            val direction = Direction.entries.first { candidateDirection ->
                beforeHead.move(candidateDirection) == head
            }
            val candidate = ArrowPiece(pieces.size, cells, direction)
            val candidateIsNested = !canExit(candidate, occupied, rows, columns)
            val candidateTurns = turnCount(cells)
            val updatedSolution = insertIntoSolution(
                candidate,
                pieces,
                occupied,
                verifiedSolution,
                rows,
                columns,
            )
            if ((candidateIsNested || occupied.size > totalCells * 0.82f) &&
                (candidateTurns > 0 || straightPieceCount < 12) &&
                canExit(candidate, cells.dropLast(1).toSet(), rows, columns) &&
                updatedSolution != null
            ) {
                pieces += candidate
                occupied += cells
                if (candidateTurns == 0) straightPieceCount++
                verifiedSolution = updatedSolution
                val newlyOccupied = cells.toSet()
                pocketEmptyCells = pocketEmptyCells.filterNot { it in newlyOccupied }
                pocketMisses = 0
            } else {
                pocketMisses++
            }
        }

        densifyByExtendingTails(
            random,
            pieces,
            occupied,
            verifiedSolution,
            desiredOccupiedCells,
            rows,
            columns,
        )
        reduceInitiallyClearArrows(pieces, rows, columns)

        // Extremely crowded seeds can stop early. A smaller, fully solvable board is preferable
        // to filling the target with a piece that invalidates the solution guarantee.
        return GeneratedLevel(level, rows, columns, pieces).also { levelCache[level] = it }
    }

    private fun turnCount(cells: List<Cell>): Int {
        if (cells.size < 3) return 0
        var turns = 0
        var previousDx = cells[1].col - cells[0].col
        var previousDy = cells[1].row - cells[0].row
        for (index in 2 until cells.size) {
            val dx = cells[index].col - cells[index - 1].col
            val dy = cells[index].row - cells[index - 1].row
            if (dx != previousDx || dy != previousDy) turns++
            previousDx = dx
            previousDy = dy
        }
        return turns
    }

    private fun Direction.rotate(clockwise: Boolean): Direction = if (clockwise) {
        Direction.entries[(ordinal + 1) % Direction.entries.size]
    } else {
        Direction.entries[(ordinal + Direction.entries.size - 1) % Direction.entries.size]
    }

    private enum class PathStyle { STRAIGHT, COMPACT, SPIRAL, WINDING, FILLER }

    fun canExit(
        piece: ArrowPiece,
        occupiedByOtherPieces: Set<Cell>,
        rows: Int,
        columns: Int,
    ): Boolean {
        // The line is flexible: when released, its head moves forward while the rest of the
        // line follows the already drawn path. Therefore only the ray directly in front of the
        // arrowhead needs to be empty. Checking every segment as a rigid translation makes a
        // visually clear arrow incorrectly appear blocked.
        var cursor = piece.head.move(piece.direction)
        while (inside(cursor, rows, columns)) {
            if (cursor in occupiedByOtherPieces) return false
            cursor = cursor.move(piece.direction)
        }
        return true
    }

    private fun inside(cell: Cell, rows: Int, columns: Int): Boolean =
        cell.row in 0 until rows && cell.col in 0 until columns

    private fun rayIsClear(
        head: Cell,
        direction: Direction,
        occupied: Set<Cell>,
        rows: Int,
        columns: Int,
    ): Boolean {
        var cursor = head.move(direction)
        while (inside(cursor, rows, columns)) {
            if (cursor in occupied) return false
            cursor = cursor.move(direction)
        }
        return true
    }

    private fun availableExitHeads(
        occupied: Set<Cell>,
        rows: Int,
        columns: Int,
    ): List<Pair<Cell, Direction>> = buildList {
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val head = Cell(row, column)
                if (head in occupied) continue
                for (direction in Direction.entries) {
                    val previous = head.move(direction.opposite)
                    if (inside(previous, rows, columns) && previous !in occupied &&
                        rayIsClear(head, direction, occupied, rows, columns)
                    ) {
                        add(head to direction)
                    }
                }
            }
        }
    }

    private fun buildPocketPath(
        random: Random,
        emptyCells: List<Cell>,
        occupied: Set<Cell>,
        rows: Int,
        columns: Int,
    ): List<Cell>? {
        if (emptyCells.size < 3) return null
        val cells = mutableListOf(emptyCells[random.nextInt(emptyCells.size)])
        val targetLength = 3 + random.nextInt(6)
        val clockwise = random.nextBoolean()
        val spiralLike = random.nextInt(100) < 62
        var direction: Direction? = null
        var segmentLength = 0
        var segmentTarget = 2 + random.nextInt(3)

        while (cells.size < targetLength) {
            val current = cells.last()
            val candidates = Direction.entries.filter { walkDirection ->
                val next = current.move(walkDirection)
                inside(next, rows, columns) && next !in occupied && next !in cells
            }
            if (candidates.isEmpty()) break
            val nextDirection = if (direction == null) {
                candidates[random.nextInt(candidates.size)]
            } else {
                val straight = candidates.filter { it == direction }
                val preferredTurn = direction.rotate(clockwise)
                when {
                    segmentLength < segmentTarget && straight.isNotEmpty() -> direction
                    spiralLike && preferredTurn in candidates -> preferredTurn
                    straight.isNotEmpty() && random.nextInt(100) < 42 -> direction
                    else -> candidates[random.nextInt(candidates.size)]
                }
            }
            if (nextDirection == direction) {
                segmentLength++
            } else {
                direction = nextDirection
                segmentLength = 1
                segmentTarget = 2 + random.nextInt(4)
            }
            cells += current.move(nextDirection)
        }
        return cells.takeIf { it.size >= 3 }
    }

    private fun allEmptyCells(
        occupied: Set<Cell>,
        rows: Int,
        columns: Int,
    ): List<Cell> = buildList {
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val cell = Cell(row, column)
                if (cell !in occupied) add(cell)
            }
        }
    }

    /**
     * Finds a safe point at which to remove [candidate] within an already verified solution.
     * Only the candidate is new, so an existing arrow can become invalid solely when the new
     * body crosses its ray. This is much cheaper than resolving the entire board after each fill.
     */
    private fun insertIntoSolution(
        candidate: ArrowPiece,
        pieces: List<ArrowPiece>,
        occupied: Set<Cell>,
        solution: List<Int>,
        rows: Int,
        columns: Int,
    ): List<Int>? {
        val piecesById = pieces.associateBy { it.id }
        val remainingCells = occupied.toMutableSet()
        val result = mutableListOf<Int>()
        var candidatePending = true
        val candidateCells = candidate.cells.toSet()

        for (pieceId in solution) {
            if (candidatePending && canExit(candidate, remainingCells, rows, columns)) {
                result += candidate.id
                candidatePending = false
            }
            val piece = piecesById[pieceId] ?: return null
            if (candidatePending && rayIntersects(piece, candidateCells, rows, columns)) return null
            result += pieceId
            remainingCells.removeAll(piece.cells.toSet())
        }
        if (candidatePending) result += candidate.id
        return result
    }

    private fun rayIntersects(
        piece: ArrowPiece,
        cells: Set<Cell>,
        rows: Int,
        columns: Int,
    ): Boolean {
        var cursor = piece.head.move(piece.direction)
        while (inside(cursor, rows, columns)) {
            if (cursor in cells) return true
            cursor = cursor.move(piece.direction)
        }
        return false
    }

    private fun rayContains(
        piece: ArrowPiece,
        cell: Cell,
        rows: Int,
        columns: Int,
    ): Boolean {
        var cursor = piece.head.move(piece.direction)
        while (inside(cursor, rows, columns)) {
            if (cursor == cell) return true
            cursor = cursor.move(piece.direction)
        }
        return false
    }

    /**
     * Absorbs isolated empty cells into nearby tails. A new tail cell is safe when it does not
     * cross the exit ray of any arrow removed before its owner in the verified solution.
     */
    private fun densifyByExtendingTails(
        random: Random,
        pieces: MutableList<ArrowPiece>,
        occupied: MutableSet<Cell>,
        solution: List<Int>,
        targetOccupiedCells: Int,
        rows: Int,
        columns: Int,
    ) {
        val solutionPosition = solution.withIndex().associate { it.value to it.index }
        val extensionCounts = IntArray(pieces.size)
        while (occupied.size < targetOccupiedCells) {
            val options = mutableListOf<TailExtension>()
            for (piece in pieces) {
                if (extensionCounts[piece.id] >= 3) continue
                val tail = piece.cells.first()
                val next = piece.cells[1]
                val straightCell = Cell(
                    tail.row - (next.row - tail.row),
                    tail.col - (next.col - tail.col),
                )
                for (direction in Direction.entries) {
                    val cell = tail.move(direction)
                    if (!inside(cell, rows, columns) || cell in occupied) continue
                    if (rayContains(piece, cell, rows, columns)) continue
                    val ownerPosition = solutionPosition[piece.id] ?: continue
                    var safe = true
                    for (index in 0 until ownerPosition) {
                        if (rayContains(pieces[solution[index]], cell, rows, columns)) {
                            safe = false
                            break
                        }
                    }
                    if (safe) {
                        options += TailExtension(
                            piece.id,
                            cell,
                            continuesStraight = cell == straightCell,
                            extendsLongArrow = piece.cells.size >= 8,
                        )
                    }
                }
            }
            if (options.isEmpty()) break
            val preferred = options.filter { it.continuesStraight && it.extendsLongArrow }
                .ifEmpty { options.filter { it.continuesStraight } }
                .ifEmpty { options.filter { it.extendsLongArrow } }
                .ifEmpty { options }
            val choice = preferred[random.nextInt(preferred.size)]
            val piece = pieces[choice.pieceId]
            pieces[choice.pieceId] = piece.copy(cells = listOf(choice.cell) + piece.cells)
            occupied += choice.cell
            extensionCounts[choice.pieceId]++
        }
    }

    /** Flip eligible paths so the visible board starts with a small set of meaningful choices. */
    private fun reduceInitiallyClearArrows(
        pieces: MutableList<ArrowPiece>,
        rows: Int,
        columns: Int,
    ) {
        var engine = GameEngine(GeneratedLevel(0, rows, columns, pieces))
        val targetClearCount = max(3, (pieces.size + 3) / 4)
        var clearIds = engine.clearPieceIds()
        var changed = true
        while (clearIds.size > targetClearCount && changed) {
            changed = false
            for (pieceId in clearIds.asReversed()) {
                val original = pieces[pieceId]
                val reversedCells = original.cells.asReversed()
                val beforeHead = reversedCells[reversedCells.lastIndex - 1]
                val head = reversedCells.last()
                val reversedDirection = Direction.entries.first { beforeHead.move(it) == head }
                val reversed = original.copy(cells = reversedCells, direction = reversedDirection)
                if (!canExit(
                        reversed,
                        reversed.cells.dropLast(1).toSet(),
                        rows,
                        columns,
                    )
                ) continue
                val occupiedByOthers = pieces.asSequence()
                    .filter { it.id != pieceId }
                    .flatMap { it.cells.asSequence() }
                    .toHashSet()
                if (canExit(reversed, occupiedByOthers, rows, columns)) continue
                val tentative = pieces.toMutableList().also { it[pieceId] = reversed }
                val tentativeEngine = GameEngine(GeneratedLevel(0, rows, columns, tentative))
                if (tentativeEngine.solution() != null) {
                    pieces[pieceId] = reversed
                    engine = tentativeEngine
                    changed = true
                    break
                }
            }
            if (changed) {
                clearIds = engine.clearPieceIds()
                continue
            }

            // If neither endpoint orientation can be nested, add one final head segment into a
            // free neighbouring cell. This both fills a leftover gap and gives the arrow a new,
            // genuinely blocked exit direction.
            val occupied = pieces.asSequence().flatMap { it.cells.asSequence() }.toHashSet()
            for (pieceId in clearIds.asReversed()) {
                val original = pieces[pieceId]
                for (newDirection in Direction.entries) {
                    val newHead = original.head.move(newDirection)
                    if (!inside(newHead, rows, columns) || newHead in occupied) continue
                    val extended = original.copy(
                        cells = original.cells + newHead,
                        direction = newDirection,
                    )
                    val occupiedByOthers = occupied - original.cells.toSet()
                    if (!canExit(extended, extended.cells.dropLast(1).toSet(), rows, columns) ||
                        canExit(extended, occupiedByOthers, rows, columns)
                    ) continue
                    val tentative = pieces.toMutableList().also { it[pieceId] = extended }
                    val tentativeEngine = GameEngine(GeneratedLevel(0, rows, columns, tentative))
                    val tentativeClearIds = tentativeEngine.clearPieceIds()
                    if (tentativeEngine.solution() != null && tentativeClearIds.size < clearIds.size) {
                        pieces[pieceId] = extended
                        engine = tentativeEngine
                        clearIds = tentativeClearIds
                        changed = true
                        break
                    }
                }
                if (changed) break
            }
        }
    }

    private fun clearExitRays(
        pieces: List<ArrowPiece>,
        occupied: Set<Cell>,
        rows: Int,
        columns: Int,
    ): Set<Cell> = buildSet {
        for (piece in pieces) {
            val otherCells = occupied - piece.cells.toSet()
            if (!canExit(piece, otherCells, rows, columns)) continue
            var cursor = piece.head.move(piece.direction)
            while (inside(cursor, rows, columns)) {
                add(cursor)
                cursor = cursor.move(piece.direction)
            }
        }
    }

    private data class TailExtension(
        val pieceId: Int,
        val cell: Cell,
        val continuesStraight: Boolean,
        val extendsLongArrow: Boolean,
    )

}

enum class MoveResult { REMOVED, BLOCKED, COMPLETED, GAME_OVER, IGNORED }

data class CompletionStats(
    val hearts: Int,
    val elapsedMs: Long,
    val usedHint: Boolean,
)

object RewardCalculator {
    const val TIME_LIMIT_MS = 5 * 60 * 1_000L + 30_000L

    /**
     * 40 base coins, 30 for solving without a hint, 15 per remaining heart, and up to
     * 60 time coins (one coin per five seconds remaining).
     */
    fun coins(stats: CompletionStats): Int {
        val noHintBonus = if (stats.usedHint) 0 else 30
        val heartBonus = stats.hearts.coerceIn(0, 3) * 15
        val remainingMs = (TIME_LIMIT_MS - stats.elapsedMs).coerceIn(0L, TIME_LIMIT_MS)
        val timeBonus = (remainingMs / 5_000L).toInt().coerceIn(0, 60)
        return 40 + noHintBonus + heartBonus + timeBonus
    }

    /**
     * Three stars reward an accurate, unassisted clear with more than two minutes left. A clear
     * in the final minute earns one star; every other successful run earns two.
     */
    fun stars(stats: CompletionStats): Int {
        val remainingMs = (TIME_LIMIT_MS - stats.elapsedMs).coerceIn(0L, TIME_LIMIT_MS)
        return when {
            remainingMs > 2 * 60 * 1_000L && stats.hearts == 3 && !stats.usedHint -> 3
            remainingMs < 60 * 1_000L -> 1
            else -> 2
        }
    }
}

class GameEngine(
    val board: GeneratedLevel,
    removedPieceIds: Set<Int> = emptySet(),
    initialHearts: Int = 3,
) {
    private val activeIds = board.pieces.mapTo(linkedSetOf()) { it.id }
    var hearts: Int = initialHearts.coerceIn(0, 3)
        private set

    init {
        activeIds.removeAll(removedPieceIds)
    }

    val activePieces: List<ArrowPiece>
        get() = board.pieces.filter { it.id in activeIds }

    val removedIds: Set<Int>
        get() = board.pieces.asSequence().map { it.id }.filter { it !in activeIds }.toSet()

    val remainingCount: Int get() = activeIds.size
    val isComplete: Boolean get() = activeIds.isEmpty()
    val isGameOver: Boolean get() = hearts == 0 && !isComplete

    fun piece(id: Int): ArrowPiece? = board.pieces.firstOrNull { it.id == id && id in activeIds }

    fun isClear(id: Int): Boolean {
        val piece = piece(id) ?: return false
        val blockingCells = activePieces.asSequence()
            .flatMap { it.cells.asSequence() }
            .toHashSet()
        return LevelGenerator.canExit(piece, blockingCells, board.rows, board.columns)
    }

    fun clearPieceIds(): List<Int> = activeIds.filter(::isClear)

    fun tap(id: Int): MoveResult {
        if (isGameOver || isComplete || id !in activeIds) return MoveResult.IGNORED
        if (!isClear(id)) {
            hearts = max(0, hearts - 1)
            return if (hearts == 0) MoveResult.GAME_OVER else MoveResult.BLOCKED
        }
        activeIds.remove(id)
        return if (activeIds.isEmpty()) MoveResult.COMPLETED else MoveResult.REMOVED
    }

    /** Returns one removable arrow, preferring the arrow that unlocks the most crowded area. */
    fun hint(): Int? = clearPieceIds().maxByOrNull { id ->
        val piece = piece(id) ?: return@maxByOrNull 0
        piece.cells.size
    }

    /** Removes a removable arrow without risking a heart. Used by the earned auto-clear booster. */
    fun autoClear(): Pair<Int, MoveResult>? {
        val id = hint() ?: return null
        return id to tap(id)
    }

    /** Validates solvability without changing this engine, useful for tests and diagnostics. */
    fun solution(): List<Int>? {
        val remaining = activeIds.toMutableSet()
        val answer = ArrayDeque<Int>()
        while (remaining.isNotEmpty()) {
            val occupied = board.pieces.asSequence()
                .filter { it.id in remaining }
                .flatMap { it.cells.asSequence() }
                .toHashSet()
            val clear = board.pieces.firstOrNull { piece ->
                piece.id in remaining && LevelGenerator.canExit(
                    piece,
                    occupied,
                    board.rows,
                    board.columns,
                )
            } ?: return null
            remaining.remove(clear.id)
            answer.add(clear.id)
        }
        return answer.toList()
    }
}
