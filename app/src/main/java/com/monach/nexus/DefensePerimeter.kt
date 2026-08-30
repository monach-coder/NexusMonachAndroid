package com.monach.nexus

import android.webkit.JavascriptInterface
import org.json.JSONObject
import java.net.ServerSocket
import java.net.Socket

/**
 * Контур защиты мобильной сессии — честная Android-версия десктопного Дозора.
 * Песочница Android не даёт чужого файрвола, поэтому периметр такой:
 *  1) аудит слушающих портов машины через /proc/net/tcp(6) — без root;
 *  2) ловушки-ханипоты на loopback: к ним при нормальной работе никто не
 *     обращается, соединение = локальное сканирование — голосом вслух;
 *  3) авто-закрытие: свои слушатели гаснут вместе с сессией браузера.
 */
class DefensePerimeter(private val onAlert: (String) -> Unit) {

    private val honeypots = mutableListOf<ServerSocket>()
    @Volatile private var running = false

    data class PortEntry(val port: Int, val address: String, val ipv6: Boolean)

    /** Запуск периметра: ловушки + первый аудит. */
    fun start() {
        if (running) return
        running = true
        // Ловушки: порты, на которые при здоровой машине никто не стучится.
        for (port in HONEYPOT_PORTS) {
            try {
                val server = ServerSocket(port, 4, java.net.InetAddress.getByName("127.0.0.1"))
                honeypots.add(server)
                Thread { acceptTrap(server, port) }.apply { isDaemon = true }.start()
            } catch (_: Exception) {
                // Порт занят — ловушку пропускаем, периметр не ломается.
            }
        }
        audit()
    }

    /** Тихо погасить всё своё: вызывается при выходе из браузера. */
    fun stop() {
        running = false
        for (trap in honeypots) {
            try { trap.close() } catch (_: Exception) { }
        }
        honeypots.clear()
    }

    private fun acceptTrap(server: ServerSocket, port: Int) {
        while (running) {
            try {
                val client: Socket = server.accept() ?: return
                onAlert("Внимание: обращение к ловушке на порту $port — кто-то сканирует локальные порты.")
                try { client.close() } catch (_: Exception) { }
            } catch (_: Exception) {
                return
            }
        }
    }

    /** Аудит слушающих портов: сколько, кем и что торчит наружу. */
    fun audit(): AuditSummary {
        val entries = readListeningPorts()
        val exposed = entries.count { it.address == "0.0.0.0" || it.address == "::" }
        val summary = AuditSummary(
            total = entries.size,
            exposed = exposed,
            torSocksUp = entries.any { it.port == TorEngine.SocksPort },
        )
        return summary
    }

    /** Голосовой отчёт по аудиту — как озвучка Дозора на десктопе. */
    fun spokenSummary(): String {
        val s = audit()
        return "Контур защиты: слушающих портов ${s.total}, наружу торчит ${s.exposed}." +
            if (s.torSocksUp) " Слой Тора поднят." else ""
    }

    companion object {
        private val HONEYPOT_PORTS = intArrayOf(1080, 3128, 8080, 8443)

        /** /proc/net/tcp и tcp6: стостояние 0A = LISTEN. Без root читается. */
        internal fun readListeningPorts(): List<PortEntry> {
            val result = mutableListOf<PortEntry>()
            for ((file, ipv6) in listOf("/proc/net/tcp" to false, "/proc/net/tcp6" to true)) {
                try {
                    val lines = java.io.File(file).readLines()
                    for (line in lines.drop(1)) {
                        val cells = line.trim().split("\\s+".toRegex())
                        if (cells.size < 4) continue
                        if (cells[3] != "0A") continue
                        val hexPort = cells[1].substringAfterLast(":")
                        val port = hexPort.toIntOrNull(16) ?: continue
                        val address = parseAddress(cells[1].substringBefore(":"), ipv6)
                        result.add(PortEntry(port, address, ipv6))
                    }
                } catch (_: Exception) {
                    // Чтение недоступно — просто пропускаем таблицу.
                }
            }
            return result
        }

        private fun parseAddress(hex: String, ipv6: Boolean): String = try {
            if (!ipv6) {
                // little-endian 32-битный адрес в hex.
                val value = hex.toLong(16)
                "${value and 0xFF}.${(value shr 8) and 0xFF}.${(value shr 16) and 0xFF}.${(value shr 24) and 0xFF}"
            } else {
                "::"
            }
        } catch (_: Exception) {
            "?"
        }
    }

    data class AuditSummary(val total: Int, val exposed: Int, val torSocksUp: Boolean)
}
