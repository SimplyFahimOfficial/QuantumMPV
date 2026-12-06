package com.quantummpv.app.data.network.client

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class FtpListingTest {
  private fun file(name: String) = FTPFile().apply { this.name = name }

  @Test
  fun mlsdTakesAPlainPathSoBracketsAreNotAPattern() {
    val client = mockk<FTPClient>()
    every { client.mlistDir("/[Group] Show") } returns arrayOf(file("a.mkv"))
    every { client.replyCode } returns 226
    assertEquals(listOf("a.mkv"), FtpListing.list(client, "/[Group] Show", "/").map { it.name })
    verify(exactly = 0) { client.listFiles(any<String>()) }
  }

  @Test
  fun withoutMlsdTheDirectoryIsEnteredAndListedBare() {
    val client = mockk<FTPClient>()
    every { client.mlistDir(any<String>()) } returns emptyArray()
    every { client.replyCode } returnsMany listOf(500, 226)
    every { client.changeWorkingDirectory(any()) } returns true
    every { client.listFiles() } returns arrayOf(file("b.mkv"))
    assertEquals(listOf("b.mkv"), FtpListing.list(client, "/[x]*?", "/home").map { it.name })
    verify(exactly = 0) { client.listFiles(any<String>()) }
    verify { client.changeWorkingDirectory("/[x]*?"); client.changeWorkingDirectory("/home") }
  }

  @Test
  fun aRejectedBareListingFailsInsteadOfLookingEmpty() {
    val client = mockk<FTPClient>()
    every { client.mlistDir(any<String>()) } returns emptyArray()
    every { client.replyCode } returnsMany listOf(500, 425)
    every { client.changeWorkingDirectory(any()) } returns true
    every { client.listFiles() } returns emptyArray()
    assertThrows(IOException::class.java) { FtpListing.list(client, "/d", "/") }
    verify { client.changeWorkingDirectory("/") }
  }

  @Test
  fun aMissingFileIsFoundThroughItsParent() {
    val client = mockk<FTPClient>()
    every { client.mlistFile(any()) } returns null
    every { client.mlistDir("/d") } returns arrayOf(file("[a].mkv"), file("c.mkv"))
    every { client.replyCode } returns 226
    assertEquals("[a].mkv", FtpListing.find(client, "/d/[a].mkv", "/")?.name)
    assertNull(FtpListing.find(client, "/d/none.mkv", "/"))
  }
}
