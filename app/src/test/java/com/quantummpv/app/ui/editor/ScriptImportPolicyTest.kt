/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptImportPolicyTest {
  @Test
  fun acceptsContentUrisWithSafeScriptNames() {
    assertEquals(
      ScriptImportPolicy.SafeImport("chapters.lua", "lua"),
      ScriptImportPolicy.acceptImport("content", "chapters.lua", 1024L),
    )
    assertEquals(
      ScriptImportPolicy.SafeImport("stats.js", "js"),
      ScriptImportPolicy.acceptImport("CONTENT", "/storage/emulated/0/Download/stats.js", null),
    )
  }

  @Test
  fun rejectsNonContentSchemesOversizeAndTraversalNames() {
    assertNull(ScriptImportPolicy.acceptImport("file", "chapters.lua", 10L))
    assertNull(ScriptImportPolicy.acceptImport(null, "chapters.lua", 10L))
    assertNull(ScriptImportPolicy.acceptImport("content", "chapters.lua", ScriptImportPolicy.MAX_IMPORT_BYTES + 1))
    assertNull(ScriptImportPolicy.acceptImport("content", "chapters.lua", -1L))
    assertNull(ScriptImportPolicy.sanitizeImportedName(".."))
    assertNull(ScriptImportPolicy.sanitizeImportedName(".hidden.lua"))
    assertNull(ScriptImportPolicy.sanitizeImportedName("bad\u0000name.lua"))
    assertNull(ScriptImportPolicy.sanitizeImportedName("script.exe"))
    assertNull(ScriptImportPolicy.sanitizeImportedName("lua"))
    assertNull(ScriptImportPolicy.sanitizeImportedName(""))
  }

  @Test
  fun extensionAndMimeAreNormalized() {
    assertEquals(ScriptImportPolicy.SafeImport("mpv.conf", "conf"), ScriptImportPolicy.sanitizeImportedName("mpv.CONF"))
    assertEquals("text/plain", ScriptImportPolicy.mimeTypeFor("LUA"))
    assertEquals("application/octet-stream", ScriptImportPolicy.mimeTypeFor("sh"))
  }

  @Test
  fun externalOpenRequiresSavedScriptWithoutPendingEdits() {
    assertTrue(ScriptImportPolicy.canOpenExternally(isNewScript = false, hasUnsavedChanges = false))
    assertFalse(ScriptImportPolicy.canOpenExternally(isNewScript = false, hasUnsavedChanges = true))
    assertFalse(ScriptImportPolicy.canOpenExternally(isNewScript = true, hasUnsavedChanges = false))
  }
}
