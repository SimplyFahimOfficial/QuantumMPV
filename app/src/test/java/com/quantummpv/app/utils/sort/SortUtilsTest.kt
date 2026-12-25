package com.quantummpv.app.utils.sort

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SortUtilsTest {
  private val natural = SortUtils.NaturalOrderComparator.DEFAULT

  private fun sorted(vararg names: String) = names.sortedWith(natural)

  @Test
  fun numbersCompareByValueNotByCharacter() {
    assertEquals(listOf("ep2", "ep10", "ep100"), sorted("ep100", "ep2", "ep10"))
  }

  @Test
  fun numbersBeyondIntRangeStillCompareNumerically() {
    assertTrue(natural.compare("x99999999999", "x100000000000") < 0)
    assertTrue(natural.compare("x2147483648", "x2147483647") > 0)
  }

  @Test
  fun veryLongDigitRunsCompareWithoutOverflow() {
    val nine = "9".repeat(60)
    val ten = "1" + "0".repeat(60)
    assertTrue(natural.compare("a$nine", "a$ten") < 0)
    assertEquals(0, natural.compare("a$nine", "a$nine"))
  }

  @Test
  fun leadingZerosDoNotChangeTheValue() {
    assertEquals(0, natural.compare("a007", "a7"))
    assertEquals(0, natural.compare("a000", "a0"))
    assertTrue(natural.compare("a007b", "a7a") > 0)
    assertTrue(natural.compare("a010", "a9") > 0)
  }

  @Test
  fun equalNumbersFallThroughToTheTextAfterThem() {
    assertEquals(listOf("a5b", "a5c", "a6a"), sorted("a6a", "a5c", "a5b"))
  }

  @Test
  fun digitsOfAnyScriptSortLikeTheirAsciiDigitsAgainstNonDigits() {
    val a = "x100000000000.mp4"
    val b = "xa.mp4"
    val c = "x" + "\u0669".repeat(11) + ".mp4"
    assertTrue(natural.compare(c, a) < 0 && natural.compare(a, b) < 0 && natural.compare(c, b) < 0)
    val all = listOf(a, b, c)
    assertEquals(sorted(*all.toTypedArray()), sorted(*all.reversed().toTypedArray()))
  }

  @Test
  fun theOrderIsTransitiveAcrossMixedScriptsAndPunctuation() {
    val names =
      listOf("", "a", "A", "x", "(1)", "-5", "1", "2", "10", "01", "\u0662", "\u0669\u0669", "3000000000", "x100000000000", "x\u0669\u0669\u0669\u0669\u0669\u0669\u0669\u0669\u0669\u0669\u0669", "xa", "x_", "x.5", "x\uFF11", "\uFF12\uFF10a", "20a", "20b")
    for (p in names) {
      for (q in names) {
        for (r in names) {
      if (natural.compare(p, q) <= 0 && natural.compare(q, r) <= 0) {
        assertTrue("$p <= $q <= $r", natural.compare(p, r) <= 0)
      }
    }
      }
    }
    for (p in names) for (q in names) assertEquals(-Integer.signum(natural.compare(p, q)), Integer.signum(natural.compare(q, p)))
  }
}
