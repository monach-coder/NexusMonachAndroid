package com.monach.nexus

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Перевод страницы на русский — модели ML Kit НА УСТРОЙСТВЕ: после загрузки
 * языкового пакета перевод идёт офлайн, текст никуда не отправляется.
 * Философия та же, что у локального переводчика десктопа.
 */
object TranslatorEngine {
    private val busy = AtomicBoolean(false)

    /**
     * Перевести пачку текстовых узлов: JS собирает их с разделителем,
     * натив переводит чанками и возвращает переводы в том же порядке.
     */
    fun translateChunks(
        chunks: List<String>,
        onProgress: (Int) -> Unit,
        onDone: (List<String>) -> Unit,
        onVoice: (String) -> Unit,
    ) {
        if (!busy.compareAndSet(false, true)) return
        identifyLanguage(chunks.joinToString(" ").take(400)) { source ->
            if (source == null || source == "ru" || source == "und") {
                busy.set(false)
                onVoice("Перевод не нужен: язык страницы русский или не распознан.")
                onDone(emptyList())
                return@identifyLanguage
            }
            val targetCode = TranslateLanguage.fromLanguageTag(source)
                ?: TranslateLanguage.ENGLISH
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(targetCode)
                .setTargetLanguage(TranslateLanguage.RUSSIAN)
                .build()
            val translator = Translation.getClient(options)
            translator.downloadModelIfNeeded(
                DownloadConditions.Builder().build()
            ).addOnCompleteListener { _ ->
                val results = mutableListOf<String>()
                val iterator = chunks.iterator()
                fun next() {
                    if (!iterator.hasNext()) {
                        busy.set(false)
                        translator.close()
                        onDone(results)
                        return
                    }
                    val chunk = iterator.next()
                    translator.translate(chunk)
                        .addOnSuccessListener { translated ->
                            results.add(translated)
                            onProgress(results.size * 100 / chunks.size.coerceAtLeast(1))
                            next()
                        }
                        .addOnFailureListener {
                            results.add(chunk)
                            next()
                        }
                }
                next()
            }
        }
    }

    private fun identifyLanguage(sample: String, onResult: (String?) -> Unit) {
        LanguageIdentification.getClient()
            .identifyLanguage(sample)
            .addOnSuccessListener { tag -> onResult(tag) }
            .addOnFailureListener { onResult(null) }
    }

    /** JS: собрать текстовые узлы, заменить их переводом. */
    fun pageJs(): String = """
        (function () {
          if (window.__nexusTranslate) return;
          window.__nexusTranslate = true;
          window.nexusTranslatePage = function () {
            var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, {
              acceptNode: function (n) {
                if (!n.parentElement) return NodeFilter.FILTER_REJECT;
                var tag = n.parentElement.tagName;
                if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT')
                  return NodeFilter.FILTER_REJECT;
                return n.textContent.trim().length >= 2 ? NodeFilter.FILTER_ACCEPT
                  : NodeFilter.FILTER_REJECT;
              }
            });
            var nodes = [];
            while (walker.nextNode()) nodes.push(walker.currentNode);
            var chunk = '';
            var groups = [];
            var group = [];
            for (var i = 0; i < nodes.length; i++) {
              var t = nodes[i].textContent.trim();
              if (t.length < 2) continue;
              if ((chunk + t).length > 4000) { groups.push(group); group = []; chunk = ''; }
              group.push({ node: nodes[i], text: t });
              chunk += t;
            }
            if (group.length) groups.push(group);
            var payloads = groups.map(function (g) {
              return g.map(function (x) { return x.text; }).join('\n\u0001\n');
            });
            window.NexusTranslatorBridge.translate(
              JSON.stringify(payloads),
              groups.map(function (g) { return g.length; }));
            window.__nexusTranslateGroups = groups;
            window.__nexusTranslateDone = 0;
          };
        })();
    """.trimIndent()

    /** JS: применить переведённые чанки (в том же порядке). */
    fun applyJs(chunkIndex: Int, translated: String): String {
        val escaped = translated
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", "\\n")
        return """
            (function () {
              var groups = window.__nexusTranslateGroups || [];
              var g = groups[$chunkIndex];
              if (!g) return;
              var parts = '$escaped'.split('\n');
              for (var i = 0; i < g.length && i < parts.length; i++) {
                g[i].node.textContent = parts[i];
              }
            })();
        """.trimIndent()
    }
}
