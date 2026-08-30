package com.monach.nexus

import android.annotation.SuppressLint
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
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
    private val chain = ChainState()

    /** Тик перерисовки: толкает свежий снимок цепочки в стартовую страницу. */
    private val chainTick = mutableStateOf(0)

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
                    )
                }
            }
        }
    }

    /** Тумблеры стартовой страницы: состояние + голос. Двигатели туннелей — фаза 1. */
    internal fun handleToggle(type: String) {
        when (type) {
            "toggle-auto" -> {
                chain.auto = !chain.auto
                speak(if (chain.auto) "Управляющий включён. Слежу за выходом в сеть."
                else "Управляющий выключен. Маршрутом управляете вручную.")
            }
            "toggle-vless" -> {
                if (!chain.vlessConfigured) {
                    speak("Сервер не настроен. Вставьте ссылку VLESS в настройках — двигатель приезжает в фазе один.")
                    return
                }
                chain.vless = !chain.vless
                speak(if (chain.vless) "Сервер подключён." else "Сервер отключён.")
            }
            "toggle-tor" -> {
                chain.tor = !chain.tor
                speak(if (chain.tor) "Анонимный слой в цепочке. Мосты подключаются в фазе один."
                else "Анонимный слой исключён из цепочки — скорость выше.")
            }
            "toggle-warp" ->
                speak("Клиент WARP не найден. Установите официальный клиент — браузер подхватит туннель сам.")
        }
        chainTick.value++
    }

    internal fun currentChainJson(): String = chain.snapshotJson()

    private fun speak(text: String) {
        if (ttsReady) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nexus")
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }
}

@Composable
fun BrowserScreen(
    chainJsonProvider: () -> String,
    chainTick: androidx.compose.runtime.State<Int>,
    onToggle: (String) -> Unit,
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
        webView.configureWebView(activity) { title -> tab.title = title }
        webView.loadUrl(url)
        tabs.add(tab)
        activeId = tab.id
    }

    if (tabs.isEmpty()) newTab()
    val active = tabs.last { it.id == activeId }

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
private fun WebView.configureWebView(activity: MainActivity?, onTitle: (String) -> Unit) {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.saveFormData = false
    settings.savePassword = false
    settings.databaseEnabled = false
    // Стартовая страница общается с оболочкой через JS-мост.
    addJavascriptInterface(StartPageBridge { type -> activity?.handleToggle(type) }, "NexusBridge")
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
