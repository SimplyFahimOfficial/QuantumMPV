/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.data.network.client

import com.quantummpv.app.domain.network.NetworkConnection
import com.quantummpv.app.domain.network.NetworkProtocol
import com.quantummpv.app.domain.network.normalizedAddress

object NetworkClientFactory {
  fun createClient(
    rawConnection: NetworkConnection,
    sftpKnownHosts: SftpKnownHosts,
    localRoute: (String) -> javax.net.SocketFactory? = { null },
  ): NetworkClient {
    val connection = rawConnection.normalizedAddress()
    return when (connection.protocol) {
      NetworkProtocol.SMB -> SmbClient(connection)
      NetworkProtocol.FTP -> FtpClient(connection)
      NetworkProtocol.WEBDAV -> WebDavClient(connection)
      NetworkProtocol.SFTP -> SftpClient(connection, sftpKnownHosts)
      NetworkProtocol.DLNA -> DlnaClient(connection, localRoute)
    }
  }
}
