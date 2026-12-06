/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.data.network.client

import okhttp3.HttpUrl
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException

internal data class DlnaDevice(
  val name: String,
  val serviceType: String,
  val controlUrl: HttpUrl,
  val baseUrl: HttpUrl,
)

internal data class DlnaEntry(
  val id: String,
  val title: String,
  /** d folder, a audio, v video, i image. */
  val kind: Char,
  val mimeType: String?,
  val size: Long,
  val resource: HttpUrl?,
)

internal data class DlnaBrowsePage(
  val entries: List<DlnaEntry>,
  val returned: Int,
  val total: Int?,
)

/**
 * Parses UPnP device descriptions and ContentDirectory replies. Replies come from a device on the
 * local network, so size is bounded, DOCTYPEs are refused, and every URL a server hands back must
 * stay on the host the user connected to and carry no credentials. Otherwise a rogue device could
 * point the player at other hosts.
 */
internal object DlnaXml {
  private const val MAX_XML_BYTES = 8 * 1024 * 1024
  private val contentDirectory = Regex("urn:schemas-upnp-org:service:ContentDirectory:[0-9]+", RegexOption.IGNORE_CASE)

  fun readBounded(input: InputStream): String {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
      val count = input.read(buffer)
      if (count < 0) break
      if (output.size() + count > MAX_XML_BYTES) throw IOException("DLNA response is too large")
      output.write(buffer, 0, count)
    }
    return output.toString("UTF-8")
  }

  private fun parse(xml: String): Element {
    if (xml.contains("<!DOCTYPE", ignoreCase = true)) throw IOException("Invalid DLNA XML")
    val factory =
      DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeatureSafely("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeatureSafely("http://xml.org/sax/features/external-general-entities", false)
        setFeatureSafely("http://xml.org/sax/features/external-parameter-entities", false)
        setFeatureSafely("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
      }
    return factory.newDocumentBuilder().parse(xml.byteInputStream()).documentElement
  }

  /** Android's bundled parser may not expose Apache-specific features; DOCTYPEs are already refused. */
  private fun DocumentBuilderFactory.setFeatureSafely(
    name: String,
    value: Boolean,
  ) {
    try {
      setFeature(name, value)
    } catch (_: ParserConfigurationException) {
    } catch (_: IllegalArgumentException) {
    }
  }

  private fun Element.descendants(name: String): List<Element> {
    val nodes = getElementsByTagNameNS("*", name)
    return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
  }

  private fun Element.text(name: String): String? = descendants(name).firstOrNull()?.textContent?.trim()

  private fun Element.children(): List<Element> =
    buildList {
      var node: Node? = firstChild
      while (node != null) {
        if (node is Element) add(node)
        node = node.nextSibling
      }
    }

  private fun HttpUrl.sameServer(base: HttpUrl): Boolean =
    host.equals(base.host, ignoreCase = true) && username.isEmpty() && password.isEmpty()

  fun description(
    xml: String,
    location: HttpUrl,
  ): DlnaDevice {
    val root = parse(xml)
    val base = root.text("URLBase")?.let(location::resolve)?.takeIf { it.sameServer(location) } ?: location
    val service =
      root.descendants("service").firstOrNull { it.text("serviceType")?.matches(contentDirectory) == true }
        ?: throw IOException("Server has no DLNA ContentDirectory service")
    val type = service.text("serviceType") ?: throw IOException("DLNA service type is missing")
    val control =
      service.text("controlURL")?.let(base::resolve)?.takeIf { it.sameServer(location) }
        ?: throw IOException("DLNA control URL is invalid")
    return DlnaDevice(root.text("friendlyName").orEmpty(), type, control, base)
  }

  fun browseRequest(
    serviceType: String,
    objectId: String,
    metadata: Boolean,
    start: Int,
    count: Int,
  ): String {
    val id =
      objectId
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
    val flag = if (metadata) "BrowseMetadata" else "BrowseDirectChildren"
    return """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body>
<u:Browse xmlns:u="$serviceType"><ObjectID>$id</ObjectID><BrowseFlag>$flag</BrowseFlag><Filter>*</Filter><StartingIndex>$start</StartingIndex><RequestedCount>$count</RequestedCount><SortCriteria></SortCriteria></u:Browse>
</s:Body></s:Envelope>"""
  }

  fun browseResponse(
    xml: String,
    base: HttpUrl,
  ): DlnaBrowsePage {
    val root = parse(xml)
    val result = root.descendants("Result").firstOrNull() ?: throw IOException("Invalid DLNA browse response")
    val returnedValue = root.text("NumberReturned")?.toIntOrNull()?.takeIf { it >= 0 }
    val total = root.text("TotalMatches")?.toIntOrNull()?.takeIf { it >= 0 }
    val content = result.textContent.trim()
    val didl = result.children().firstOrNull() ?: content.takeIf { it.isNotEmpty() }?.let(::parse)
    if (didl == null) return DlnaBrowsePage(emptyList(), returnedValue ?: 0, total)
    val entries = didl.children().mapNotNull { entry(it, base) }
    return DlnaBrowsePage(entries, returnedValue ?: entries.size, total)
  }

  private fun entry(
    element: Element,
    base: HttpUrl,
  ): DlnaEntry? {
    val elementName = element.localName ?: element.tagName
    if (elementName != "container" && elementName != "item") return null
    val id = element.getAttribute("id").takeIf(String::isNotBlank) ?: return null
    val title = element.text("title").orEmpty().ifBlank { id }
    if (elementName == "container") return DlnaEntry(id, title, 'd', null, 0, null)

    val type = element.text("class").orEmpty().lowercase()
    val classKind =
      when {
        type.contains("audioitem") -> 'a'
        type.contains("videoitem") -> 'v'
        type.contains("imageitem") -> 'i'
        else -> null
      }
    val resources =
      element
        .children()
        .filter { (it.localName ?: it.tagName) == "res" }
        .mapNotNull resource@{ res ->
          val protocol = res.getAttribute("protocolInfo")
          if (protocol.isNotBlank() && !protocol.startsWith("http-get:", true)) return@resource null
          val url = base.resolve(res.textContent.trim())?.takeIf { it.sameServer(base) } ?: return@resource null
          // A playlist or HLS manifest names further URLs that would resolve against the opaque object path.
          if (url.encodedPath.endsWith(".m3u8", true) ||
            url.encodedPath.endsWith(".m3u", true) ||
            protocol.contains("mpegurl", true)
          ) {
            return@resource null
          }
          val mime =
            protocol
              .split(':')
              .getOrNull(2)
              ?.substringBefore(';')
              ?.trim()
              ?.lowercase()
              ?.takeIf { it.isNotBlank() && it != "*" }
          Triple(res, url, mime)
        }
    val expectedPrefix = classKind?.let { mapOf('a' to "audio/", 'v' to "video/", 'i' to "image/")[it] }
    val matching = resources.filter { expectedPrefix != null && it.third?.startsWith(expectedPrefix) == true }
    val generic = resources.filter { it.third == null || it.third == "application/octet-stream" }
    val candidates = matching.ifEmpty { generic.ifEmpty { resources } }
    // Prefer an original over a server-side transcoded resource when both are available.
    val chosen =
      candidates.firstOrNull { it.first.getAttribute("protocolInfo").contains("DLNA.ORG_CI=0", true) }
        ?: candidates.firstOrNull() ?: return null
    val advertised = chosen.third
    val kind =
      classKind ?: when {
        advertised?.startsWith("audio/") == true -> 'a'
        advertised?.startsWith("video/") == true -> 'v'
        advertised?.startsWith("image/") == true -> 'i'
        else -> return null
      }
    val prefix = mapOf('a' to "audio/", 'v' to "video/", 'i' to "image/").getValue(kind)
    val mime = advertised?.takeIf { it.startsWith(prefix) } ?: if (kind == 'i') null else "$prefix*"
    val size = chosen.first.getAttribute("size").toLongOrNull()?.takeIf { it > 0 } ?: -1L
    return DlnaEntry(id, title, kind, mime, size, chosen.second)
  }
}
