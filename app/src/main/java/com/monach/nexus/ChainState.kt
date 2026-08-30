package com.monach.nexus

import android.content.Context
import android.content.pm.PackageManager
import android.webkit.JavascriptInterface
import org.json.JSONObject

/**
 * Состояние сетевой цепочки мобильного браузера и мост стартовой страницы.
 * VLESS здесь нет — на мобильном маршруты: Авто (управляющий), слой Тора
 * (нативный TorService Guardian) и туннель WARP (официальный клиент
 * Cloudflare, детектируется по пакету). Философия десктопа: страница ничего
 * не решает сама — клик уходит в нативный код, состояние возвращается
 * вызовом nexusNetworkState.
 */
class ChainState(private val context: Context) {
    var auto = true
    var tor = false

    /** Официальный клиент WARP установлен? Лениво: PackageManager доступен
     *  только после прикрепления базового контекста активити. */
    val warpInstalled: Boolean
        get() = detectWarp()

    /** SOCKS Тора отвечает handshake — слой реально несёт трафик. */
    val torRunning: Boolean
        get() = TorEngine.isSocksAlive()

    val warpConnected: Boolean
        get() = warpInstalled && detectWarp()

    fun snapshotJson(): String = JSONObject().apply {
        put("auto", auto)
        put("tor", tor)
        put("torRunning", torRunning)
        put("warp", warpConnected)
        put("warpInstalled", warpInstalled)
        put("status", describe())
    }.toString()

    private fun describe(): String = when {
        tor && torRunning -> "Слой в цепочке и несёт трафик"
        tor -> "Слой поднимается…"
        warpConnected -> "Туннель WARP активен"
        else -> "Прямое соединение"
    }

    private fun detectWarp(): Boolean = try {
        context.packageManager.getPackageInfo(WARP_PACKAGE, 0) != null
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    companion object {
        /** Официальный клиент Cloudflare WARP / 1.1.1.1. */
        const val WARP_PACKAGE = "com.cloudflare.onedotonedotonedotone"
    }
}

/**
 * JS-мост стартовой страницы: window.NexusBridge.toggle('toggle-tor').
 * Озвучка и смена состояния — в MainActivity (единый владелец TTS).
 */
class StartPageBridge(private val onToggle: (String) -> Unit) {
    @JavascriptInterface
    fun toggle(type: String) = onToggle(type)
}
