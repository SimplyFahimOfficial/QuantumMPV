/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.quantummpv.app.data.network.client.DlnaRedirects
import com.quantummpv.app.data.network.client.DlnaXml
import com.quantummpv.app.network.SharedHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** A media server found on the local network, ready to prefill a connection. */
internal data class DlnaSuggestion(
  val name: String,
  val host: String,
  val port: Int,
  val path: String,
  val useHttps: Boolean,
)

/**
 * Foreground SSDP discovery, run only when the user asks. Everything is bounded to the scan: 6 s of
 * listening, [SCAN_LIMIT_MS] in total, [MAX_FETCHES] description fetches per network and
 * [MAX_FETCHES_PER_SENDER] per answering device, [DESCRIPTION_WORKERS] at a time.
 */
internal class DlnaServerDiscovery(
  context: Context,
) {
  internal companion object {
    const val LISTEN_MS = 6_000L
    const val SCAN_LIMIT_MS = 10_000L
    const val MAX_FETCHES = 32
    const val MAX_FETCHES_PER_SENDER = 4
    const val MAX_ATTEMPTS_PER_LOCATION = 2
    const val MAX_SERVERS = 100
    const val DESCRIPTION_WORKERS = 4
    private val ipLiteral = Regex("[0-9.]+|.*:.*")

    /**
     * The LOCATION must name the device that answered: either its address, or a hostname whose
     * resolution includes that address. The description is then fetched from the answering address
     * only, so a spoofed reply cannot make the app contact another machine.
     */
    fun namesSender(
      host: String,
      sender: InetAddress,
      resolve: (String) -> List<InetAddress>,
    ): Boolean {
      val senderText = sender.hostAddress?.substringBefore('%') ?: return false
      if (host.equals(senderText, ignoreCase = true)) return true
      if (ipLiteral.matches(host)) return false
      return runCatching { resolve(host) }.getOrDefault(emptyList()).any { it == sender }
    }

    /**
     * A LOCATION worth fetching: no credentials and no fragment. A query is allowed: it only changes the request target
     * on a connection already pinned to the answering device, and the per-device fetch caps bound how many it can name.
     */
    fun isAcceptableLocation(location: HttpUrl): Boolean =
      location.username.isEmpty() && location.password.isEmpty() && location.fragment == null

    /**
     * The description path exactly as advertised: trailing slash kept (/desc/ and /desc are different
     * documents) and escapes such as %2F left encoded so they stay inside their segment. A query
     * (`/description.xml?device=1`) is kept too: some servers serve several devices from one path.
     */
    fun descriptionPath(location: HttpUrl): String = location.encodedPath + (location.encodedQuery?.let { "?$it" } ?: "")
  }

  private val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)

  @Suppress("DEPRECATION")
  suspend fun discover(onServer: (DlnaSuggestion) -> Unit) {
    withTimeoutOrNull(SCAN_LIMIT_MS) {
      coroutineScope {
        val networks =
          runCatching {
            manager?.allNetworks.orEmpty().filter { network ->
              val caps = manager?.getNetworkCapabilities(network)
              caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
            }
          }.getOrDefault(emptyList())
        val seen = ConcurrentHashMap.newKeySet<String>()
        // Use each local network even if mobile data is the default route.
        val scanNetworks: List<Network?> = networks.ifEmpty { listOf(null) }
        scanNetworks.forEach { network ->
          launch(Dispatchers.IO) { scanNetwork(network, seen, onServer) }
        }
      }
    }
  }

  private suspend fun scanNetwork(
    network: Network?,
    seen: MutableSet<String>,
    onServer: (DlnaSuggestion) -> Unit,
  ) {
    // A pool of its own, so a pooled socket from another network or feature is never reused.
    val networkHttp =
      SharedHttpClient.derive {
        connectionPool(ConnectionPool(DESCRIPTION_WORKERS, 10, TimeUnit.SECONDS))
        callTimeout(3, TimeUnit.SECONDS)
        followRedirects(false)
        followSslRedirects(false)
        addInterceptor(DlnaRedirects)
        if (network != null) socketFactory(network.socketFactory)
      }
    val resolve: (String) -> List<InetAddress> = { host ->
      (network?.getAllByName(host) ?: InetAddress.getAllByName(host)).toList()
    }
    try {
      coroutineScope {
        DatagramSocket().use { socket ->
          network?.bindSocket(socket)
          socket.soTimeout = 500
          val searchTypes = listOf("urn:schemas-upnp-org:device:MediaServer:1", "ssdp:all")
          val searches =
            searchTypes.map { type ->
              (
                "M-SEARCH * HTTP/1.1\r\n" +
                  "HOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\n" +
                  "ST: $type\r\n\r\n"
              ).toByteArray(Charsets.US_ASCII)
            }
          val target = InetAddress.getByName("239.255.255.250")
          val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(LISTEN_MS)
          var nextSearch = 0L
          // Every attempt counts against the limits, successful or not, so no device can queue unbounded
          // work; a location that failed may be tried once more if it answers again.
          var fetches = 0
          val attempts = HashMap<String, Int>()
          val pending = ConcurrentHashMap.newKeySet<String>()
          val perSender = HashMap<InetAddress, Int>()
          val workers = Semaphore(DESCRIPTION_WORKERS)
          while (currentCoroutineContext().isActive && System.nanoTime() < end && seen.size < MAX_SERVERS) {
            if (System.nanoTime() >= nextSearch) {
              searches.forEach { message ->
                runCatching { socket.send(DatagramPacket(message, message.size, target, 1900)) }
              }
              nextSearch = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            }
            val packet = DatagramPacket(ByteArray(16 * 1024), 16 * 1024)
            try {
              socket.receive(packet)
            } catch (_: SocketTimeoutException) {
              continue
            }
            val sender = packet.address ?: continue
            val location = locationOf(packet) ?: continue
            val key = location.toString()
            if (!isAcceptableLocation(location) ||
              fetches >= MAX_FETCHES ||
              (perSender[sender] ?: 0) >= MAX_FETCHES_PER_SENDER ||
              (attempts[key] ?: 0) >= MAX_ATTEMPTS_PER_LOCATION ||
              key in seen ||
              !pending.add(key)
            ) {
              continue
            }
            fetches++
            attempts[key] = (attempts[key] ?: 0) + 1
            perSender[sender] = (perSender[sender] ?: 0) + 1
            // Descriptions are fetched beside the receive loop so a slow device cannot eat the scan window.
            launch(Dispatchers.IO) {
              val suggestion =
                workers.withPermit {
                  runCatching {
                    runInterruptible { describe(networkHttp, location, sender, resolve) }
                  }.getOrNull()
                }
              pending.remove(key)
              if (suggestion != null && seen.add(key) && isActive) onServer(suggestion)
            }
          }
        }
      }
    } catch (_: java.io.IOException) {
      // Other interfaces may still discover devices; manual entry remains available.
    } catch (_: SecurityException) {
      // Discovery can be unavailable on restricted devices or networks.
    }
  }

  private fun locationOf(packet: DatagramPacket): HttpUrl? =
    String(packet.data, packet.offset, packet.length, Charsets.ISO_8859_1)
      .lineSequence()
      .mapNotNull { line ->
        val colon = line.indexOf(':')
        if (colon > 0 && line.substring(0, colon).trim().equals("location", true)) line.substring(colon + 1).trim() else null
      }.firstOrNull()
      ?.toHttpUrlOrNull()

  private fun describe(
    http: OkHttpClient,
    location: HttpUrl,
    sender: InetAddress,
    resolve: (String) -> List<InetAddress>,
  ): DlnaSuggestion? {
    if (!namesSender(location.host, sender, resolve)) return null
    // Connect to the answering address only; the hostname is kept for Host and the saved connection.
    val pinned = http.newBuilder().dns { listOf(sender) }.build()
    return pinned.newCall(Request.Builder().url(location).get().build()).execute().use { result ->
      if (!result.isSuccessful) return null
      val device = DlnaXml.description(DlnaXml.readBounded(result.body.byteStream()), result.request.url)
      DlnaSuggestion(
        name = device.name.ifBlank { location.host },
        host = location.host,
        port = location.port,
        path = descriptionPath(location),
        useHttps = location.isHttps,
      )
    }
  }
}
