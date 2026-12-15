package com.nightline.ng.engines.manager

import java.net.InetSocketAddress
import java.net.Socket

/** The TUN bridge needs a SOCKS5 server that accepts the no-auth method.
 * A TCP accept alone can also be an HTTP inbound or another service. */
internal fun localSocksReady(port: Int): Boolean = runCatching {
    Socket().use { socket ->
        socket.connect(InetSocketAddress("127.0.0.1", port), 450)
        socket.soTimeout = 700
        socket.getOutputStream().write(byteArrayOf(5, 1, 0))
        val input = socket.getInputStream()
        input.read() == 5 && input.read() == 0
    }
}.getOrDefault(false)
