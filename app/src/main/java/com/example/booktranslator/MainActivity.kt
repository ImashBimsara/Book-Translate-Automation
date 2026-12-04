package com.example.booktranslator

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.text.method.ScrollingMovementMethod
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvDisplay: TextView
    private lateinit var etBookInput: EditText
    private lateinit var webView: WebView

    private var chunks: List<String> = emptyList()
    private var currentIndex: Int = 0
    private var lastSavedHash: Int = 0

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvDisplay = findViewById(R.id.tvDisplay)
        tvDisplay.movementMethod = ScrollingMovementMethod()
        etBookInput = findViewById(R.id.etBookInput)
        webView = findViewById(R.id.webView)

        val btnStart: Button = findViewById(R.id.btnStart)
        val btnGrabNow: Button = findViewById(R.id.btnGrabNow)
        val btnNext: Button = findViewById(R.id.btnNext)

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.webChromeClient = WebChromeClient()

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                logDisplay("WEBVIEW", "Page loaded: ${url ?: ""}")
            }
        }

        logDisplay("APP", "WebView Book Translator ready")

        btnStart.setOnClickListener {
            val raw = etBookInput.text.toString().trim()
            if (raw.isEmpty()) {
                logDisplay("APP", "මුලින්ම පොතේ text paste කරන්න.")
                return@setOnClickListener
            }
            chunks = splitChunks(raw, 700)
            currentIndex = 0
            lastSavedHash = 0
            logDisplay("APP", "Chunks ${chunks.size} ක් සකසන ලදී.")
            loadChunkInWebView()
        }

        btnGrabNow.setOnClickListener {
            extractAndSaveFromWebView(isManualTrigger = true)
        }

        btnNext.setOnClickListener {
            if (currentIndex < chunks.size) {
                loadChunkInWebView()
            } else {
                tvStatus.text = "Status: සියලුම chunks (${chunks.size}) අවසන්!"
                logDisplay("APP", "All chunks completed.")
            }
        }
    }

    private fun loadChunkInWebView() {
        if (currentIndex >= chunks.size) {
            tvStatus.text = "Status: සියලුම chunks (${chunks.size}) අවසන්!"
            logDisplay("APP", "All chunks completed.")
            return
        }

        val chunk = chunks[currentIndex]
        currentIndex += 1
        lastSavedHash = 0
        tvStatus.text = "Status: Chunk $currentIndex / ${chunks.size} -> WebView"

        val encodedQuery = Uri.encode("Translate to Sinhala: $chunk")
        val targetUrl = "https://www.google.com/search?q=$encodedQuery"

        logDisplay("WEBVIEW", "Loading Chunk $currentIndex / ${chunks.size}")
        webView.loadUrl(targetUrl)
    }

    private fun extractAndSaveFromWebView(isManualTrigger: Boolean) {
        if (currentIndex == 0) {
            if (isManualTrigger) logDisplay("APP", "මුලින්ම Start ඔබන්න.")
            return
        }

        val js = """
            (function() {
                var bodyText = document.body ? document.body.innerText : "";
                var lines = bodyText.split("\n");
                var sinhalaLines = [];
                var sinhalaRegex = /[\u0D80-\u0DFF]/;

                for (var i = 0; i < lines.length; i++) {
                    var line = lines[i].trim();
                    if (!line) continue;
                    if (line === "Google පරිවර්තනය") continue;
                    if (line.indexOf("පෙළ පරිවර්තනය") !== -1 && line.indexOf("රූප පරිවර්තනය") !== -1) continue;
                    if (line.indexOf("AI can make mistakes") !== -1) continue;
                    if (line.indexOf("Show more") === 0) continue;
                    if (line.indexOf("(Note:") === 0) continue;
                    if (line.indexOf("Incomplete ending:") === 0) continue;
                    if (sinhalaRegex.test(line)) {
                        sinhalaLines.push(line);
                    }
                }
                return sinhalaLines.join("\n");
            })();
        """.trimIndent()

        webView.evaluateJavascript(js) { rawResult ->
            val extracted = unescapeJsString(rawResult ?: "").trim()

            if (extracted.isEmpty()) {
                if (isManualTrigger) {
                    logDisplay("WEBVIEW", "තවම Sinhala text එක load වී නැහැ. තත්පර කිහිපයක් ඉඳ 'Grab and Save' ඔබන්න.")
                }
                return@evaluateJavascript
            }

            val lower = extracted.lowercase(Locale.ROOT)
            if (lower.contains("unusual traffic") || lower.contains("captcha") || lower.contains("verify you are human")) {
                tvStatus.text = "Status: CAPTCHA detected! WebView එකේ solve කර 'Grab and Save' ඔබන්න"
                if (isManualTrigger) {
                    logDisplay("WEBVIEW", "CAPTCHA පෙනේ. එය solve කර 'Grab and Save' ඔබන්න.")
                }
                return@evaluateJavascript
            }

            val contentHash = extracted.hashCode()
            if (!isManualTrigger && contentHash == lastSavedHash) {
                return@evaluateJavascript
            }

            if (contentHash == lastSavedHash) {
                if (isManualTrigger) {
                    logDisplay("APP", "මෙම Chunk $currentIndex පරිවර්තනය දැනටමත් save කර ඇත.")
                }
                return@evaluateJavascript
            }

            lastSavedHash = contentHash
            copyToClipboard("Translated Chunk $currentIndex", extracted)

            val outFile = File(getExternalFilesDir(null), "translated_book.txt")
            outFile.appendText("=== CHUNK $currentIndex ===\n$extracted\n\n")

            tvStatus.text = "Status: Chunk $currentIndex / ${chunks.size} Saved"
            logDisplay("APP", "Saved clean Sinhala Chunk $currentIndex (${extracted.length} chars)")
        }
    }

    private fun copyToClipboard(label: String, text: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun unescapeJsString(jsStr: String): String {
        if (jsStr.length >= 2 && jsStr.startsWith("\"") && jsStr.endsWith("\"")) {
            val inner = jsStr.substring(1, jsStr.length - 1)
            return inner
                .replace("\\n", "\n")
                .replace("\\r", "")
                .replace("\\t", "\t")
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
        }
        return jsStr
    }

    private fun splitChunks(text: String, maxChars: Int): List<String> {
        val list = mutableListOf<String>()
        val normalized = text.replace("\r\n", "\n").trim()
        var idx = 0

        while (idx < normalized.length) {
            var end = minOf(idx + maxChars, normalized.length)
            if (end < normalized.length) {
                val window = normalized.substring(idx, end)
                val breakPos = maxOf(
                    window.lastIndexOf('\n'),
                    window.lastIndexOf(". "),
                    window.lastIndexOf("? "),
                    window.lastIndexOf("! "),
                    window.lastIndexOf(' ')
                )
                if (breakPos > maxChars / 2) {
                    end = idx + breakPos + 1
                }
            }
            val part = normalized.substring(idx, end).trim()
            if (part.isNotEmpty()) {
                list.add(part)
            }
            idx = end
        }
        return list
    }

    private fun logDisplay(source: String, message: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        tvDisplay.append("[$stamp] [$source] $message\n")
    }
}
