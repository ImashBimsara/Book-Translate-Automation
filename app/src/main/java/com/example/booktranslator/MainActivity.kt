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
    private var autoExtractEnabled: Boolean = true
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
                if (autoExtractEnabled && currentIndex > 0) {
                    extractAndSaveFromWebView(isManualTrigger = false)
                }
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
            autoExtractEnabled = true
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
        tvStatus.text = "Status: Chunk $currentIndex / ${chunks.size} -> WebView"

        val encodedQuery = Uri.encode("Translate to Sinhala: $chunk")
        val targetUrl = "https://www.google.com/search?q=$encodedQuery"

        logDisplay("WEBVIEW", "Loading Chunk $currentIndex / ${chunks.size}")
        webView.loadUrl(targetUrl)
    }

    private fun loadChunkInWebView() {
        if (currentIndex >= chunks.size) {
            tvStatus.text = "Status: සියලුම chunks (${chunks.size}) අවසන්!"
            logDisplay("APP", "All chunks completed.")
            return
        }
    
        val chunk = chunks[currentIndex]
        currentIndex += 1
        lastSavedHash = 0 // අලුත් chunk එකකට hash reset කිරීම
        tvStatus.text = "Status: Chunk $currentIndex / ${chunks.size} -> WebView"
    
        val encodedQuery = Uri.encode("Translate to Sinhala: $chunk")
        val targetUrl = "https://www.google.com/search?q=$encodedQuery"
    
        logDisplay("WEBVIEW", "Loading Chunk $currentIndex / ${chunks.size}")
        webView.loadUrl(targetUrl)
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
        var idx = 0
        while (idx < text.length) {
            val end = minOf(idx + maxChars, text.length)
            val part = text.substring(idx, end).trim()
            if (part.isNotEmpty()) list.add(part)
            idx = end
        }
        return list
    }

    private fun logDisplay(source: String, message: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        tvDisplay.append("[$stamp] [$source] $message\n")
    }
}
