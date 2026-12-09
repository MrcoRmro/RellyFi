package com.sdm.music

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

object UpdateChecker {

    private const val TAG = "UpdateChecker"
    private const val GITHUB_USER = "MrcoRmro"
    private const val REPO_NAME = "RellyFi"
    private const val RELEASE_TAG = "MAIN"
    private const val CHANNEL_ID = "rellyfi_updates"
    private const val PREFS_NAME = "rellyfi_updater"

    private data class ReleaseInfo(
        val version: String,
        val notes: String,
        val downloadUrl: String
    )

    fun verificarActualizacion(activity: Activity, forzar: Boolean = false) {
        Thread {
            try {
                val release = fetchFromApi() ?: fetchFromWebFallback()
                if (release == null) {
                    Log.w(TAG, "No se encontró el release $RELEASE_TAG o ningún APK dentro")
                    return@Thread
                }

                val versionLocal = obtenerVersionInstalada(activity)
                Log.d(TAG, "Local=$versionLocal | Remota=${release.version} | URL=${release.downloadUrl}")
                if (release.version.isEmpty() || !esVersionMayor(release.version, versionLocal)) {
                    Log.d(TAG, "La versión instalada ya está al día")
                    return@Thread
                }

                val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val yaNotificada = !forzar && prefs.getString("ultima_version_notificada", "") == release.version

                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread

                    if (!yaNotificada) {
                        val enviada = mostrarNotificacionSistema(activity, release.version, release.downloadUrl)
                        if (enviada) {
                            prefs.edit().putString("ultima_version_notificada", release.version).apply()
                        }
                    }

                    mostrarDialogoActualizacion(activity, release.version, release.notes, release.downloadUrl)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error comprobando actualización: ${e.message}")
            }
        }.start()
    }

    private fun extractVersionFromText(text: String): String {
        val decoded = try { URLDecoder.decode(text, "UTF-8") } catch (_: Exception) { text }
        val match = Regex("[vV]?([0-9]+(?:[.][0-9]+)+)").find(decoded) ?: return ""
        return "V" + match.groupValues[1]
    }

    private fun pickBestApk(candidates: List<Pair<String, String>>, fallbackTitle: String): Pair<String, String>? {
        if (candidates.isEmpty()) return null
        var bestVersion = ""
        var bestUrl = ""
        for ((name, url) in candidates) {
            val ver = extractVersionFromText(name).ifEmpty { extractVersionFromText(fallbackTitle) }
            if (bestUrl.isEmpty() || (ver.isNotEmpty() && (bestVersion.isEmpty() || esVersionMayor(ver, bestVersion)))) {
                bestVersion = ver
                bestUrl = url
            }
        }
        return if (bestVersion.isNotEmpty() && bestUrl.isNotEmpty()) Pair(bestVersion, bestUrl) else null
    }

    private fun fetchFromApi(): ReleaseInfo? {
        return try {
            val apiUrl = "https://api.github.com/repos/$GITHUB_USER/$REPO_NAME/releases/tags/$RELEASE_TAG"
            val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "RellyFi-Android")
                connectTimeout = 6000
                readTimeout = 6000
            }
            val code = conn.responseCode
            if (code != 200) {
                Log.w(TAG, "GitHub API devolvió HTTP $code; usando fallback web")
                conn.disconnect()
                return null
            }
            val jsonText = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val json = JSONObject(jsonText)
            val title = json.optString("name", "")
            val notas = json.optString("body", "Hay una nueva versión disponible.")
            val apkList = mutableListOf<Pair<String, String>>()
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.optString("name", "")
                    val url = asset.optString("browser_download_url", "")
                    if (name.endsWith(".apk", ignoreCase = true) && url.isNotEmpty()) {
                        apkList.add(Pair(name, url))
                    }
                }
            }
            val best = pickBestApk(apkList, title) ?: return null
            ReleaseInfo(best.first, notas, best.second)
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchFromWebFallback(): ReleaseInfo? {
        return try {
            val tagWeb = "https://github.com/$GITHUB_USER/$REPO_NAME/releases/tag/$RELEASE_TAG"
            val conn = (URL(tagWeb).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android) RellyFi")
                connectTimeout = 7000
                readTimeout = 7000
            }
            val code = conn.responseCode
            if (code != 200) {
                conn.disconnect()
                return null
            }
            val html = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val titleMatch = Regex("<title>(.*?)</title>").find(html)
            val pageTitle = titleMatch?.groupValues?.get(1).orEmpty()

            val assetsUrl = "https://github.com/$GITHUB_USER/$REPO_NAME/releases/expanded_assets/$RELEASE_TAG"
            val aConn = (URL(assetsUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android) RellyFi")
                connectTimeout = 7000
                readTimeout = 7000
            }
            val apkList = mutableListOf<Pair<String, String>>()
            if (aConn.responseCode == 200) {
                val assetsHtml = aConn.inputStream.bufferedReader().use { it.readText() }
                val matches = Regex("href=\"(/[^\"/]+/releases/download/[^\"]+[.]apk)\"").findAll(assetsHtml)
                for (m in matches) {
                    val relPath = m.groupValues[1]
                    val fileName = relPath.substringAfterLast("/")
                    apkList.add(Pair(fileName, "https://github.com$relPath"))
                }
            }
            aConn.disconnect()

            val best = pickBestApk(apkList, pageTitle) ?: return null

            val bodyMatch = Regex("(?s)<div class=\"markdown-body[^\"]*\">(.*?)</div>").find(html)
            val parsedNotes = bodyMatch?.groupValues?.get(1)
                ?.replace(Regex("<[^>]+>"), " ")
                ?.replace(Regex("[ \n\r\t]+"), " ")
                ?.trim()
                .orEmpty()
                .ifEmpty { "Nueva versión ${best.first} disponible para descargar." }

            ReleaseInfo(best.first, parsedNotes, best.second)
        } catch (_: Exception) {
            null
        }
    }

    private fun obtenerVersionInstalada(context: Context): String {
        return try {
            val pInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            pInfo.versionName ?: "0.0"
        } catch (_: Exception) {
            "0.0"
        }
    }

    private fun esVersionMayor(remota: String, local: String): Boolean {
        val r = remota.trim().removePrefix("v").removePrefix("V").substringBefore("-")
            .split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val l = local.trim().removePrefix("v").removePrefix("V").substringBefore("-")
            .split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }

        val maxLen = maxOf(r.size, l.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }

    private fun mostrarNotificacionSistema(context: Context, version: String, url: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "POST_NOTIFICATIONS aún no concedido; se reintentará en el próximo inicio")
            return false
        }

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Actualizaciones de RellyFi",
                NotificationManager.IMPORTANCE_HIGH
            )
            manager.createNotificationChannel(channel)
        }

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        val pendingIntent = PendingIntent.getActivity(
            context,
            2001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }

        val notification = builder
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("RellyFi $version disponible")
            .setContentText("Toca para descargar la nueva versión")
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        manager.notify(2001, notification)
        return true
    }

    private fun mostrarDialogoActualizacion(activity: Activity, version: String, notas: String, url: String) {
        AlertDialog.Builder(activity)
            .setTitle("Nueva versión disponible ($version)")
            .setMessage(notas.take(600))
            .setPositiveButton("Descargar") { _, _ ->
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
            .setNegativeButton("Más tarde", null)
            .show()
    }
}
