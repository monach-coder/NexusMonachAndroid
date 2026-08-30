package com.monach.nexus

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.URLUtil
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.net.URLEncoder
import java.util.Locale

private val Bg = Color(0xFF0B1018)
private val Panel = Color(0xFF111C28)
private val Line = Color(0xFF294054)
private val TextMain = Color(0xFFEEF4F8)
private val Muted = Color(0xFF91A2B4)
private val Aqua = Color(0xFF36D7C4)
private val Gold = Color(0xFFDAB96A)

private const val StartPage = "file:///android_asset/start.html"

/** Вкладка: свой WebView в памяти; заголовок — состояние для перерисовки. */
private class Tab(val id: Int, val webView: WebView) {
    var title by mutableStateOf("Новая вкладка")
}

class MainActivity : ComponentActivity() {

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val chain = ChainState(this)
    private val prefs by lazy { getSharedPreferences("nexus", Context.MODE_PRIVATE) }

    /** Студия содержимого: выделения, заметки, экспорт. */
    internal val studio = ContentStudio(this)

    /** Контур защиты: ловушки, аудит портов, авто-закрытие своего. */
    private val perimeter = DefensePerimeter { alert ->
        mainHandler.post { speak(alert) }
    }

    /** Мост переводчика: JS отдаёт чанки, натив переводит и возвращает. */
    internal val translatorBridge = object {
        @android.webkit.JavascriptInterface
        fun translate(payloadsJson: String, groupSizes: String) {
            val chunks = org.json.JSONArray(payloadsJson).let { array ->
                (0 until array.length()).map { array.getString(it) }
            }
            val sizes = groupSizes.split(",").mapNotNull { it.toIntOrNull() }
            speak("Перевожу страницу на русский. Модель работает на устройстве.")
            TranslatorEngine.translateChunks(
                chunks = chunks,
                onProgress = { },
                onVoice = { text -> mainHandler.post { speak(text) } },
                onDone = { translated ->
                    mainHandler.post {
                        for ((index, text) in translated.withIndex()) {
                            applyTranslation?.invoke(index, text)
                        }
                        if (translated.isNotEmpty()) {
                            speak("Перевод готов.")
                        }
                    }
                },
            )
        }
    }

    /** Применение перевода к активной вкладке (обновляется при смене вкладки). */
    internal var applyTranslation: ((Int, String) -> Unit)? = null

    /** Тик перерисовки: толкает свежий снимок цепочки в стартовую страницу. */
    private val chainTick = mutableStateOf(0)

    /** Состояние обновления для экрана настроек. */
    internal val updateState = mutableStateOf<UpdateEngine.State>(UpdateEngine.State.Idle)

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) tts?.language = Locale("ru")
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Bg)) {
                Surface(modifier = Modifier.fillMaxSize(), color = Bg) {
                    BrowserScreen(
                        chainJsonProvider = ::currentChainJson,
                        chainTick = chainTick,
                        onToggle = ::handleToggle,
                        onOpenSettings = { showSettings.value = true },
                        updateState = updateState,
                        onCheckUpdate = ::checkUpdate,
                        currentVersion = versionName(),
                    )
                    if (showSettings.value) {
                        SettingsSheet(
                            voiceEnabled = prefs.getBoolean("voice", true),
                            onVoiceChange = { enabled ->
                                prefs.edit().putBoolean("voice", enabled).apply()
                                voiceEnabledTick.value++
                            },
                            updateState = updateState,
                            onCheckUpdate = ::checkUpdate,
                            onDismiss = { showSettings.value = false },
                            currentVersion = versionName(),
                        )
                    }
                }
            }
        }
        // Обновление при старте — как у десктопного Guardian: тихо спросить
        // GitHub, при находке — голосом и в настройки.
        checkUpdate(automatic = true)
        // Контур защиты: ловушки-ханипоты + голосовой отчёт аудита портов.
        perimeter.start()
        mainHandler.postDelayed({
            speak(perimeter.spokenSummary())
        }, 4_000)
    }

    private val showSettings = mutableStateOf(false)
    private val voiceEnabledTick = mutableStateOf(0)

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
    } catch (_: Exception) {
        "0"
    }

    /** Тумблеры стартовой страницы: состояние, двигатели, голос. */
    internal fun handleToggle(type: String) {
        when (type) {
            "toggle-auto" -> {
                chain.auto = !chain.auto
                speak(if (chain.auto) "Управляющий включён. Слежу за выходом в сеть."
                else "Управляющий выключен. Маршрутом управляете вручную.")
            }
            "toggle-tor" -> {
                chain.tor = !chain.tor
                if (chain.tor) {
                    speak("Анонимный слой в цепочке. Поднимаю Тор и заворачиваю вкладки.")
                    TorEngine.start(this)
                } else {
                    speak("Анонимный слой исключён из цепочки — скорость выше.")
                    TorEngine.stop(this)
                }
                applyWebViewRoute()
            }
            "toggle-warp" -> {
                if (chain.warpInstalled) {
                    speak("Клиент WARP установлен. Подключите туннель в нём — я подхвачу автоматически.")
                } else {
                    speak("Клиент WARP не найден. Установите официальный клиент Cloudflare — браузер подхватит туннель сам.")
                }
            }
        }
        chainTick.value++
    }

    /** Маршрут вкладок: Тор поднят — WebView идёт через локальный SOCKS Тора. */
    private fun applyWebViewRoute() {
        try {
            val controller = androidx.webkit.ProxyController.getInstance()
            if (chain.tor) {
                val config = androidx.webkit.ProxyConfig.Builder()
                    .addProxyRule("socks5://127.0.0.1:${TorEngine.SocksPort}")
                    .addProxyRule("direct://")
                    .build()
                controller.setProxyOverride(config, { it.run() }) {
                    android.util.Log.d("NexusRoute", "webview через тор-socks")
                }
            } else {
                controller.clearProxyOverride({ it.run() }) {
                    android.util.Log.d("NexusRoute", "webview напрямую")
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("NexusRoute", "proxy override недоступен: ${e.message}")
        }
    }

    internal fun currentChainJson(): String = chain.snapshotJson()

    /** Проверка обновления: вручную из настроек или тихо при старте. */
    internal fun checkUpdate(automatic: Boolean = false) {
        UpdateEngine.checkAsync(
            context = this,
            currentVersion = versionName(),
            onState = { state ->
                mainHandler.post { updateState.value = state }
            },
            onVoice = { text -> speak(text) },
        )
        if (automatic) Unit
    }

    private fun speak(text: String) {
        if (!prefs.getBoolean("voice", true)) return
        if (ttsReady) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nexus")
    }

    override fun onDestroy() {
        // Авто-закрытие контура: ловушки и слой гаснут вместе с сессией.
        perimeter.stop()
        TorEngine.stop(this)
        tts?.shutdown()
        super.onDestroy()
    }

    /** Загрузка контента: системный DownloadManager, файл в «Загрузки». */
    fun downloadContent(url: String, contentDisposition: String?, mimeType: String?) {
        try {
            val request = android.app.DownloadManager.Request(android.net.Uri.parse(url))
                .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
            request.setTitle(name)
            request.setDestinationInExternalPublicDir(
                android.os.Environment.DIRECTORY_DOWNLOADS, name)
            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
            manager.enqueue(request)
            speak("Загружаю $name.")
        } catch (e: Exception) {
            speak("Загрузка не удалась: ${e.message}")
        }
    }

    /** Голос наружу (используется и мостами). */
    fun speakPublic(text: String) {
        mainHandler.post { speak(text) }
    }
}

@Composable
fun BrowserScreen(
    chainJsonProvider: () -> String,
    chainTick: androidx.compose.runtime.State<Int>,
    onToggle: (String) -> Unit,
    onOpenSettings: () -> Unit,
    updateState: androidx.compose.runtime.MutableState<UpdateEngine.State>,
    onCheckUpdate: () -> Unit,
    currentVersion: String,
) {
    val context = LocalContext.current
    val activity = context as? MainActivity
    val tabs = remember { mutableStateListOf<Tab>() }
    var activeId by remember { mutableIntStateOf(0) }
    var nextId by remember { mutableIntStateOf(1) }

    fun newTab(url: String = StartPage) {
        val webView = WebView(context)
        val tab = Tab(nextId, webView)
        nextId++
        webView.configureWebView(
            activity,
            onTitle = { title -> tab.title = title },
            onImageLongPress = { imageUrl -> activity?.downloadContent(imageUrl, null, "image/*") },
        )
        webView.loadUrl(url)
        tabs.add(tab)
        activeId = tab.id
    }

    if (tabs.isEmpty()) newTab()
    val active = tabs.last { it.id == activeId }

    // Перевод применяется к активной вкладке: мост узнаёт её через эту ссылку.
    androidx.compose.runtime.LaunchedEffect(active.id) {
        activity?.applyTranslation = { index, text ->
            active.webView.evaluateJavascript(TranslatorEngine.applyJs(index, text), null)
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(Bg)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Panel)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AddressField(modifier = Modifier.weight(1f), onGo = { query ->
                val target = normalize(query)
                android.util.Log.d("NexusNav", "go: $query -> $target on ${active.webView.hashCode()}")
                active.webView.loadUrl(target)
            })
            Button(
                onClick = { newTab() },
                modifier = Modifier.height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Bg, contentColor = Aqua),
            ) {
                Text("+", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            }
            Button(
                onClick = {
                    active.webView.evaluateJavascript(
                        "window.nexusTranslatePage ? nexusTranslatePage() : 0", null)
                },
                modifier = Modifier.height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Bg, contentColor = Aqua),
            ) {
                Text("⯈", fontSize = 16.sp)
            }
            Button(
                onClick = {
                    if (activity?.studio?.hasNotes == true) {
                        activity.studio.share()
                    } else {
                        activity?.speakPublic(
                            "Заметок пока нет. Выделите текст на странице и воспользуйтесь меню выделения.")
                    }
                },
                modifier = Modifier.height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Bg, contentColor = Aqua),
            ) {
                Text("🗒", fontSize = 15.sp)
            }
            Button(
                onClick = onOpenSettings,
                modifier = Modifier.height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Bg, contentColor = Gold),
            ) {
                Text("⚙", fontSize = 18.sp)
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Panel)
                .padding(horizontal = 10.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            tabs.forEach { tab ->
                TabChip(
                    title = tab.title,
                    activeNow = tab.id == activeId,
                    onClick = { activeId = tab.id },
                    onClose = {
                        if (tabs.size == 1) {
                            tab.webView.loadUrl(StartPage)
                            return@TabChip
                        }
                        tabs.remove(tab)
                        if (activeId == tab.id) activeId = tabs.last().id
                        (tab.webView.parent as? ViewGroup)?.removeView(tab.webView)
                        tab.webView.destroy()
                    },
                )
            }
        }
        key(active.id) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { active.webView },
                update = { webView ->
                    // Читаем тик: смена цепочки перечитывает снимок в страницу.
                    chainTick.value
                    if (webView.url == StartPage) {
                        webView.evaluateJavascript(
                            "window.nexusNetworkState && nexusNetworkState(${chainJsonProvider()})",
                            null,
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun AddressField(modifier: Modifier = Modifier, onGo: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        modifier = modifier.height(52.dp),
        placeholder = { Text("адрес или поиск", color = Muted, fontSize = 13.sp) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = TextMain,
            unfocusedTextColor = TextMain,
            focusedBorderColor = Aqua,
            unfocusedBorderColor = Line,
            cursorColor = Aqua,
            focusedContainerColor = Bg,
            unfocusedContainerColor = Bg,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onGo(text); text = "" }),
        trailingIcon = {
            Text(
                "➤",
                color = Aqua,
                fontSize = 18.sp,
                modifier = Modifier
                    .clickable { onGo(text); text = "" }
                    .padding(horizontal = 12.dp),
            )
        },
    )
}

@Composable
private fun TabChip(
    title: String,
    activeNow: Boolean,
    onClick: () -> Unit,
    onClose: () -> Unit,
) {
    androidx.compose.material3.Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (activeNow) Line else Panel,
        modifier = Modifier.height(36.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp),
        ) {
            Text(title.take(14), fontSize = 11.sp,
                color = if (activeNow) TextMain else Muted, maxLines = 1)
            Text(
                "  ✕",
                fontSize = 11.sp,
                color = Gold,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .clickable { onClose() },
            )
        }
    }
}

/** Приватные умолчания WebView: JS нужен сайтам, ничего не пишем на диск. */
@SuppressLint("SetJavaScriptEnabled")
private fun WebView.configureWebView(
    activity: MainActivity?,
    onTitle: (String) -> Unit,
    onImageLongPress: (String) -> Unit,
) {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.saveFormData = false
    settings.savePassword = false
    settings.databaseEnabled = false
    // Тёмный фон страниц: алгоритмическое затемнение, запасной — force dark.
    try {
        if (androidx.webkit.WebViewFeature.isFeatureSupported(
                androidx.webkit.WebViewFeature.ALGORITHMIC_DARKENING)) {
            androidx.webkit.WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, true)
        } else {
            androidx.webkit.WebSettingsCompat.setForceDark(
                settings, androidx.webkit.WebSettingsCompat.FORCE_DARK_ON)
        }
    } catch (_: Exception) {
        // Старый движок — остаётся светлая тема самого сайта.
    }
    // Мосты стартовой страницы, студии содержимого и переводчика.
    addJavascriptInterface(StartPageBridge { type -> activity?.handleToggle(type) }, "NexusBridge")
    activity?.studio?.let { addJavascriptInterface(it.bridge, "NexusStudioBridge") }
    activity?.translatorBridge?.let { addJavascriptInterface(it, "NexusTranslatorBridge") }
    // Загрузки контента — системному DownloadManager с уведомлением.
    setDownloadListener { url, _, contentDisposition, mimeType, _ ->
        activity?.downloadContent(url, contentDisposition, mimeType)
    }
    // Долгое нажатие на картинку — сохранить фото.
    setOnLongClickListener {
        val hit = hitTestResult
        if (hit.type == android.webkit.WebView.HitTestResult.IMAGE_TYPE &&
            !hit.extra.isNullOrBlank()) {
            onImageLongPress(hit.extra!!)
            true
        } else {
            false
        }
    }
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            // Внутри приложения остаются http/https/file; прочие схемы наружу не идут.
            val scheme = request.url.scheme ?: return false
            return !(scheme == "http" || scheme == "https" || scheme == "file")
        }

        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
            super.onPageStarted(view, url, favicon)
            android.util.Log.d("NexusNav", "started: $url")
        }

        override fun onPageFinished(view: WebView, url: String) {
            super.onPageFinished(view, url)
            android.util.Log.d("NexusNav", "finished: $url")
            // Инструменты содержимого приезжают на каждую страницу.
            view.evaluateJavascript(ContentStudio.injectionsJs(), null)
            view.evaluateJavascript(TranslatorEngine.pageJs(), null)
        }
    }
    webChromeClient = object : WebChromeClient() {
        override fun onReceivedTitle(view: WebView, title: String?) {
            super.onReceivedTitle(view, title)
            if (!title.isNullOrBlank()) onTitle(title)
        }
    }
}

/** Похоже на адрес — грузим как URL; иначе — честный поиск. */
private fun normalize(input: String): String {
    val query = input.trim()
    if (query.isEmpty()) return StartPage
    val looksLikeUrl = query.contains('.') && !query.contains(' ')
    if (looksLikeUrl) {
        return if (query.startsWith("http")) query else "https://$query"
    }
    return "https://duckduckgo.com/?q=" + URLEncoder.encode(query, "UTF-8")
}

/** Экран настроек: голос, обновления, о браузере. */
@Composable
fun SettingsSheet(
    voiceEnabled: Boolean,
    onVoiceChange: (Boolean) -> Unit,
    updateState: androidx.compose.runtime.MutableState<UpdateEngine.State>,
    onCheckUpdate: () -> Unit,
    onDismiss: () -> Unit,
    currentVersion: String,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Line, contentColor = TextMain),
            ) { Text("Готово") }
        },
        title = { Text("Настройки", color = TextMain) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        Text("Голос помощника", color = TextMain, fontSize = 14.sp)
                        Text("системный TTS; нейро-голоса десктопа — фаза 2",
                            color = Muted, fontSize = 11.sp)
                    }
                    androidx.compose.material3.Switch(
                        checked = voiceEnabled,
                        onCheckedChange = onVoiceChange,
                        colors = androidx.compose.material3.SwitchDefaults.colors(
                            checkedTrackColor = Aqua),
                    )
                }
                Column {
                    Text("Обновление", color = TextMain, fontSize = 14.sp)
                    val state = updateState.value
                    val line = when (state) {
                        is UpdateEngine.State.Idle -> "не проверялось"
                        is UpdateEngine.State.Checking -> "проверяю (сейчас " + state.current + ")…"
                        is UpdateEngine.State.Downloading -> "качаю " + state.percent + "% · " + state.mb
                        is UpdateEngine.State.Ready -> "версия " + state.version + " скачана"
                        is UpdateEngine.State.UpToDate -> "версия актуальна (" + state.version + ")"
                        is UpdateEngine.State.Failed -> "не вышло: " + state.reason
                    }
                    Text(line, color = Gold, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onCheckUpdate,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Line, contentColor = Aqua),
                        ) { Text("Проверить", fontSize = 12.sp) }
                        if (state is UpdateEngine.State.Ready) {
                            val context = LocalContext.current
                            Button(
                                onClick = { UpdateEngine.install(context, state.file) },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Aqua, contentColor = Bg),
                            ) { Text("Установить", fontSize = 12.sp) }
                        }
                    }
                }
                Column {
                    Text("Nexus Monach для Android", color = TextMain, fontSize = 14.sp)
                    Text("версия " + currentVersion + " · приватные умолчания, без телеметрии",
                        color = Muted, fontSize = 11.sp)
                }
            }
        },
        containerColor = Panel,
    )
}
