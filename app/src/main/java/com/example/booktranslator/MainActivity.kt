package com.example.booktranslator

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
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
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvPdfInfo: TextView
    private lateinit var tvDisplay: TextView
    private lateinit var etBookInput: EditText
    private lateinit var webView: WebView

    private val mainHandler = Handler(Looper.getMainLooper())
    private var chunks: List<String> = emptyList()
    private var currentIndex: Int = 0 // 1-based index of currently loaded chunk (0 = none)
    private var lastSavedHash: Int = 0

    // Auto extraction, image & PDF state
    private var autoGrabEnabled: Boolean = true
    private var autoNextEnabled: Boolean = true
    private var candidateText: String = ""
    private var stableCount: Int = 0
    private var isCurrentChunkSaved: Boolean = false
    private var currentBookTitle: String = "Translated Book (Sinhala)"
    private var extractedBookImages: List<Bitmap> = emptyList()
    private val translatedSections = mutableListOf<SinhalaPdfGenerator.SectionBlock>()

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

        PDFBoxResourceLoader.init(applicationContext)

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
        val btnRetry: Button = findViewById(R.id.btnRetry)

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.userAgentString =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
        webView.webChromeClient = WebChromeClient()

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                logDisplay("WEBVIEW", "Page loaded: ${url ?: ""}")
                candidateText = ""
                stableCount = 0
            }
        }

        logDisplay("APP", "PDFBox Book Translator ready (Chunk size: 700, Images + Retry enabled)")

        btnPickPdf.setOnClickListener {
            pickPdfLauncher.launch(arrayOf("application/pdf"))
        }

        btnStart.setOnClickListener {
            val raw = etBookInput.text.toString().trim()
            if (raw.isEmpty()) {
                logDisplay("APP", "මුලින්ම PDF එකක් තෝරන්න හෝ text paste කරන්න.")
                return@setOnClickListener
            }
            val cleaned = cleanPdfText(raw)
            chunks = splitChunks(cleaned, 700)
            currentIndex = 0
            lastSavedHash = 0
            translatedSections.clear()
            autoGrabEnabled = true
            logDisplay("APP", "මුළු කොටස් (Chunks): ${chunks.size} ක් සකසන ලදී (700 chars). Chunk 1 ආරම්භ වේ.")
            loadChunkAtIndex(0)
            startPolling()
        }

        btnGrabNow.setOnClickListener {
            autoGrabEnabled = true
            extractAndSaveFromWebView(isManualTrigger = true)
        }

        btnNext.setOnClickListener {
            if (currentIndex < chunks.size) {
                autoGrabEnabled = true
                loadChunkAtIndex(currentIndex)
                startPolling()
            } else {
                stopPolling()
                rebuildBookPdfAuto()
                tvStatus.text = "Status: සියලුම chunks (${chunks.size}) අවසන්! PDF Ready"
                logDisplay("APP", "All chunks completed.")
            }
        }

        btnRetry.setOnClickListener {
            if (chunks.isEmpty()) {
                logDisplay("APP", "Retry කිරීමට chunks සකසා නැත. මුලින්ම Start ඔබන්න.")
                return@setOnClickListener
            }
            val targetZeroBased = if (currentIndex > 0) currentIndex - 1 else 0
            autoGrabEnabled = true
            isCurrentChunkSaved = false
            lastSavedHash = 0
            candidateText = ""
            stableCount = 0
            logDisplay("APP", "Retrying Chunk ${targetZeroBased + 1} / ${chunks.size}...")
            loadChunkAtIndex(targetZeroBased)
            startPolling()
        }
    }

    private fun buildTranslationPrompt(chunk: String): String {
        val singleLineChunk = chunk.replace(Regex("\\s+"), " ").trim()
        return "Translate this English book passage accurately into natural Sinhala without adding notes or explanations: \"$singleLineChunk\""
    }

    private fun loadChunkAtIndex(zeroBasedIndex: Int) {
        if (zeroBasedIndex < 0 || zeroBasedIndex >= chunks.size) {
            stopPolling()
            rebuildBookPdfAuto()
            tvStatus.text = "Status: සියලුම chunks (${chunks.size}) අවසන්! PDF Ready"
            logDisplay("APP", "All chunks completed.")
            return
        }

        val chunk = chunks[zeroBasedIndex]
        currentIndex = zeroBasedIndex + 1
        lastSavedHash = 0
        candidateText = ""
        stableCount = 0
        isCurrentChunkSaved = false

        tvStatus.text = "Status: Chunk $currentIndex / ${chunks.size} -> Waiting..."

        val prompt = buildTranslationPrompt(chunk)
        val encodedQuery = Uri.encode(prompt)
        val targetUrl = "https://www.google.com/search?q=$encodedQuery"

        logDisplay("WEBVIEW", "Loading Chunk $currentIndex / ${chunks.size}")
        webView.loadUrl(targetUrl)
    }

    private fun handlePdfSelected(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) {
        }

        val fileName = getFileName(uri) ?: "book.pdf"
        currentBookTitle = fileName.removeSuffix(".pdf").removeSuffix(".PDF")
        extractedBookImages = emptyList()
        tvStatus.text = "Status: PDFBox extracting text & images..."
        logDisplay("PDF", "Opening $fileName with PDFBox ...")

        Thread {
            var pageCount = 0
            var extractedText = ""
            var pageImages: List<Bitmap> = emptyList()

            try {
                contentResolver.openInputStream(uri)?.use { inputStream ->
                    PDDocument.load(inputStream).use { document ->
                        pageCount = document.numberOfPages
                        val stripper = PDFTextStripper()
                        stripper.sortByPosition = false
                        stripper.startPage = 1
                        stripper.endPage = pageCount
                        extractedText = cleanPdfText(stripper.getText(document))

                        pageImages = PdfImageExtractor
                            .extractImagesWithPositions(document)
                            .map { it.bitmap }
                    }
                }
            } catch (e: Exception) {
                logDisplay("PDF", "PDFBox error: ${e.message ?: "unknown"}")
            }

            runOnUiThread {
                extractedBookImages = pageImages
                if (extractedText.isBlank()) {
                    tvPdfInfo.text = "PDF: $fileName (Pages: $pageCount, Images: ${pageImages.size}) - No text"
                    tvStatus.text = "Status: Text හමු නොවීය (Scanned/Image PDF විය හැක)"
                    logDisplay("PDF", "PDFBox මඟින් text extract කළ නොහැකි විය. Images found: ${pageImages.size}")
                } else {
                    etBookInput.setText(extractedText)
                    val previewChunks = splitChunks(extractedText, 700)
                    tvPdfInfo.text = "PDF: $fileName | Pages: $pageCount | Chunks: ${previewChunks.size} | Images: ${pageImages.size}"
                    tvStatus.text = "Status: PDF Ready (${previewChunks.size} chunks, ${pageImages.size} imgs). Press Start"
                    logDisplay(
                        "PDF",
                        "Extracted ${extractedText.length} chars & ${pageImages.size} images from $pageCount pages -> ${previewChunks.size} chunks."
                    )
                }
            }
        }.start()
    }

    private fun getImagesForChunk(chunkNum: Int, totalChunks: Int): List<Bitmap> {
        if (extractedBookImages.isEmpty() || totalChunks <= 0) return emptyList()
        return extractedBookImages.filterIndexed { index, _ ->
            val mappedChunk = ((index.toLong() * totalChunks) / extractedBookImages.size).toInt() + 1
            mappedChunk == chunkNum
        }
    }

    private fun cleanPdfText(input: String): String {
        return input
            .replace("\r\n", "\n")
            .replace(Regex("-\\s*\n\\s*"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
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

    private fun extractAndSaveFromWebView(isManualTrigger: Boolean) {
        if (currentIndex == 0) {
            if (isManualTrigger) logDisplay("APP", "මුලින්ම Start ඔබන්න.")
            return
        }

        val js = """
            (function() {
                var bodyText = document.body ? (document.body.innerText || "") : "";
                var lowerBody = bodyText.toLowerCase();
                if (
                    lowerBody.indexOf("did not match any documents") !== -1 ||
                    lowerBody.indexOf("කිසිදු ලේඛනයකට නොගැළපේ") !== -1
                ) {
                    return "__NOT_FOUND__";
                }
                if (
                    lowerBody.indexOf("unusual traffic") !== -1 ||
                    lowerBody.indexOf("verify you are human") !== -1
                ) {
                    return "__CAPTCHA__";
                }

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

                var sourceText = aiContainer ? (aiContainer.innerText || "") : bodyText;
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

            if (extracted == "__NOT_FOUND__") {
                autoGrabEnabled = false
                stopPolling()
                tvStatus.text = "Status: Not Found on Chunk $currentIndex! Press Retry"
                logDisplay("WEBVIEW", "Not found on Chunk $currentIndex. Stopped auto-loop. Press Retry to retry.")
                return@evaluateJavascript
            }

            if (extracted == "__CAPTCHA__") {
                autoGrabEnabled = false
                stopPolling()
                tvStatus.text = "Status: CAPTCHA! Solve කර Retry / Grab and Save ඔබන්න"
                logDisplay("WEBVIEW", "CAPTCHA detected. Auto-loop paused.")
                return@evaluateJavascript
            }

            if (extracted.isEmpty()) {
                if (isManualTrigger) {
                    logDisplay("WEBVIEW", "තවම Sinhala translation එක load වී නැහැ.")
                }
                return@evaluateJavascript
            }

            if (!isManualTrigger) {
                if (extracted == candidateText && extracted.length >= 25) {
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

            val chunkImages = getImagesForChunk(currentIndex, chunks.size)
            translatedSections.add(
                SinhalaPdfGenerator.SectionBlock(
                    title = "කොටස $currentIndex",
                    description = extracted,
                    images = chunkImages
                )
            )
            rebuildBookPdfAuto()

            tvStatus.text = "Status: Chunk $currentIndex / ${chunks.size} Saved -> PDF Updated"
            logDisplay("APP", "Saved Chunk $currentIndex (${extracted.length} chars, ${chunkImages.size} imgs) into PDF")

            if (autoNextEnabled && currentIndex < chunks.size) {
                mainHandler.postDelayed({
                    if (autoGrabEnabled) {
                        loadChunkAtIndex(currentIndex)
                    }
                }, 3500L)
            } else if (currentIndex >= chunks.size) {
                stopPolling()
                rebuildBookPdfAuto()
                tvStatus.text = "Status: සියලුම chunks (${chunks.size}) අවසන්! PDF Ready"
                logDisplay("APP", "All chunks completed.")
            }
        }
    }

    private fun rebuildBookPdfAuto() {
        val pdfOutFile = File(getExternalFilesDir(null), "translated_book_sinhala.pdf")
        val snapshot = translatedSections.toList()
        Thread {
            try {
                SinhalaPdfGenerator.generateTranslatedPdf(
                    outputFile = pdfOutFile,
                    bookTitle = currentBookTitle,
                    blocks = snapshot
                )
                runOnUiThread {
                    logDisplay("PDF", "Auto-updated ${pdfOutFile.name} (${snapshot.size} sections)")
                }
            } catch (e: Exception) {
                runOnUiThread {
                    logDisplay("PDF", "PDF generation error: ${e.message}")
                }
            }
        }.start()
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
