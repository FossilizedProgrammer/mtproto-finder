package com.mtprotofinder

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import finderlib.Finderlib
import finderlib.Options
import finderlib.Result
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

/**
 * UI for the Go finder core (finderlib).
 *
 * The heavy work (scraping + real MTProto ping tests) runs in Go via
 * gomobile; this activity only collects options, shows progress lines
 * and renders each working proxy as a card with one-tap actions:
 * "Use" (tg:// deep link into Telegram), Copy and Share. The screen
 * has no search knobs on purpose: the Go core auto-tunes itself to
 * the phone and the link, tries a direct connection when no access
 * proxy is given, and reports NeedsProxy only when no channel could
 * be read at all — then we show the localized VPN/proxy hint.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var btnLanguage: Button
    private lateinit var btnDonate: TextView
    private lateinit var telegramDot: View
    private lateinit var tvTelegramStatus: TextView
    private lateinit var editChannels: EditText
    private lateinit var editProxy: EditText
    private lateinit var btnStart: Button
    private lateinit var btnCopyTop: Button
    private lateinit var tvEmpty: TextView
    private lateinit var resultsContainer: LinearLayout
    private lateinit var tvLog: TextView
    private lateinit var progress: ProgressBar

    private var lastTopLinks: List<String> = emptyList()
    private var running = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // Language first: English by default, or the user's saved choice.
        AppLanguage.apply(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        btnLanguage = findViewById(R.id.btnLanguage)
        btnDonate = findViewById(R.id.btnDonate)
        telegramDot = findViewById(R.id.telegramDot)
        tvTelegramStatus = findViewById(R.id.tvTelegramStatus)
        editChannels = findViewById(R.id.editChannels)
        editProxy = findViewById(R.id.editProxy)
        btnStart = findViewById(R.id.btnStart)
        btnCopyTop = findViewById(R.id.btnCopyTop)
        tvEmpty = findViewById(R.id.tvEmpty)
        resultsContainer = findViewById(R.id.resultsContainer)
        tvLog = findViewById(R.id.tvLog)
        progress = findViewById(R.id.progress)

        btnLanguage.text = AppLanguage.currentLabel(this)
        btnLanguage.setOnClickListener { showLanguagePicker() }
        btnStart.setOnClickListener { startFinder() }
        btnCopyTop.setOnClickListener { copyTop() }
        btnDonate.setOnClickListener {
            startActivity(Intent(this, DonateActivity::class.java))
        }

        updateTelegramStatus()
        handleSharedText(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSharedText(intent)
    }

    /** A link shared into the app is tested right away, with the same auto settings. */
    private fun handleSharedText(intent: Intent?) {
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (text.isEmpty()) return
        testSharedLinks(text)
    }

    private fun updateTelegramStatus() {
        val found = TelegramLinks.findClient(this) != null
        telegramDot.visibility = if (found) View.VISIBLE else View.GONE
        tvTelegramStatus.text = if (found) getString(R.string.telegram_found) else ""
    }

    private fun showLanguagePicker() {
        val labels = AppLanguage.OPTIONS.map { it.second }.toTypedArray()
        val saved = AppLanguage.savedTag(this)
        val checked = AppLanguage.OPTIONS.indexOfFirst { it.first == saved }
            .coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.language_title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                val tag = AppLanguage.OPTIONS[which].first
                if (tag != saved) {
                    dialog.dismiss()
                    AppLanguage.saveAndApply(this, tag)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun appendLog(line: String) {
        val text = tvLog.text?.toString() ?: ""
        val next = if (text.isEmpty()) line else "$text\n$line"
        val all = next.lineSequence().toList()
        val lines = if (all.size > 60) all.subList(all.size - 60, all.size) else all
        tvLog.text = lines.joinToString("\n")
    }

    private fun setRunning(r: Boolean) {
        running = r
        progress.visibility = if (r) View.VISIBLE else View.GONE
        btnStart.isEnabled = !r
    }

    private fun showEmpty(message: String?) {
        resultsContainer.removeAllViews()
        lastTopLinks = emptyList()
        tvEmpty.visibility = View.VISIBLE
        tvEmpty.text = message ?: "—"
    }

    private fun showResults(entries: List<TopEntry>) {
        resultsContainer.removeAllViews()
        lastTopLinks = entries.map { it.link }
        tvEmpty.visibility = View.GONE
        val inflater = LayoutInflater.from(this)
        entries.forEach { entry ->
            val card = inflater.inflate(R.layout.item_proxy, resultsContainer, false)
            card.findViewById<TextView>(R.id.tvPing).text =
                getString(R.string.ping_format, "#${entry.rank}", entry.pingMs)
            val channelView = card.findViewById<TextView>(R.id.tvChannel)
            if (entry.channel.isNotBlank()) {
                channelView.visibility = View.VISIBLE
                channelView.text = getString(R.string.channel_format, entry.channel)
            } else {
                channelView.visibility = View.GONE
            }
            card.findViewById<TextView>(R.id.tvLink).text = entry.link

            card.findViewById<Button>(R.id.btnTelegram).setOnClickListener {
                addToTelegram(entry.link)
            }
            card.findViewById<Button>(R.id.btnCopy).setOnClickListener {
                copyText(entry.link)
            }
            card.findViewById<Button>(R.id.btnShare).setOnClickListener {
                shareText(entry.link)
            }
            resultsContainer.addView(card)
        }
    }

    private fun addToTelegram(link: String) {
        if (!TelegramLinks.openInTelegram(this, link)) {
            copyText(link, quiet = true)
            Toast.makeText(this, R.string.msg_telegram_missing, Toast.LENGTH_LONG).show()
            return
        }
        // Telegram checks the proxy before it shows the Connect button.
        // With the VPN off that check can never finish and the page spins.
        Toast.makeText(this, R.string.msg_use_hint, Toast.LENGTH_LONG).show()
    }

    private fun copyText(text: String, quiet: Boolean = false) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.clip_label), text))
        if (!quiet) Toast.makeText(this, R.string.msg_copied, Toast.LENGTH_SHORT).show()
    }

    private fun shareText(link: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.share_subject))
            putExtra(Intent.EXTRA_TEXT, link)
        }
        try {
            startActivity(Intent.createChooser(send, getString(R.string.share_subject)))
        } catch (_: Exception) {
            Toast.makeText(this, R.string.msg_open_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun startFinder() {
        if (running) return
        // Auto mode: the user picks only the channels and, optionally,
        // an access proxy. With no proxy typed, the Go core tries a
        // direct connection first (a system VPN routes it for us) and
        // says NeedsProxy only when no channel could be read at all.
        // Speed, timeouts and parallelism are tuned inside the core.
        val opts = Options()
        opts.channelsCSV = editChannels.text.toString().trim()
        opts.proxyURL = editProxy.text.toString().trim()

        showEmpty(getString(R.string.msg_searching))
        tvLog.text = ""
        setRunning(true)

        val cb = object : finderlib.Callbacks {
            override fun onProgress(line: String?) {
                val s = line ?: return
                lifecycleScope.launch(Dispatchers.Main) { appendLog(s) }
            }

            override fun onResult(res: Result?) {
                lifecycleScope.launch(Dispatchers.Main) {
                    setRunning(false)
                    if (res == null) {
                        showEmpty(getString(R.string.msg_no_result))
                        return@launch
                    }
                    if (res.needsProxy) {
                        showEmpty(getString(R.string.msg_need_proxy))
                        appendLog(res.message ?: getString(R.string.msg_need_proxy))
                        return@launch
                    }
                    val top = topEntries(res)
                    if (top.isEmpty()) {
                        showEmpty(getString(R.string.msg_none_found))
                    } else {
                        showResults(top)
                    }
                    appendLog(
                        getString(R.string.tested_summary, res.checked, res.scanned)
                    )
                }
            }

            override fun onError(message: String?) {
                lifecycleScope.launch(Dispatchers.Main) {
                    setRunning(false)
                    val m = message ?: getString(R.string.msg_error)
                    appendLog(m)
                    if (m.contains("proxy", ignoreCase = true) ||
                        m.contains("VPN", ignoreCase = true) ||
                        m.contains("پروکسی")
                    ) {
                        showEmpty(getString(R.string.msg_need_proxy))
                    }
                }
            }
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                Finderlib.runFinder(opts, cb)
            } catch (t: Throwable) {
                withContext(Dispatchers.Main) {
                    setRunning(false)
                    appendLog("${getString(R.string.msg_error)}: ${t.message}")
                }
            }
        }
    }

    /**
     * Tests links that were shared into the app. The shared text is
     * passed straight to the auto core, which parses the links and
     * tests them (typed access proxy if any, else direct). No knobs.
     */
    private fun testSharedLinks(text: String) {
        if (running) return
        showEmpty(getString(R.string.msg_searching))
        tvLog.text = ""
        setRunning(true)

        val cb = object : finderlib.Callbacks {
            override fun onProgress(line: String?) {
                val s = line ?: return
                lifecycleScope.launch(Dispatchers.Main) { appendLog(s) }
            }

            override fun onResult(res: Result?) {
                lifecycleScope.launch(Dispatchers.Main) {
                    setRunning(false)
                    if (res == null) {
                        showEmpty(getString(R.string.msg_no_result))
                        return@launch
                    }
                    val top = topEntries(res)
                    if (top.isEmpty()) {
                        showEmpty(getString(R.string.msg_none_found))
                    } else {
                        showResults(top)
                    }
                    appendLog(getString(R.string.tested_summary, res.checked, res.scanned))
                }
            }

            override fun onError(message: String?) {
                lifecycleScope.launch(Dispatchers.Main) {
                    setRunning(false)
                    appendLog(message ?: getString(R.string.msg_error))
                }
            }
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                Finderlib.testLinks(text, cb)
            } catch (t: Throwable) {
                withContext(Dispatchers.Main) {
                    setRunning(false)
                    appendLog("${getString(R.string.msg_error)}: ${t.message}")
                }
            }
        }
    }

    private class TopEntry(
        val link: String,
        val channel: String,
        val pingMs: Double,
        val rank: Int
    )

    /**
     * gomobile cannot expose slices of *Proxy as fields, so the fastest
     * proxies are read from the JSON view that the Go core provides.
     */
    private fun topEntries(res: Result): List<TopEntry> {
        val out = ArrayList<TopEntry>()
        try {
            val arr = JSONObject(Finderlib.resultJSON(res)).optJSONArray("top") ?: return out
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    TopEntry(
                        o.optString("link"),
                        o.optString("channel"),
                        o.optDouble("ping_ms", 0.0),
                        i + 1
                    )
                )
            }
        } catch (_: Exception) {
            // fall through with whatever was parsed
        }
        return out
    }

    private fun copyTop() {
        if (lastTopLinks.isEmpty()) {
            Toast.makeText(this, R.string.msg_run_first, Toast.LENGTH_SHORT).show()
            return
        }
        copyText(lastTopLinks.joinToString("\n"))
    }
}
