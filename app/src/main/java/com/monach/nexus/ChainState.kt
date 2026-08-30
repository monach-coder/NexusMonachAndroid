package com.monach.nexus

import android.webkit.JavascriptInterface
import org.json.JSONObject

/**
 * Состояние сетевой цепочки и мост для стартовой страницы.
 * Философия десктопа: страница ничего не решает сама — клик уходит в
 * нативный код, состояние приходит обратно вызовом nexusNetworkState.
 * Двигатели туннелей (мосты Тора, Xray, VpnService) приезжают в фазе 1;
 * сейчас тумблеры честно показывают свою готовность и озвучиваются.
 */
class ChainState {
    var auto = true
    var vless = false
    var vlessConfigured = false
    var tor = false
    var torWrapped = false
    var warp = false
    var warpInstalled = false

    fun snapshotJson(): String = JSONObject().apply {
        put("auto", auto)
        put("vless", vless)
        put("vlessConfigured", vlessConfigured)
        put("tor", tor)
        put("torWrapped", torWrapped)
        put("warp", warp)
        put("warpInstalled", warpInstalled)
        put("status", describe())
    }.toString()

    private fun describe(): String = when {
        tor && torWrapped -> "Слой обёрнут туннелем"
        tor -> "Слой ждёт туннель; IP реальный"
        vless -> "Напрямую через сервер"
        else -> "Прямое соединение"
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
