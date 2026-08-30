package com.monach.nexus

import android.content.Context
import android.content.Intent
import android.os.Build
import java.net.InetSocketAddress
import java.net.Socket
import org.torproject.jni.TorService

/**
 * Двигатель анонимного слоя: нативный Tor из артефакта Guardian Project
 * (libtor.so + TorService) с фиксированным локальным SOCKS-портом.
 * Готовность определяется живой пробой SOCKS — как на десктопе.
 */
object TorEngine {
    const val SocksPort = 9050

    /** Служба Тора жива и SOCKS отвечает handshake-пробой. */
    fun isSocksAlive(): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", SocksPort), 400)
            socket.getOutputStream().write(byteArrayOf(5, 1, 0))
            val reply = ByteArray(2)
            socket.getInputStream().read(reply) == 2 && reply[0] == 5.toByte()
        }
    } catch (_: Exception) {
        false
    }

    /** Запуск службы Тора: подъём занимает секунды; живность — пробой SOCKS. */
    fun start(context: Context) {
        val intent = Intent(context, TorService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    fun stop(context: Context) {
        context.stopService(Intent(context, TorService::class.java))
    }
}
