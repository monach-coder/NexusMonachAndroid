package com.monach.nexus

import android.content.Context
import android.content.Intent
import android.webkit.JavascriptInterface
import org.json.JSONArray
import org.json.JSONObject

/**
 * Работа с содержимым страниц — мобильная родня десктопных аннотаций:
 * выделения цветом, текстовые заметки, выгрузка дерева в Markdown.
 * Всё живёт в памяти сеанса (приватные умолчания); экспорт — пользователю
 * через системный диалог сохранения или шару.
 */
class ContentStudio(private val context: Context) {

    data class Note(
        val pageUrl: String,
        val pageTitle: String,
        val quote: String,
        val note: String,
        val kind: String,
    )

    private val notes = mutableListOf<Note>()

    val hasNotes: Boolean get() = notes.isNotEmpty()

    /** JS-мост: выделение/заметка приходят со страницы. */
    val bridge = Bridge()

    inner class Bridge {
        @JavascriptInterface
        fun postNote(json: String) {
            val obj = JSONObject(json)
            notes.add(
                Note(
                    pageUrl = obj.optString("url"),
                    pageTitle = obj.optString("title"),
                    quote = obj.optString("quote"),
                    note = obj.optString("note"),
                    kind = obj.optString("kind", "выделение"),
                ),
            )
        }

        @JavascriptInterface
        fun voice(text: String) {
            (context as? MainActivity)?.speakPublic(text)
        }
    }

    /** Дерево заметок одним Markdown-документом, с группировкой по страницам. */
    fun toMarkdown(): String {
        if (notes.isEmpty()) return ""
        val byPage = notes.groupBy { it.pageUrl to it.pageTitle }
        val builder = StringBuilder()
        builder.appendLine("# Заметки Nexus Monach")
        builder.appendLine()
        for ((page, pageNotes) in byPage) {
            builder.appendLine("## ${page.second.ifBlank { page.first }}")
            builder.appendLine("_${page.first}_")
            builder.appendLine()
            for (n in pageNotes) {
                if (n.quote.isNotBlank()) builder.appendLine("> ${n.quote.replace("\n", " ")}")
                if (n.note.isNotBlank()) builder.appendLine(n.note)
                builder.appendLine("· ${n.kind}")
                builder.appendLine()
            }
        }
        return builder.toString()
    }

    /** Поделиться деревом заметок (любое приложение, которое принимает текст). */
    fun share() {
        val md = toMarkdown()
        if (md.isEmpty()) return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/markdown"
            putExtra(Intent.EXTRA_TEXT, md)
            putExtra(Intent.EXTRA_TITLE, "Заметки Nexus Monach")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(
            Intent.createChooser(intent, "Заметки").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    companion object {
        /** Скрипт выделений: оборачивает selection в mark, шлёт заметку в мост. */
        fun injectionsJs(): String = """
            (function () {
              if (window.__nexusStudio) return;
              window.__nexusStudio = true;
              window.nexusStudio = {
                highlight: function (color) {
                  var sel = window.getSelection();
                  if (!sel || sel.isCollapsed) return '';
                  var quote = sel.toString();
                  try {
                    var range = sel.getRangeAt(0);
                    var mark = document.createElement('mark');
                    mark.style.backgroundColor = color;
                    mark.style.color = '#0b1018';
                    range.surroundContents(mark);
                  } catch (e) { /* выделение через границы узлов — просто цитата */ }
                  sel.removeAllRanges();
                  return quote;
                },
                note: function (text, quote) {
                  window.NexusStudioBridge.postNote(JSON.stringify({
                    url: location.href,
                    title: document.title,
                    quote: quote || '',
                    note: text,
                    kind: 'заметка'
                  }));
                },
                send: function (quote, kind) {
                  window.NexusStudioBridge.postNote(JSON.stringify({
                    url: location.href,
                    title: document.title,
                    quote: quote,
                    note: '',
                    kind: kind
                  }));
                },
                selection: function () {
                  var sel = window.getSelection();
                  return sel ? sel.toString() : '';
                }
              };
            })();
        """.trimIndent()
    }
}
