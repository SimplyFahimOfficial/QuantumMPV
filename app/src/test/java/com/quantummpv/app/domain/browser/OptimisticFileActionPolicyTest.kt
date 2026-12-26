package com.quantummpv.app.domain.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OptimisticFileActionPolicyTest {
  private val a = BrowserEntry("/media/a.mp4", "a.mp4", false, "/media")
  private val b = BrowserEntry("/media/b.mp4", "b.mp4", false, "/media")

  @Test
  fun deleteAndMoveApplyImmediatelyAndRollbackRestoresOrder() {
    val before = listOf(a, b)
    val deleted = OptimisticFileActionPolicy.apply(before, OptimisticAction.Delete(a))
    assertEquals(listOf(b), deleted.entries)
    assertEquals(1, deleted.pending.size)
    val rolledBack = OptimisticFileActionPolicy.rollback(before, deleted.pending.single())
    assertEquals(before, rolledBack.entries)
    assertTrue(rolledBack.pending.isEmpty())

    val moved = BrowserEntry("/media/sub/a.mp4", "a.mp4", false, "/media/sub")
    val state = OptimisticFileActionPolicy.apply(before, OptimisticAction.Move(a, moved))
    assertEquals(listOf(b, moved), state.entries)
  }

  @Test
  fun undoRestoresDeletedMovedAndRenamedEntries() {
    val before = listOf(a, b)
    val afterDelete = OptimisticFileActionPolicy.apply(before, OptimisticAction.Delete(b))
    val restored = OptimisticFileActionPolicy.undo(afterDelete.entries, afterDelete.pending)
    assertEquals(before, restored)

    val renamed = OptimisticFileActionPolicy.apply(before, OptimisticAction.Rename(a, "new name.mp4"))
    assertEquals("new name.mp4", renamed.entries.first().displayName)
    assertEquals(before, OptimisticFileActionPolicy.undo(renamed.entries, renamed.pending))

    val moved = BrowserEntry("/media/sub/a.mp4", "a.mp4", false, "/media/sub")
    val movedState = OptimisticFileActionPolicy.apply(before, OptimisticAction.Move(a, moved))
    assertEquals(before.toSet(), OptimisticFileActionPolicy.undo(movedState.entries, movedState.pending).toSet())
  }

  @Test
  fun undoWindowExpiresAndRejectsFutureTimestamps() {
    assertTrue(OptimisticFileActionPolicy.canUndo(nowMs = 5_000, actionAtMs = 0))
    assertFalse(OptimisticFileActionPolicy.canUndo(nowMs = 9_000, actionAtMs = 0))
    assertFalse(OptimisticFileActionPolicy.canUndo(nowMs = 100, actionAtMs = 500))
  }
}
