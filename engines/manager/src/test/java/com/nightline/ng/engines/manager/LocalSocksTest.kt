package com.nightline.ng.engines.manager

import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class LocalSocksTest {
    private fun withListener(reply: ByteArray): Boolean {
        val loopback = InetAddress.getByName("127.0.0.1")
        ServerSocket(0, 1, loopback).use { listener ->
            listener.soTimeout = 2500
            val worker = thread(isDaemon = true) {
                listener.accept().use {
                    it.soTimeout = 1500
                    val hello = ByteArray(3)
                    java.io.DataInputStream(it.getInputStream()).readFully(hello)
                    if (hello.contentEquals(byteArrayOf(5, 1, 0))) it.getOutputStream().write(reply)
                }
            }
            val ok = localSocksReady(listener.localPort)
            worker.join(2500)
            return ok
        }
    }

    @Test fun acceptsLoopbackSocks5() = assertTrue(withListener(byteArrayOf(5,0)))
    @Test fun rejectsAuthRequired() = assertFalse(withListener(byteArrayOf(5,2)))
    @Test fun rejectsWrongProtocol() = assertFalse(withListener("HTTP".toByteArray()))
    @Test fun rejectsEarlyClose() = assertFalse(withListener(byteArrayOf()))
}
