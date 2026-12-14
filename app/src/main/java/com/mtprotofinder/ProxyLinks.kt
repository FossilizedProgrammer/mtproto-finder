package com.mtprotofinder

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import java.net.URLDecoder

/**
 * Turns a found proxy link into a one-tap Telegram deep link.
 *
 * A proxy link from a channel looks like:
 *   https://t.me/proxy?server=1.2.3.4&amp;port=443&amp;secret=dd...
 * Telegram itself understands the same thing as:
 *   tg://proxy?server=1.2.3.4&amp;port=443&amp;secret=dd...
 * and the SOCKS5 form as tg://socks?server=...&amp;port=...&amp;user=...&amp;pass=...
 *
 * This is plain Android intent code written here from scratch; it does
 * not contain code, names or artwork from any other app.
 */
object TelegramLinks {

    /** Well-known Telegram client package ids on Android. */
    private val CLIENT_PACKAGES = listOf(
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.telegram.plus",
        "com.exteragram.messenger",
        "tw.nekomimi.nekogram",
        "xyz.nextalone.nagram",
        "com.radolyn.ayugram",
        "org.telegram.mdgram",
        "org.telegram.BifToGram",
        "app.nicegram",
        "com.iMe.android",
        "ir.ilmili.telegraph"
    )

    private val PROXY_HOSTS = setOf("t.me", "telegram.me", "telegram.dog", "telegra.ph")

    /** Scheme ("proxy" or "socks") and query of a proxy link we can open in Telegram. */
    data class Parsed(val scheme: String, val query: String)

    fun parse(raw: String): Parsed? {
        val link = raw.trim()
        if (link.isEmpty()) return null
        return try {
            val uri = Uri.parse(link)
            val scheme = uri.scheme?.lowercase()
            val path = uri.path ?: ""
            val outScheme = when {
                scheme == "tg" && (path == "/proxy" || path == "/socks") -> path.removePrefix("/")
                scheme == "tg" && path.isEmpty() ->
                    // tg://proxy?... reports path empty on some Android versions
                    uri.host?.lowercase()?.takeIf { it == "proxy" || it == "socks" } ?: return null
                (scheme == "http" || scheme == "https") && uri.host?.lowercase() in PROXY_HOSTS -> {
                    val seg = path.trim('/').substringBefore('/')
                    if (seg == "proxy" || seg == "socks") seg else return null
                }
                else -> return null
            }
            val query = uri.encodedQuery ?: return null
            if (query.isBlank() || !query.contains("server=")) null
            else Parsed(outScheme, query)
        } catch (_: Exception) {
            null
        }
    }

    fun tgUri(raw: String): Uri? = parse(raw)?.let { Uri.parse("tg://$it.scheme?$it.query") }

    /**
     * Rebuilds the query from decoded server/port/secret values.
     * The scraped link sometimes carries extra spaces or encoding that
     * makes Telegram spin forever, so the three values are rebuilt
     * cleanly; everything else (user/pass for SOCKS) is kept as decoded.
     */
    fun cleanTgUri(raw: String): Uri? {
        val p = parse(raw) ?: return null
        val params = linkedMapOf<String, String>()
        for (pair in p.query.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val k = if (eq >= 0) pair.substring(0, eq) else pair
            val v = if (eq >= 0) pair.substring(eq + 1) else ""
            params[decode(k).trim()] = decode(v).trim()
        }
        val server = params["server"]
        val port = params["port"]
        if (server.isNullOrBlank() || port.isNullOrBlank()) return tgUri(raw)
        val built = Uri.Builder()
            .scheme("tg")
            .authority(p.scheme)
            .appendQueryParameter("server", server)
            .appendQueryParameter("port", port)
        if (params.containsKey("secret")) {
            params["secret"]?.let { built.appendQueryParameter("secret", it) }
        }
        for ((k, v) in params) {
            if (k == "server" || k == "port" || k == "secret") continue
            built.appendQueryParameter(k, v)
        }
        return built.build()
    }

    private fun decode(s: String): String = try {
        URLDecoder.decode(s, "UTF-8")
    } catch (_: Exception) {
        s
    }

    fun httpsUri(raw: String): Uri? {
        val p = parse(raw) ?: return null
        return Uri.parse("https://t.me/${p.scheme}?${p.query}")
    }

    /** First installed Telegram client package, or null if none is installed. */
    fun findClient(context: Context): String? {
        val pm = context.packageManager
        return CLIENT_PACKAGES.firstOrNull { pkg ->
            try {
                pm.getPackageInfo(pkg, PackageManager.MATCH_ALL)
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    /**
     * Opens [link] in Telegram. Returns true when a client handled it.
     * Falls back: specific client -> tg:// via Android chooser ->
     * https://t.me/proxy... in the browser.
     */
    fun openInTelegram(context: Context, link: String): Boolean {
        val tg = cleanTgUri(link) ?: return false

        findClient(context)?.let { pkg ->
            val intent = Intent(Intent.ACTION_VIEW, tg).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
                // fall through to the generic attempts below
            }
        }

        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, tg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return true
        }

        httpsUri(link)?.let { web ->
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, web).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                return true
            }
        }
        return false
    }
}
