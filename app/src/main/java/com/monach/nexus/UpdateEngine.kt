package com.monach.nexus

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * Система обновлений — философия десктопного Guardian: при запуске (и по
 * команде из настроек) спрашиваем GitHub Releases, скачиваем APK с ходом и
 * голосом, сверяем SHA-256 из ассета sha256.txt и отдаём установку
 * системному установщику — пользователь подтверждает, подпись обязана
 * совпасть с уже стоящей (Android проверяет сам при обновлении пакета).
 */
object UpdateEngine {
    private const val ReleaseApi =
        "https://api.github.com/repos/monach-coder/NexusMonachAndroid/releases/latest"

    sealed class State {
        data object Idle : State()
        data class Checking(val current: String) : State()
        data class Downloading(val percent: Int, val mb: String) : State()
        data class Ready(val version: String, val file: File) : State()
        data class UpToDate(val version: String) : State()
        data class Failed(val reason: String) : State()
    }

    fun checkAsync(
        context: Context,
        currentVersion: String,
        onState: (State) -> Unit,
        onVoice: (String) -> Unit,
    ) {
        onState(State.Checking(currentVersion))
        thread {
            try {
                val connection = URL(ReleaseApi).openConnection() as HttpURLConnection
                connection.connectTimeout = 10_000
                connection.readTimeout = 15_000
                connection.setRequestProperty("User-Agent", "NexusMonachAndroid")
                val body = connection.inputStream.bufferedReader().readText()
                val release = JSONObject(body)
                val tag = release.optString("tag_name", "")
                val latest = tag.trimStart('v')
                if (latest.isEmpty() || latest <= currentVersion) {
                    onState(State.UpToDate(currentVersion))
                    return@thread
                }

                var apkUrl: String? = null
                var apkSize = 0L
                var expectedSha: String? = null
                val assets = release.optJSONArray("assets") ?: JSONArray_EMPTY
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    when (asset.optString("name")) {
                        "app-release.apk" -> {
                            apkUrl = asset.optString("browser_download_url")
                            apkSize = asset.optLong("size")
                        }
                        "sha256.txt" -> expectedSha = fetchText(asset.optString("browser_download_url"))
                    }
                }
                val url = apkUrl ?: run {
                    onState(State.Failed("в релизе нет APK"))
                    return@thread
                }

                onVoice("Найдена новая версия $latest. Скачиваю, не мешаю работе.")
                val target = File(context.cacheDir, "nexus-update-$latest.apk")
                val downloaded = download(url, target, apkSize) { percent, mb ->
                    onState(State.Downloading(percent, mb))
                }

                val actual = sha256(target)
                if (expectedSha != null && !expectedSha.contains(actual, ignoreCase = true)) {
                    target.delete()
                    onVoice("Обновление не прошло проверку целостности. Скачаю заново позже.")
                    onState(State.Failed("SHA-256 не совпал"))
                    return@thread
                }

                onVoice("Обновление скачано. Применю после вашего подтверждения.")
                onState(State.Ready(latest, downloaded))
            } catch (e: Exception) {
                onState(State.Failed(e.message ?: "сеть молчит"))
            }
        }
    }

    /** Отдать APK системному установщику: подпись обязан совпасть с текущей. */
    fun install(context: Context, file: File): Boolean = try {
        val uri: Uri = FileProvider.getUriForFile(
            context, context.packageName + ".updateprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    } catch (_: Exception) {
        false
    }

    private fun download(url: String, target: File, declaredSize: Long,
                         onProgress: (Int, String) -> Unit): File {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        connection.inputStream.use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                var lastPercent = -1
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    total += read
                    if (declaredSize > 0) {
                        val percent = (total * 100 / declaredSize).toInt().coerceIn(0, 100)
                        if (percent != lastPercent && percent % 5 == 0) {
                            lastPercent = percent
                            onProgress(percent,
                                "${total / 1048576} из ${declaredSize / 1048576} МБ")
                        }
                    }
                }
            }
        }
        return target
    }

    private fun fetchText(url: String): String? = try {
        (URL(url).openConnection() as HttpURLConnection).inputStream
            .bufferedReader().readText().trim()
    } catch (_: Exception) {
        null
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private val JSONArray_EMPTY = org.json.JSONArray()
}
