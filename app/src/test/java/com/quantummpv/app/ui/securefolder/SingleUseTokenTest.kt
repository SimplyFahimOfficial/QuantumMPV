package com.quantummpv.app.ui.securefolder

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SingleUseTokenTest {
  @Test
  fun issuedTokenCompletesExactlyOnce() {
    val tokens = SingleUseToken<Any>()
    val token = Any()
    tokens.issue(token)

    assertTrue(tokens.consume(token))
    assertFalse("a repeated callback must not reset again", tokens.consume(token))
  }

  @Test
  fun olderRequestIsRefusedOnceANewerOneIsIssued() {
    val tokens = SingleUseToken<Any>()
    val older = Any()
    val newer = Any()
    tokens.issue(older)
    tokens.issue(newer)

    assertFalse(tokens.consume(older))
    assertTrue(tokens.consume(newer))
  }

  @Test
  fun cancelledOrUnknownResultsNeverComplete() {
    val tokens = SingleUseToken<Any>()
    val token = Any()
    tokens.issue(token)
    tokens.clear(token)

    assertFalse(tokens.consume(token))
    assertFalse(tokens.consume(null))
    assertFalse(tokens.consume(Any()))
  }

  @Test
  fun staleCancelDoesNotRetireTheCurrentRequest() {
    val tokens = SingleUseToken<Any>()
    val stale = Any()
    val current = Any()
    tokens.issue(stale)
    tokens.issue(current)
    tokens.clear(stale)

    assertTrue(tokens.consume(current))
  }
}
