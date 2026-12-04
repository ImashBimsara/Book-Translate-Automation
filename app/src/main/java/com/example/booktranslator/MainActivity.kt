package com.example.booktranslator

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.method.ScrollingMovementMethod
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

    private var chunks: List<String> = emptyList()
    private var currentIndex: Int = 0
    private var waitingForCaptcha: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvDisplay = findViewById(R.id.tvDisplay)
        tvDisplay.movementMethod = ScrollingMovementMethod()
        etBookInput = findViewById(R.id.etBookInput)

        val btnStart: Button = findViewById(R.id.btnStart)
        val btnContinue: Button = findViewById(R.id.btnContinue)
        val btnSaveClip: Button = findViewById(R.id.btnSaveClip)

        logDisplay("APP", "App ready (APP <-> BROWSER)")

        btnStart.setOnClickListener {
            val raw = etBookInput.text.toString().trim()
            if (raw.isEmpty()) {
                logDisplay("APP", "මුලින්ම පොතේ text paste කරන්න.")
                return@setOnClickListener
            }
            chunks = splitChunks(raw, 750)
            currentIndex = 0
            waitingForCaptcha = false
            logDisplay("APP", "Chunks ${chunks.size} ක් සකසන ලදී.")
            sendNextChunkToBrowser()
        }

        btnContinue.setOnClickListener {
            if (waitingForCaptcha) {
                waitingForCaptcha = false
                logDisplay("BROWSER", "CAPTCHA solved manually -> ඊළඟ chunk එකට යමින්...")
            }
            sendNextChunkToBrowser()
        }

        btnSaveClip.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clipText = clipboard.primaryClip
                ?.getItemAt(0)
                ?.coerceToText(this)
                ?.toString()
                ?.trim()
                .orEmpty()

            if (clipText.isNotEmpty()) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Translated Sinhala", clipText))
                val outFile = File(getExternalFilesDir(null), "translated_book.txt")
                outFile.appendText("=== CHUNK $currentIndex ===\n$clipText\n\n")
                logDisplay("APP", "Auto-copied & saved Chunk $currentIndex -> ${outFile.name}")
            } else {
                logDisplay("APP", "Clipboard එකේ text එකක් නැහැ.")
            }
        }
    }

    private fun sendNextChunkToBrowser() {
        if (currentIndex >= chunks.size) {
            tvStatus.text = "Status: සියලුම chunks (${chunks.size}) අවසන්!"
            logDisplay("APP", "Workflow completed.")
            return
        }

        val chunk = chunks[currentIndex]
        currentIndex += 1
        tvStatus.text = "Status: Chunk $currentIndex / ${chunks.size} -> Browser"

        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Book Chunk", chunk))

        val encodedQuery = Uri.encode("Translate to Sinhala: $chunk")
        val uri = Uri.parse("https://www.google.com/search?q=$encodedQuery")

        waitingForCaptcha = true
        logDisplay("BROWSER", "Opened Chunk $currentIndex in Browser (CAPTCHA ආවොත් solve කර නැවත App එකට එන්න)")

        startActivity(Intent(Intent.ACTION_VIEW, uri))
    }

    override fun onPause() {
        super.onPause()
        logDisplay("BROWSER", "Switched away from App -> Browser")
    }

    override fun onResume() {
        super.onResume()
        logDisplay("APP", "Returned to App screen")
        if (waitingForCaptcha) {
            tvStatus.text = "Status: PAUSED (CAPTCHA solve කළා නම් 'Continue' ඔබන්න)"
        }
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

    private fun logDisplay(windowName: String, message: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        tvDisplay.append("[$stamp] [$windowName] $message\n")
    }
}
