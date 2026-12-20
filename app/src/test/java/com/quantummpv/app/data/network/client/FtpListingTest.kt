package com.quantummpv.app.data.network.client

import java.io.IOException
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FtpListingTest {
  private class FakeSession(
    override var replyCode: Int = FTPReply.COMMAND_OK,
    var mlsd: ((String) -> Array<FTPFile>?)? = null,
    var mlst: ((String) -> FTPFile?)? = null,
    var cwd: ((String) -> Boolean) = { true },
    var list: (() -> Array<FTPFile>) = { emptyArray() },
    var listReplyCode: Int? = null,
  ) : FtpListingSession {
    val cwdCalls = mutableListOf<String>()
    val mlsdCalls = mutableListOf<String>()
    val mlstCalls = mutableListOf<String>()
    var listCalls = 0
    var disconnected = false

    override fun mlistDir(directory: String): Array<FTPFile>? {
      mlsdCalls += directory
      return mlsd?.invoke(directory)
    }

    override fun mlistFile(path: String): FTPFile? {
      mlstCalls += path
      return mlst?.invoke(path)
    }

    override fun changeWorkingDirectory(path: String): Boolean {
      cwdCalls += path
      return cwd(path)
    }

    override fun listFiles(): Array<FTPFile> {
      listCalls++
      val entries = list()
      listReplyCode?.let { replyCode = it }
      return entries
    }

    override fun disconnect() {
      disconnected = true
    }
  }

  private fun ftpFile(entryName: String, dir: Boolean = false): FTPFile {
    val ctor = FTPFile::class.java.getDeclaredConstructor(String::class.java).apply { isAccessible = true }
    return ctor.newInstance(entryName).apply {
      name = entryName
      type = if (dir) FTPFile.DIRECTORY_TYPE else FTPFile.FILE_TYPE
    }
  }

  @Test
  fun mlsdIsUsedWithLiteralPathWithoutChangingDirectory() {
    val entries = arrayOf(ftpFile("episode 1.mkv"), ftpFile("[Group] Show", dir = true))
    val session = FakeSession(mlsd = { entries })
    val result = FtpListing.list(session, "/media/[Group] Show", "/home")
    assertArrayEquals(entries, result)
    assertEquals(listOf("/media/[Group] Show"), session.mlsdCalls)
    assertTrue(session.cwdCalls.isEmpty())
    assertEquals(0, session.listCalls)
  }

  @Test
  fun mlsdFailureFallsBackToLiteralDirectoryEntryAndBareList() {
    val entries = arrayOf(ftpFile("a.mkv"))
    val session =
      FakeSession(
        mlsd = { throw IOException("500 MLSD not understood") },
        list = { entries },
      )
    val result = FtpListing.list(session, "/media/[Group] Show", "/home")
    assertArrayEquals(entries, result)
    assertEquals(listOf("/media/[Group] Show", "/home"), session.cwdCalls)
    assertEquals(1, session.listCalls)
    assertFalse(session.disconnected)
  }

  @Test
  fun rejectedListIsAnErrorAndStillRestoresHome() {
    val session =
      FakeSession(
        replyCode = FTPReply.COMMAND_NOT_IMPLEMENTED,
        mlsd = { null },
        list = { emptyArray() },
      )
    val failure = runCatching { FtpListing.list(session, "/d", "/home") }.exceptionOrNull()
    assertTrue(failure is IOException)
    assertEquals(listOf("/d", "/home"), session.cwdCalls)
  }

  @Test
  fun failedHomeRestoreDisconnectsControlChannel() {
    val session =
      FakeSession(
        mlsd = { null },
        cwd = { it != "/home" },
      )
    val result = FtpListing.list(session, "/d", "/home")
    assertTrue(result.isEmpty())
    assertEquals(listOf("/d", "/home"), session.cwdCalls)
    assertTrue(session.disconnected)
  }

  @Test
  fun findUsesMlstFirstThenParentListing() {
    val direct = ftpFile("clip [1].mp4")
    val session = FakeSession() // no mlst on this server
    assertNull(FtpListing.find(session, "/media/clip [1].mp4", "/home"))
    assertEquals(listOf("/media/clip [1].mp4"), session.mlstCalls)
    assertEquals(listOf("/media"), session.mlsdCalls)

    val withMlst = FakeSession(mlst = { direct })
    assertEquals(direct, FtpListing.find(withMlst, "/media/clip [1].mp4", "/home"))
    assertTrue(withMlst.mlsdCalls.isEmpty())
  }

  @Test
  fun mlstRejectedFallsBackToParentListing() {
    val session =
      FakeSession(
        replyCode = FTPReply.COMMAND_NOT_IMPLEMENTED,
        mlst = { null },
        mlsd = { null },
        list = { arrayOf(ftpFile("x.mp4")) },
        listReplyCode = FTPReply.COMMAND_OK,
      )
    val result = FtpListing.find(session, "/media/x.mp4", "/home")
    assertEquals("x.mp4", result?.name)
    assertEquals(listOf("/media/x.mp4"), session.mlstCalls)
    assertEquals(listOf("/media"), session.mlsdCalls)
  }
}
