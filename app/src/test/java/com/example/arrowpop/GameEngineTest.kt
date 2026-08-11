package com.example.arrowpop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameEngineTest {
    @Test
    fun generatedLevelsAreDeterministicAndSolvable() {
        for (level in 1..50) {
            val first = LevelGenerator.generate(level)
            val second = LevelGenerator.generate(level)
            assertEquals("level $level should be deterministic", first, second)
            assertEquals("level $level should use 40 rows", 40, first.rows)
            assertEquals("level $level should use 24 columns", 24, first.columns)
            val occupiedCells = first.pieces.sumOf { it.cells.size }
            val centralCells = first.pieces.flatMap { it.cells }
                .count { it.row in 11..28 && it.col in 6..17 }
            val multiTurnPieces = first.pieces.count { turnCount(it.cells) >= 2 }
            val spiralPieces = first.pieces.count { isSpiralLike(it.cells) }
            val straightPieces = first.pieces.count { turnCount(it.cells) == 0 }
            val shortPieces = first.pieces.count { it.cells.size <= 6 }
            val longPieces = first.pieces.count { it.cells.size >= 8 }
            assertTrue(
                "level $level should be dense, got ${first.pieces.size} pieces / $occupiedCells occupied cells / $centralCells central cells",
                first.pieces.size >= 100 && occupiedCells >= 835 && centralCells >= 155,
            )
            assertTrue("level $level must not contain short arrows", first.pieces.all { it.cells.size >= 3 })
            assertTrue(
                "level $level should retain a substantial winding mix, got $multiTurnPieces / ${first.pieces.size}",
                multiTurnPieces >= first.pieces.size * 2 / 5,
            )
            assertTrue(
                "level $level should contain rectangular spiral arrows, got $spiralPieces / ${first.pieces.size}",
                spiralPieces >= maxOf(6, first.pieces.size / 10),
            )
            assertTrue(
                "level $level should contain a small straight-arrow mix, got $straightPieces / ${first.pieces.size}",
                straightPieces >= 4 && straightPieces <= first.pieces.size / 5,
            )
            assertTrue(
                "level $level should mix short and long arrows, got $shortPieces short / $longPieces long",
                shortPieces >= 10 && longPieces >= maxOf(12, first.pieces.size / 4),
            )
            val initiallyClear = GameEngine(first).clearPieceIds().size
            assertTrue(
                "level $level should not expose one whole side initially, got $initiallyClear / ${first.pieces.size} clear",
                initiallyClear <= (first.pieces.size * 3 + 9) / 10,
            )
            assertNotNull("level $level should have a solution", GameEngine(first).solution())
        }
    }

    @Test
    fun arrowCannotLeaveWhenAnotherPieceIsAhead() {
        val moving = ArrowPiece(0, listOf(Cell(2, 0), Cell(2, 1)), Direction.RIGHT)
        val blocker = ArrowPiece(1, listOf(Cell(1, 3), Cell(2, 3)), Direction.DOWN)
        val engine = GameEngine(GeneratedLevel(1, 5, 5, listOf(moving, blocker)))

        assertFalse(engine.isClear(0))
        assertEquals(MoveResult.BLOCKED, engine.tap(0))
        assertEquals(2, engine.hearts)
    }

    @Test
    fun blockerAlignedWithTheBodyDoesNotBlockAVisuallyClearHead() {
        val moving = ArrowPiece(
            0,
            listOf(Cell(1, 0), Cell(2, 0), Cell(2, 1)),
            Direction.RIGHT,
        )
        // This piece is to the right of the tail, but not in front of the arrowhead.
        val unrelated = ArrowPiece(1, listOf(Cell(0, 3), Cell(1, 3)), Direction.UP)
        val engine = GameEngine(GeneratedLevel(1, 5, 5, listOf(moving, unrelated)))

        assertTrue(engine.isClear(0))
    }

    @Test
    fun spiralArrowCannotExitThroughItsOwnBody() {
        val selfCrossing = ArrowPiece(
            0,
            listOf(Cell(1, 2), Cell(1, 1), Cell(2, 1), Cell(2, 2)),
            Direction.UP,
        )
        val engine = GameEngine(GeneratedLevel(1, 5, 5, listOf(selfCrossing)))

        assertFalse(engine.isClear(0))
        assertEquals(MoveResult.BLOCKED, engine.tap(0))
        assertEquals(2, engine.hearts)
        assertEquals(null, engine.solution())
    }

    @Test
    fun removingBlockerUnlocksArrowAndCompletesBoard() {
        val moving = ArrowPiece(0, listOf(Cell(2, 0), Cell(2, 1)), Direction.RIGHT)
        val blocker = ArrowPiece(1, listOf(Cell(1, 3), Cell(2, 3)), Direction.DOWN)
        val engine = GameEngine(GeneratedLevel(1, 5, 5, listOf(moving, blocker)))

        assertTrue(engine.isClear(1))
        assertEquals(MoveResult.REMOVED, engine.tap(1))
        assertTrue(engine.isClear(0))
        assertEquals(MoveResult.COMPLETED, engine.tap(0))
        assertTrue(engine.isComplete)
    }

    @Test
    fun threeBlockedTapsEndTheRun() {
        val moving = ArrowPiece(0, listOf(Cell(2, 0), Cell(2, 1)), Direction.RIGHT)
        val blocker = ArrowPiece(1, listOf(Cell(1, 3), Cell(2, 3)), Direction.DOWN)
        val engine = GameEngine(GeneratedLevel(1, 5, 5, listOf(moving, blocker)))

        assertEquals(MoveResult.BLOCKED, engine.tap(0))
        assertEquals(MoveResult.BLOCKED, engine.tap(0))
        assertEquals(MoveResult.GAME_OVER, engine.tap(0))
        assertTrue(engine.isGameOver)
        assertEquals(MoveResult.IGNORED, engine.tap(1))
    }

    @Test
    fun coinRewardUsesHintsHeartsAndCompletionTime() {
        val perfect = RewardCalculator.coins(CompletionStats(3, 0L, usedHint = false))
        val assisted = RewardCalculator.coins(CompletionStats(3, 0L, usedHint = true))
        val damaged = RewardCalculator.coins(CompletionStats(1, 0L, usedHint = false))
        val slow = RewardCalculator.coins(
            CompletionStats(3, RewardCalculator.TIME_LIMIT_MS, usedHint = false),
        )

        assertEquals(175, perfect)
        assertEquals(30, perfect - assisted)
        assertEquals(30, perfect - damaged)
        assertEquals(60, perfect - slow)
    }

    @Test
    fun starRatingUsesTimeAccuracyAndHints() {
        assertEquals(330_000L, RewardCalculator.TIME_LIMIT_MS)
        assertEquals(3, RewardCalculator.stars(CompletionStats(3, 209_999L, usedHint = false)))
        assertEquals(2, RewardCalculator.stars(CompletionStats(3, 210_000L, usedHint = false)))
        assertEquals(2, RewardCalculator.stars(CompletionStats(2, 120_000L, usedHint = false)))
        assertEquals(2, RewardCalculator.stars(CompletionStats(3, 120_000L, usedHint = true)))
        assertEquals(2, RewardCalculator.stars(CompletionStats(3, 270_000L, usedHint = false)))
        assertEquals(1, RewardCalculator.stars(CompletionStats(3, 270_001L, usedHint = false)))
    }

    private fun turnCount(cells: List<Cell>): Int {
        if (cells.size < 3) return 0
        return (2 until cells.size).count { index ->
            val beforeDx = cells[index - 1].col - cells[index - 2].col
            val beforeDy = cells[index - 1].row - cells[index - 2].row
            val dx = cells[index].col - cells[index - 1].col
            val dy = cells[index].row - cells[index - 1].row
            dx != beforeDx || dy != beforeDy
        }
    }

    private fun isSpiralLike(cells: List<Cell>): Boolean {
        val turnSigns = mutableListOf<Int>()
        for (index in 2 until cells.size) {
            val beforeDx = cells[index - 1].col - cells[index - 2].col
            val beforeDy = cells[index - 1].row - cells[index - 2].row
            val dx = cells[index].col - cells[index - 1].col
            val dy = cells[index].row - cells[index - 1].row
            val cross = beforeDx * dy - beforeDy * dx
            if (cross != 0) turnSigns += cross
        }
        return turnSigns.size >= 3 && turnSigns.all { it == turnSigns.first() }
    }
}
