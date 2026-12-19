package com.quantummpv.app.data.network.client

import com.quantummpv.app.domain.network.DlnaPath
import com.quantummpv.app.domain.network.NetworkPath
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class DlnaXmlTest {
  private val location = "http://192.168.1.5:8200/rootDesc.xml".toHttpUrl()

  private fun description(control: String) =
    """<root xmlns="urn:schemas-upnp-org:device-1-0"><device><serviceList><service>
      <serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType>
      <controlURL>$control</controlURL></service></serviceList></device></root>"""

  private fun browse(didl: String): String {
    val escaped = didl.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    return """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><u:BrowseResponse xmlns:u="x">
      <Result>$escaped</Result><NumberReturned>2</NumberReturned><TotalMatches>2</TotalMatches>
      </u:BrowseResponse></s:Body></s:Envelope>"""
  }

  @Test
  fun descriptionResolvesTheControlUrlOnTheSameHost() {
    val device = DlnaXml.description(description("/ctl/ContentDir"), location)
    assertEquals("http://192.168.1.5:8200/ctl/ContentDir", device.controlUrl.toString())
  }

  @Test
  fun descriptionRejectsAControlUrlOnAnotherHostOrWithCredentials() {
    assertThrows(IOException::class.java) { DlnaXml.description(description("http://10.0.0.9/ctl"), location) }
    assertThrows(IOException::class.java) { DlnaXml.description(description("http://u:p@192.168.1.5/ctl"), location) }
  }

  @Test
  fun doctypesAndOversizedBodiesAreRefused() {
    assertThrows(IOException::class.java) {
      DlnaXml.description("<!DOCTYPE x [<!ENTITY a \"b\">]><root/>", location)
    }
    val big = object : java.io.InputStream() {
      override fun read(): Int = 'a'.code
      override fun read(b: ByteArray, off: Int, len: Int): Int = len
    }
    assertThrows(IOException::class.java) { DlnaXml.readBounded(big) }
    assertEquals("ok", DlnaXml.readBounded(ByteArrayInputStream("ok".toByteArray())))
  }

  @Test
  fun browseKeepsFoldersAndSameHostMediaOnly() {
    val didl =
      """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">
        <container id="1"><dc:title>Movies</dc:title><upnp:class>object.container</upnp:class></container>
        <item id="2"><dc:title>Film</dc:title><upnp:class>object.item.videoItem</upnp:class>
          <res protocolInfo="http-get:*:video/mp4:*" size="1234">http://192.168.1.5:8200/MediaItems/2.mp4</res></item>
        <item id="3"><dc:title>Elsewhere</dc:title><upnp:class>object.item.videoItem</upnp:class>
          <res protocolInfo="http-get:*:video/mp4:*">http://10.0.0.9/x.mp4</res></item>
      </DIDL-Lite>"""
    val page = DlnaXml.browseResponse(browse(didl), location)
    assertEquals(listOf("1" to 'd', "2" to 'v'), page.entries.map { it.id to it.kind })
    assertEquals(1234L, page.entries[1].size)
    assertEquals("video/mp4", page.entries[1].mimeType)
    assertNull(page.entries.firstOrNull { it.id == "3" })
  }

  @Test
  fun pathsRoundTripObjectIdsAndTheRootIsZero() {
    val folder = DlnaPath.child(NetworkPath.from(""), "64$/a b", 'd')
    assertEquals("64$/a b", DlnaPath.objectId(folder))
    assertEquals("0", DlnaPath.objectId(NetworkPath.from("")))
    assertEquals("x", DlnaPath.objectId(DlnaPath.child(NetworkPath.from(""), "x", 'v', duplicate = 2)))
    assertThrows(IllegalArgumentException::class.java) { DlnaPath.objectId(NetworkPath.from("plain")) }
  }

  @Test
  fun hlsManifestsAreNotOffered() {
    val didl =
      """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">
        <item id="9"><dc:title>Live</dc:title><upnp:class>object.item.videoItem</upnp:class>
          <res protocolInfo="http-get:*:application/vnd.apple.mpegurl:*">http://192.168.1.5:8200/live.m3u8</res></item>
      </DIDL-Lite>"""
    assertEquals(emptyList<String>(), DlnaXml.browseResponse(browse(didl), location).entries.map { it.id })
  }
}
