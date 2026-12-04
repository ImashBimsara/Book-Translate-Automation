package com.example.booktranslator

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.method.ScrollingMovementMethod
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Inflater

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvPdfInfo: TextView
    private lateinit var tvDisplay: TextView
    private lateinit var etBookInput: EditText
    private lateinit var webView: WebView

    private val mainHandler = Handler(Looper.getMainLooper())
    private var chunks: List<String> = emptyList()
    private var currentIndex: Int = 0
    private var lastSavedHash: Int = 0

    // Auto extraction state
    private var autoGrabEnabled: Boolean = true
    private var autoNextEnabled: Boolean = true
    private var candidateText: String = ""
    private var stableCount: Int = 0
    private var isCurrentChunkSaved: Boolean = false

    private val pickPdfLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            handlePdfSelected(uri)
        } else {
            logDisplay("APP", "PDF තේරීම අවලංගු කරන ලදී.")
        }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (autoGrabEnabled && currentIndex > 0 && !isCurrentChunkSaved) {
                extractAndSaveFromWebView(isManualTrigger = false)
            }
            mainHandler.postDelayed(this, 2000L)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvPdfInfo = findViewById(R.id.tvPdfInfo)
        tvDisplay = findViewById(R.id.tvDisplay)
        tvDisplay.movementMethod = ScrollingMovementMethod()
        etBookInput = findViewById(R.id.etBookInput)
        webView = findViewById(R.id.webView)

        val btnPickPdf: Button = findViewById(R.id.btnPickPdf)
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
                candidateText = ""
                stableCount = 0
            }
        }

        logDisplay("APP", "PDF Book Translator ready")

        btnPickPdf.setOnClickListener {
            pickPdfLauncher.launch(arrayOf("application/pdf"))
        }

        btnStart.setOnClickListener {
            val raw = etBookInput.text.toString().trim()
            if (raw.isEmpty()) {
                logDisplay("APP", "මුලින්ම PDF එකක් තෝරන්න හෝ text paste කරන්න.")
                return@setOnClickListener
            }
            chunks = splitChunks(raw, 700)
            currentIndex = 0
            lastSavedHash = 0
            autoGrabEnabled = true
            logDisplay("APP", "මුළු කොටස් (Chunks): ${chunks.size} ක් සකසන ලදී. Auto translation ආරම්භ වේ.")
            loadChunkInWebView()
            startPolling()
        }

        btnGrabNow.setOnClickListener {
            autoGrabEnabled = true
            extractAndSaveFromWebView(isManualTrigger = true)
        }

        btnNext.setOnClickListener {
            if (currentIndex < chunks.size) {
                autoGrabEnabled = true
                loadChunkInWebView()
                startPolling()
            } else {
                stopPolling()
                tvStatus.text = "Status: සියලුම chunks (${chunks.size}) අවසන්!"
                logDisplay("APP", "All chunks completed.")
            }
        }
    }

    private fun handlePdfSelected(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) {
        }

        val fileName = getFileName(uri) ?: "book.pdf"
        tvStatus.text = "Status: Extracting text from PDF..."
        logDisplay("PDF", "Reading $fileName ...")

        Thread {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            val pageCount = getPdfPageCount(uri)
            val extractedText = if (bytes != null) extractTextFromPdfBytes(bytes) else ""

            runOnUiThread {
                if (extractedText.isBlank()) {
                    tvPdfInfo.text = "PDF: $fileName (Pages: $pageCount) - No embedded text"
                    tvStatus.text = "Status: PDF එකේ text හමු නොවීය (Scanned PDF විය හැක)"
                    logDisplay("PDF", "Text layer හමු නොවීය. මෙය image/scanned PDF එකක් විය හැක.")
                } else {
                    etBookInput.setText(extractedText)
                    val previewChunks = splitChunks(extractedText, 700)
                    tvPdfInfo.text = "PDF: $fileName | Pages: $pageCount | Chunks: ${previewChunks.size}"
                    tvStatus.text = "Status: PDF Loaded (${previewChunks.size} chunks ready). Press Start"
                    logDisplay("PDF", "Extracted ${extractedText.length} chars across $pageCount pages -> ${previewChunks.size} chunks.")
                }
            }
        }.start()
    }

    private fun getFileName(uri: Uri): String? {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIdx >= 0 && cursor.moveToFirst()) {
                return cursor.getString(nameIdx)
            }
        }
        return uri.lastPathSegment
    }

    private fun getPdfPageCount(uri: Uri): Int {
        return try {
            contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    renderer.pageCount
                }
            } ?: 0
        } catch (_: Exception) {
            0
        }
    }

    private fun extractTextFromPdfBytes(pdfBytes: ByteArray): String {
        val rawLatin = String(pdfBytes, Charset.forName("ISO-8859-1"))
        val streamStartMarker = "stream"
        val streamEndMarker = "endstream"
        val sb = StringBuilder()

        var searchPos = 0
        while (true) {
            val streamPos = rawLatin.indexOf(streamStartMarker, searchPos)
            if (streamPos == -1) break

            var dataStart = streamPos + streamStartMarker.length
            if (dataStart < rawLatin.length && rawLatin[dataStart] == '\r') dataStart++
            if (dataStart < rawLatin.length && rawLatin[dataStart] == '\n') dataStart++

            val endStreamPos = rawLatin.indexOf(streamEndMarker, dataStart)
            if (endStreamPos == -1) break

            val rawStreamBytes = pdfBytes.copyOfRange(dataStart, endStreamPos)
            val dictSliceStart = maxOf(0, streamPos - 300)
            val dictSlice = rawLatin.substring(dictSliceStart, streamPos)

            val streamContent: String? = if (dictSlice.contains("/FlateDecode")) {
                inflateBytes(rawStreamBytes)?.let { String(it, Charset.forName("ISO-8859-1")) }
            } else {
                String(rawStreamBytes, Charset.forName("ISO-8859-1"))
            }

            if (streamContent != null) {
                val extractedFromStream = parsePdfTextOperators(streamContent)
                if (extractedFromStream.isNotBlank()) {
                    sb.append(extractedFromStream).append("\n")
                }
            }

            searchPos = endStreamPos + streamEndMarker.length
        }

        return sb.toString()
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    private fun inflateBytes(data: ByteArray): ByteArray? {
        return try {
            val inflater = Inflater()
            inflater.setInput(data)
            val outputStream = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count == 0 && inflater.needsDictionary()) return null
                if (count == 0) break
                outputStream.write(buffer, 0, count)
            }
            inflater.end()
            outputStream.toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    private fun parsePdfTextOperators(content: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < content.length) {
            val ch = content[i]
            if (ch == '(') {
                val token = StringBuilder()
                i++
                var depth = 1
                while (i < content.length && depth > 0) {
                    val c = content[i]
                    if (c == '\\' && i + 1 < content.length) {
                        val next = content[i + 1]
                        when (next) {
                            'n' -> token.append('\n')
                            'r' -> token.append('\r')
                            't' -> token.append('\t')
                            '(' -> token.append('(')
                            ')' -> token.append(')')
                            '\\' -> token.append('\\')
                            else -> if (next.isDigit()) {
                                val octalDigits = StringBuilder().append(next)
                                var k = 2
                                while (k <= 3 && i + k < content.length && content[i + k] in '0'..'7') {
                                    octalDigits.append(content[i + k])
                                    k++
                                }
                                val code = octalDigits.toString().toIntOrNull(8)
                                if (code != null) token.append(code.toChar())
                                i += octalDigits.length - 1
                            } else {
                                token.append(next)
                            }
                        }
                        i += 2
                        continue
                    }
                    if (c == '(') depth++
                    else if (c == ')') {
                        depth--
                        if (depth == 0) {
                            i++
                            break
                        }
                    }
                    token.append(c)
                    i++
                }
                val clean = token.toString().filter { it.code >= 32 || it == '\n' || it == '\t' }
                if (clean.isNotEmpty()) {
                    out.append(clean)
                }
                continue
            }

            // Line break / spacing operators like Td, TD, T*, ET
            if (i + 2 < content.length && content[i] == 'T' && (content[i + 1] == 'd' || content[i + 1] == 'D' || content[i + 1] == '*')) {
                val after = content[i + 2]
                if (!after.isLetterOrDigit()) {
                    out.append(' ')
                }
            }
            i++
        }
        return out.toString()
    }

    private fun startPolling() {
        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.postDelayed(pollRunnable, 2000L)
    }

    private fun stopPolling() {
        mainHandler.removeCallbacks(pollRunnable)
    }

    override fun onDestroy() {
        stopPolling()
        super.onDestroy()
    }

    private fun loadChunkInWebView() {
        if (currentIndex >= chunks.size) {
            stopPolling()
            tvStatus.text = "Status: සියලුම chunks (${chunks.size}) අවසන්!"
            logDisplay("APP", "All chunks completed.")
            return
        }

        val chunk = chunks[currentIndex]
        currentIndex += 1
        lastSavedHash = 0
        candidateText = ""
        stableCount = 0
        isCurrentChunkSaved = false

        tvStatus.text = "Status: Chunk $currentIndex / ${chunks.size} -> Auto waiting..."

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
                var sinhalaRegex = /[\u0D80-\u0DFF]/;

                function isNoiseLine(line) {
                    if (!line) return true;
                    if (line === "Google පරිවර්තනය") return true;
                    if (line.indexOf("පෙළ පරිවර්තනය") !== -1 && line.indexOf("රූප පරිවර්තනය") !== -1) return true;
                    if (line.indexOf("AI can make mistakes") !== -1) return true;
                    if (line.indexOf("Show more") === 0) return true;
                    if (line.indexOf("Dive deeper") === 0) return true;
                    if (line.indexOf("(Note:") === 0 || line.indexOf("(සටහන:") === 0) return true;
                    if (line.indexOf("Note:") === 0 || line.indexOf("සටහන:") === 0) return true;
                    if (line.indexOf("Incomplete ending:") === 0) return true;
                    if (
                        line.indexOf("පරිවර්තනය කර ගැනීමට") !== -1 ||
                        line.indexOf("භාෂා ශෛලියක්") !== -1 ||
                        line.indexOf("කරුණාකර එය මෙහි ඇතුළත්") !== -1 ||
                        line.indexOf("more formal literary style") !== -1 ||
                        line.indexOf("intended context") !== -1
                    ) return true;
                    return false;
                }

                var aiContainer = null;
                var allEls = document.querySelectorAll("div, section");
                for (var i = 0; i < allEls.length; i++) {
                    var el = allEls[i];
                    var txt = el.innerText || "";
                    if (
                        txt.indexOf("AI Overview") !== -1 &&
                        sinhalaRegex.test(txt) &&
                        txt.length > 80 &&
                        txt.length < 8000
                    ) {
                        if (!aiContainer || txt.length < (aiContainer.innerText || "").length) {
                            aiContainer = el;
                        }
                    }
                }

                var sourceText = aiContainer ? (aiContainer.innerText || "") : (document.body ? document.body.innerText : "");
                var rawLines = sourceText.split("\n");
                var cleanLines = [];

                for (var j = 0; j < rawLines.length; j++) {
                    var line = rawLines[j].trim();
                    if (!line || line === "AI Overview") continue;
                    if (isNoiseLine(line)) continue;
                    if (sinhalaRegex.test(line)) {
                        cleanLines.push(line);
                    }
                }

                return cleanLines.join("\n");
            })();
        """.trimIndent()

        webView.evaluateJavascript(js) { rawResult ->
            val extracted = unescapeJsString(rawResult ?: "").trim()

            if (extracted.isEmpty()) {
                if (isManualTrigger) {
                    logDisplay("WEBVIEW", "තවම Sinhala translation එක load වී නැහැ.")
                }
                return@evaluateJavascript
            }

            val lower = extracted.lowercase(Locale.ROOT)
            if (lower.contains("unusual traffic") || lower.contains("captcha") || lower.contains("verify you are human")) {
                autoGrabEnabled = false
                tvStatus.text = "Status: CAPTCHA! Solve කර 'Grab and Save' ඔබන්න"
                logDisplay("WEBVIEW", "CAPTCHA detected. Auto-grab paused until solved.")
                return@evaluateJavascript
            }

            if (!isManualTrigger) {
                if (extracted == candidateText && extracted.length >= 40) {
                    stableCount += 1
                } else {
                    candidateText = extracted
                    stableCount = 1
                }
                if (stableCount < 2) {
                    return@evaluateJavascript
                }
            }

            val contentHash = extracted.hashCode()
            if (contentHash == lastSavedHash || isCurrentChunkSaved) {
                if (isManualTrigger) {
                    logDisplay("APP", "මෙම Chunk $currentIndex දැනටමත් save කර ඇත.")
                }
                return@evaluateJavascript
            }

            lastSavedHash = contentHash
            isCurrentChunkSaved = true
            copyToClipboard("Translated Chunk $currentIndex", extracted)

            val outFile = File(getExternalFilesDir(null), "translated_book.txt")
            outFile.appendText("=== CHUNK $currentIndex ===\n$extracted\n\n")

            tvStatus.text = "Status: Chunk $currentIndex / ${chunks.size} Auto-Saved"
            logDisplay("APP", "Auto-saved Chunk $currentIndex (${extracted.length} chars)")

            if (autoNextEnabled && currentIndex < chunks.size) {
                mainHandler.postDelayed({
                    loadChunkInWebView()
                }, 3500L)
            }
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
        val result = mutableListOf<String>()
        val normalized = text
            .replace("\r\n", "\n")
            .replace(Regex("[ \\t]+"), " ")
            .trim()

        if (normalized.isEmpty()) return result

        val paragraphs = normalized.split("\n")
        val sentences = mutableListOf<String>()

        val abbreviations = setOf(
            "mr.", "mrs.", "ms.", "dr.", "prof.", "sr.", "jr.",
            "st.", "vs.", "etc.", "e.g.", "i.e.", "fig.", "vol.", "no."
        )

        for (rawPara in paragraphs) {
            val para = rawPara.trim()
            if (para.isEmpty()) continue

            val sb = StringBuilder()
            var i = 0
            while (i < para.length) {
                val ch = para[i]
                sb.append(ch)

                val isSentenceEndChar = (ch == '.' || ch == '!' || ch == '?')
                val nextIsSpaceOrQuote = (i + 1 >= para.length) ||
                    (para[i + 1] == ' ' || para[i + 1] == '"' || para[i + 1] == '”' || para[i + 1] == '\'')

                if (isSentenceEndChar && nextIsSpaceOrQuote) {
                    var j = i + 1
                    while (j < para.length && (para[j] == '"' || para[j] == '”' || para[j] == '\'' || para[j] == ')')) {
                        sb.append(para[j])
                        j++
                    }

                    val currentSentence = sb.toString().trim()
                    val lastWord = currentSentence
                        .substringAfterLast(' ')
                        .substringAfterLast('\n')
                        .lowercase(Locale.ROOT)

                    val isAbbreviation = abbreviations.contains(lastWord)
                    val isSingleLetterInitial = Regex("^[a-z]\\.$", RegexOption.IGNORE_CASE).matches(lastWord)
                    val isNumberList = Regex("^\\d+\\.$").matches(lastWord)

                    if (!isAbbreviation && !isSingleLetterInitial && !isNumberList) {
                        sentences.add(currentSentence)
                        sb.clear()
                    }

                    i = j
                    while (i < para.length && para[i] == ' ') {
                        i++
                    }
                    continue
                }

                i++
            }

            val leftover = sb.toString().trim()
            if (leftover.isNotEmpty()) {
                sentences.add(leftover)
            }
        }

        val currentChunk = StringBuilder()
        for (sentence in sentences) {
            if (sentence.length > maxChars) {
                if (currentChunk.isNotEmpty()) {
                    result.add(currentChunk.toString().trim())
                    currentChunk.clear()
                }
                var start = 0
                while (start < sentence.length) {
                    var end = minOf(start + maxChars, sentence.length)
                    if (end < sentence.length) {
                        val window = sentence.substring(start, end)
                        val breakAt = maxOf(window.lastIndexOf(", "), window.lastIndexOf(' '))
                        if (breakAt > maxChars / 2) {
                            end = start + breakAt + 1
                        }
                    }
                    val piece = sentence.substring(start, end).trim()
                    if (piece.isNotEmpty()) {
                        result.add(piece)
                    }
                    start = end
                }
                continue
            }

            val separator = if (currentChunk.isEmpty()) "" else " "
            if (currentChunk.length + separator.length + sentence.length <= maxChars) {
                currentChunk.append(separator).append(sentence)
            } else {
                if (currentChunk.isNotEmpty()) {
                    result.add(currentChunk.toString().trim())
                    currentChunk.clear()
                }
                currentChunk.append(sentence)
            }
        }

        if (currentChunk.isNotEmpty()) {
            result.add(currentChunk.toString().trim())
        }

        return result
    }

    private fun logDisplay(source: String, message: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        tvDisplay.append("[$stamp] [$source] $message\n")
    }
}
