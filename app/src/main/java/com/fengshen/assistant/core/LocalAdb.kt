package com.fengshen.assistant.core

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * 25107 本机 ADB 通道：adbd 在 5555 端口以 root 监听且不要求 RSA，
 * 用于车机裁剪了系统授权页时由应用自己执行 shell 命令完成自授权。
 * 所有调用都会阻塞，必须在 IO 线程执行。
 */
object LocalAdb {
    const val HOST = "127.0.0.1"
    const val PORT = 5555
    private const val CONNECT_TIMEOUT_MS = 1500
    private const val READ_TIMEOUT_MS = 3000
    private const val MAX_DATA = 256 * 1024
    private const val MAX_OUTPUT = 64 * 1024
    private const val LOCAL_ID = 1
    private const val ADB_VERSION = 0x01000000
    private const val A_CNXN = 0x4e584e43
    private const val A_AUTH = 0x48545541
    private const val A_OPEN = 0x4e45504f
    private const val A_OKAY = 0x59414b4f
    private const val A_CLSE = 0x45534c43
    private const val A_WRTE = 0x45545257

    /** 本机 ADB 通道状态，用于 ADB 管理页区分未监听与需要 RSA 授权 */
    enum class State { OK, AUTH_REQUIRED, UNREACHABLE }

    data class ProbeResult(val state: State)

    private class AuthRequiredException : Exception("ADB AUTH required")

    /** 探测握手与 shell 可用性；不修改任何系统状态 */
    fun probe(): ProbeResult = try {
        execShell("id").getOrThrow()
        ProbeResult(State.OK)
    } catch (_: AuthRequiredException) {
        ProbeResult(State.AUTH_REQUIRED)
    } catch (_: Throwable) {
        ProbeResult(State.UNREACHABLE)
    }

    /** 执行单条 shell 命令并返回标准输出；连接或协议失败返回 failure */
    fun execShell(command: String, timeoutMs: Int = READ_TIMEOUT_MS): Result<String> = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(HOST, PORT), CONNECT_TIMEOUT_MS)
            socket.soTimeout = timeoutMs
            socket.tcpNoDelay = true
            val input = DataInputStream(socket.getInputStream())
            val output = DataOutputStream(socket.getOutputStream())

            send(output, A_CNXN, ADB_VERSION, MAX_DATA, "host::\u0000".toByteArray(StandardCharsets.UTF_8))
            val handshake = readMessage(input)
            if (handshake.command == A_AUTH) {
                throw AuthRequiredException()
            }
            check(handshake.command == A_CNXN) { "unexpected ADB handshake: ${handshake.command}" }

            val shellPayload = "shell:$command\u0000".toByteArray(StandardCharsets.UTF_8)
            send(output, A_OPEN, LOCAL_ID, 0, shellPayload)
            val result = ByteArrayOutputStream()
            while (true) {
                val message = readMessage(input)
                when (message.command) {
                    A_OKAY -> Unit
                    A_WRTE -> {
                        if (message.arg1 == LOCAL_ID) {
                            if (result.size() + message.payload.size <= MAX_OUTPUT) {
                                result.write(message.payload)
                            }
                            send(output, A_OKAY, LOCAL_ID, message.arg0, ByteArray(0))
                        }
                    }

                    A_CLSE -> {
                        if (message.arg1 == LOCAL_ID) break
                    }

                    A_AUTH -> throw AuthRequiredException()
                }
            }
            result.toString(StandardCharsets.UTF_8.name()).trim()
        }
    }

    private fun send(
        output: DataOutputStream,
        command: Int,
        arg0: Int,
        arg1: Int,
        payload: ByteArray,
    ) {
        val buffer = ByteBuffer.allocate(24 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        val checksum = payload.fold(0) { sum, byte -> sum + (byte.toInt() and 0xff) }
        buffer.putInt(command)
        buffer.putInt(arg0)
        buffer.putInt(arg1)
        buffer.putInt(payload.size)
        buffer.putInt(checksum)
        buffer.putInt(command.inv())
        buffer.put(payload)
        output.write(buffer.array())
        output.flush()
    }

    private fun readMessage(input: DataInputStream): AdbMessage {
        val header = ByteArray(24)
        input.readFully(header)
        val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val command = buffer.int
        val arg0 = buffer.int
        val arg1 = buffer.int
        val length = buffer.int
        buffer.int // checksum 不校验，adbd 接收端已忽略该字段
        val magic = buffer.int
        check(magic == command.inv()) { "invalid ADB packet magic" }
        check(length in 0..MAX_DATA) { "invalid ADB payload length: $length" }
        val payload = ByteArray(length)
        if (length > 0) input.readFully(payload)
        return AdbMessage(command, arg0, arg1, payload)
    }

    private data class AdbMessage(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val payload: ByteArray,
    )
}
