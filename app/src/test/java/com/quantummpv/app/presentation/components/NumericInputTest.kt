package com.quantummpv.app.presentation.components

import org.junit.Assert.assertEquals
import org.junit.Test
import java.text.DecimalFormatSymbols
import java.util.Locale

class NumericInputTest {
  @Test
  fun localeSeparatorsMinusSignsAndDigitsBecomePlainNumbers() {
    val german = DecimalFormatSymbols.getInstance(Locale.GERMANY)
    assertEquals("1.5", normalizeNumericInput(" 1,5 ", german))
    assertEquals("-2.25", normalizeNumericInput("\u22122,25", german))
    assertEquals("12", normalizeNumericInput("\u0661\u0662", DecimalFormatSymbols.getInstance(Locale.US)))
    assertEquals("abc", normalizeNumericInput("abc", german))
    val arabic = DecimalFormatSymbols.getInstance(Locale.forLanguageTag("ar-EG"))
    assertEquals("-1.5", normalizeNumericInput("%.1f".format(Locale.forLanguageTag("ar-EG"), -1.5f), arabic))
  }
}
