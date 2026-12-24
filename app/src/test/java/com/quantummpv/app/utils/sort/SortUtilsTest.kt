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
}
