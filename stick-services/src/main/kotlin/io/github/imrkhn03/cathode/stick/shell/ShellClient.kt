package io.github.imrkhn03.cathode.stick.shell

import io.github.imrkhn03.cathode.stick.core.SHELL_PORT
import io.github.imrkhn03.cathode.stick.core.ShellReply
import io.github.imrkhn03.cathode.stick.core.ShellRequest
import io.github.imrkhn03.cathode.stick.core.ShellWire
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/** The app's side of the privileged shell. Everything here works without it, only less. */
class ShellClient {
    private val mutex = Mutex()
    private var socket: Socket? = null
    private var reader: BufferedReader? = null
    private var writer: BufferedWriter? = null
    private val state = MutableStateFlow(false)

    val connected: StateFlow<Boolean> = state.asStateFlow()

    /** Null when the shell is not running. */
    suspend fun send(request: ShellRequest): ShellReply? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val reused = socket != null
            exchange(request) ?: if (reused) exchange(request) else null
        }
    }

    /** One request on the open connection, or a new one; a connection left from a shell that restarted fails here. */
    private fun exchange(request: ShellRequest): ShellReply? = try {
        if (socket == null) open()
        writer!!.apply {
            write(ShellWire.encode(request))
            newLine()
            flush()
        }
        val reply = reader!!.readLine()?.let(ShellWire::reply) ?: throw IOException("The shell went away")
        state.value = true
        reply
    } catch (_: IOException) {
        close()
        null
    }

    /** Checks for the shell now and then, so features can appear when it is started later. */
    suspend fun watch(onConnected: suspend () -> Unit) {
        while (true) {
            val wasConnected = state.value
            val alive = send(ShellRequest.Ping)?.ok == true
            if (alive && !wasConnected) onConnected()
            delay(if (alive) CHECK_CONNECTED_MS else CHECK_ABSENT_MS)
        }
    }

    private fun open() {
        val local = Socket()
        try {
            local.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), SHELL_PORT), CONNECT_TIMEOUT_MS)
            local.soTimeout = REPLY_TIMEOUT_MS
            local.tcpNoDelay = true
        } catch (e: IOException) {
            local.close()
            throw e
        }
        socket = local
        reader = local.inputStream.bufferedReader()
        writer = local.outputStream.bufferedWriter()
    }

    private fun close() {
        try {
            socket?.close()
        } catch (_: IOException) {
        }
        socket = null
        reader = null
        writer = null
        state.value = false
    }

    private companion object {
        const val REPLY_TIMEOUT_MS = 15_000
        const val CONNECT_TIMEOUT_MS = 2_000
        const val CHECK_CONNECTED_MS = 30_000L
        const val CHECK_ABSENT_MS = 10_000L
    }
}
