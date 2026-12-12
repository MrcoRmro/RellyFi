package com.sdm.music

import android.content.Context
import android.webkit.CookieManager
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File

private fun resolveAppContext(): Context? {
    return try {
        val atClass = Class.forName("android.app.ActivityThread")
        atClass.getMethod("currentApplication").invoke(null) as? Context
    } catch (_: Exception) {
        null
    }
}

fun YoutubeDLRequest.applySensitiveBypass(context: Context? = null): YoutubeDLRequest {
    // Prioriza clientes tv y mweb para conceder avisos de contenido sensible automaticamente
    addOption("--extractor-args", "youtube:player_client=tv,mweb,web")
    addOption("--geo-bypass")

    // Si existen cookies de sesion de YouTube (+18), las adjunta automaticamente
    val ctx = context ?: resolveAppContext()
    if (ctx != null) {
        val cookieFile = File(ctx.filesDir, "youtube_cookies.txt")
        if (cookieFile.isFile && cookieFile.length() > 0L) {
            addOption("--cookies", cookieFile.absolutePath)
        }
    }
    return this
}

fun saveYoutubeCookiesForYtDlp(context: Context) {
    val rawCookies = CookieManager.getInstance()
        .getCookie("https://www.youtube.com")
        .orEmpty()
    if (rawCookies.isBlank()) return

    val sb = StringBuilder().appendLine("# Netscape HTTP Cookie File")
    rawCookies.split(";").forEach { pair ->
        val idx = pair.indexOf('=')
if (idx > 0) {
val name = pair.substring(0, idx).trim()
val value = pair.substring(idx + 1).trim()
if (name.isNotEmpty()) {
sb.append(".youtube.com")
.append('\t').append("TRUE")
.append('\t').append('/')
.append('\t').append("TRUE")
.append('\t').append("2147483647")
.append('\t').append(name)
.append('\t').appendLine(value)
}
}
}
File(context.filesDir, "youtube_cookies.txt").writeText(sb.toString())
}

