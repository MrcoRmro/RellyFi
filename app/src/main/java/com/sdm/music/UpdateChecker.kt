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
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.TimeUnit

object UpdateChecker {

    private const val TAG = "UpdateChecker"
    private const val CHANNEL_ID = "rellyfi_updates"
    private const val NOTIF_ID = 2001
    private const val PREFS_NAME = "rellyfi_updater"
    const val EXTRA_TRIGGER_UPDATE = "rellyfi_extra_trigger_update"

    private val owner: String
        get() = BuildConfig.GITHUB_OWNER.ifBlank { "MrcoRmro" }
    private val repo: String
        get() = BuildConfig.GITHUB_REPO.ifBlank { "RellyFi" }

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private data class ApkAsset(val name: String, val url: String, val sizeBytes: Long)

    private data class ReleaseInfo(
        val version: String,
        val tagName: String,
        val releaseName: String,
        val notes: String,
        val apkName: String,
        val downloadUrl: String,
        val releasePageUrl: String
    )

    private data class SemVer(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val preRelease: String
    ) : Comparable<SemVer> {
        override fun compareTo(other: SemVer): Int {
            if (major != other.major) return major.compareTo(other.major)
            if (minor != other.minor) return minor.compareTo(other.minor)
            if (patch != other.patch) return patch.compareTo(other.patch)
            if (preRelease.isEmpty() && other.preRelease.isNotEmpty()) return 1
            if (preRelease.isNotEmpty() && other.preRelease.isEmpty()) return -1
            return preRelease.compareTo(other.preRelease, ignoreCase = true)
        }
    }

    fun getInstalledVersionName(context: Context): String {
        return try {
            val pInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            pInfo.versionName ?: BuildConfig.VERSION_NAME
        } catch (_: Exception) {
            BuildConfig.VERSION_NAME
        }
    }

    fun verificarActualizacion(
        activity: Activity,
        forzar: Boolean = false,
        activeTheme: ThemeColors? = null,
        showUpToDateToast: Boolean = false
    ) {
        Thread {
            try {
                val release = fetchLatestFromApi() ?: fetchLatestFromWebFallback()
                if (release == null) {
                    Log.w(TAG, "No se encontró release /latest o APK compatible en $owner/$repo")
                    if (showUpToDateToast) {
                        activity.runOnUiThread {
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                Toast.makeText(activity, "No se pudo consultar GitHub ahora", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    return@Thread
                }

                val localVer = getInstalledVersionName(activity)
                Log.d(TAG, "Local=$localVer | Remota=${release.version} (tag=${release.tagName}) | APK=${release.apkName} | URL=${release.downloadUrl}")

                if (!esVersionMayor(release.version, localVer)) {
                    Log.d(TAG, "La versión instalada ($localVer) ya está al día frente a ${release.version}")
                    if (showUpToDateToast) {
                        activity.runOnUiThread {
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                Toast.makeText(activity, "Ya tienes la última versión ($localVer)", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    return@Thread
                }

                val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val alreadyNotified = !forzar && prefs.getString("ultima_version_notificada", "") == release.version

                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread

                    if (!alreadyNotified) {
                        val sent = mostrarNotificacionSistema(activity, release)
                        if (sent) {
                            prefs.edit().putString("ultima_version_notificada", release.version).apply()
                        }
                    }

                    mostrarDialogoActualizacion(activity, release, activeTheme)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error comprobando actualización: ${e.message}")
            }
        }.start()
    }

    private fun fetchLatestFromApi(): ReleaseInfo? {
        val apiUrl = "https://api.github.com/repos/$owner/$repo/releases/latest"
        return try {
            val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "RellyFi-Android/${BuildConfig.VERSION_NAME}")
                connectTimeout = 7000
                readTimeout = 7000
            }
            val code = conn.responseCode
            if (code != 200) {
                Log.w(TAG, "GitHub /releases/latest devolvió HTTP $code; probando fallback web")
                conn.disconnect()
                return null
            }
            val jsonText = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val json = JSONObject(jsonText)
            val tagName = json.optString("tag_name", "").trim()
            val releaseTitle = json.optString("name", "").trim()
            val rawBody = json.optString("body", "").trim()
            val htmlUrl = json.optString("html_url", "https://github.com/$owner/$repo/releases/latest")

            val apkAssets = mutableListOf<ApkAsset>()
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "").trim()
                    val url = asset.optString("browser_download_url", "").trim()
                    val size = asset.optLong("size", 0L)
                    if (name.endsWith(".apk", ignoreCase = true) && url.isNotEmpty()) {
                        apkAssets.add(ApkAsset(name, url, size))
                    }
                }
            }

            val selectedApk = selectBestApkAsset(apkAssets) ?: return null
            val resolvedVersion = resolveReleaseVersion(tagName, releaseTitle, selectedApk.name)
            if (resolvedVersion.isBlank()) return null

            ReleaseInfo(
                version = resolvedVersion,
                tagName = tagName.ifBlank { "v$resolvedVersion" },
                releaseName = releaseTitle.ifBlank { "RellyFi v$resolvedVersion" },
                notes = cleanReleaseNotes(rawBody, resolvedVersion),
                apkName = selectedApk.name,
                downloadUrl = selectedApk.url,
                releasePageUrl = htmlUrl
            )
        } catch (e: Exception) {
            Log.w(TAG, "fetchLatestFromApi error: ${e.message}")
            null
        }
    }

    private fun fetchLatestFromWebFallback(): ReleaseInfo? {
        return try {
            val latestWeb = "https://github.com/$owner/$repo/releases/latest"
            val conn = (URL(latestWeb).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android) RellyFi")
                connectTimeout = 8000
                readTimeout = 8000
            }
            val code = conn.responseCode
            val finalUrl = conn.url?.toString().orEmpty()
            if (code !in 200..299) {
                conn.disconnect()
                return null
            }
            val html = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val tagFromUrl = finalUrl.substringAfter("/releases/tag/", "").substringBefore("?").substringBefore("#").trim()
            val pageTitle = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
                .find(html)?.groupValues?.get(1).orEmpty().trim()

            val expandedTag = tagFromUrl.ifBlank {
                extractRawVersionDigits(pageTitle)?.let { "v$it" }.orEmpty()
            }
            val apkAssets = mutableListOf<ApkAsset>()
            if (expandedTag.isNotBlank()) {
                val assetsUrl = "https://github.com/$owner/$repo/releases/expanded_assets/$expandedTag"
                val aConn = (URL(assetsUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Android) RellyFi")
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                if (aConn.responseCode in 200..299) {
                    val assetsHtml = aConn.inputStream.bufferedReader().use { it.readText() }
                    val matches = Regex("""href="(/[^"]+/releases/download/[^"]+\.apk)"""").findAll(assetsHtml)
                    for (m in matches) {
                        val relPath = m.groupValues[1]
                        val fileName = URLDecoder.decode(relPath.substringAfterLast("/"), "UTF-8")
                        apkAssets.add(ApkAsset(fileName, "https://github.com$relPath", 0L))
                    }
                }
                aConn.disconnect()
            }

            val selectedApk = selectBestApkAsset(apkAssets) ?: return null
            val resolvedVersion = resolveReleaseVersion(tagFromUrl, pageTitle, selectedApk.name)
            if (resolvedVersion.isBlank()) return null

            val bodyRaw = Regex("""(?s)<div class="markdown-body[^"]*">(.*?)</div>""").find(html)?.groupValues?.get(1).orEmpty()
            val parsedNotes = bodyRaw
                .replace(Regex("""<li[^>]*>"""), "\n• ")
                .replace(Regex("""<br\s*/?>|</p>|</li>""", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("""<[^>]+>"""), "")
                .trim()

            ReleaseInfo(
                version = resolvedVersion,
                tagName = expandedTag.ifBlank { "v$resolvedVersion" },
                releaseName = "RellyFi v$resolvedVersion",
                notes = cleanReleaseNotes(parsedNotes, resolvedVersion),
                apkName = selectedApk.name,
                downloadUrl = selectedApk.url,
                releasePageUrl = finalUrl.ifBlank { latestWeb }
            )
        } catch (e: Exception) {
            Log.w(TAG, "fetchLatestFromWebFallback error: ${e.message}")
            null
        }
    }

    /**
     * Selecciona el APK óptimo dentro del release:
     * 1) Si contiene "universal" en el nombre (tolerando espacios/puntos/guiones).
     * 2) Único archivo .apk disponible en el release.
     * 3) Coincidente con las ABIs del dispositivo (`arm64-v8a`, `armeabi-v7a`, etc.).
     */
    private fun selectBestApkAsset(candidates: List<ApkAsset>): ApkAsset? {
        if (candidates.isEmpty()) return null
        if (candidates.size == 1) return candidates.first()

        val universal = candidates.filter {
            it.name.lowercase(Locale.ROOT).contains("universal") ||
                it.url.lowercase(Locale.ROOT).contains("universal")
        }
        if (universal.isNotEmpty()) {
            return universal.maxWithOrNull(compareBy { parseSemVer(extractRawVersionDigits(it.name) ?: "0.0.0") })
        }

        val supportedAbis = Build.SUPPORTED_ABIS.map { it.lowercase(Locale.ROOT) }
        for (abi in supportedAbis) {
            val abiMatches = candidates.filter {
                it.name.lowercase(Locale.ROOT).contains(abi) ||
                    it.url.lowercase(Locale.ROOT).contains(abi)
            }
            if (abiMatches.isNotEmpty()) {
                return abiMatches.maxWithOrNull(compareBy { parseSemVer(extractRawVersionDigits(it.name) ?: "0.0.0") })
            }
        }

        return candidates.maxWithOrNull(compareBy { parseSemVer(extractRawVersionDigits(it.name) ?: "0.0.0") })
            ?: candidates.first()
    }

    private fun resolveReleaseVersion(tagName: String, releaseTitle: String, apkName: String): String {
        val candidates = listOfNotNull(
            extractRawVersionDigits(tagName),
            extractRawVersionDigits(releaseTitle),
            extractRawVersionDigits(apkName)
        )
        return candidates.maxWithOrNull(compareBy { parseSemVer(it) }) ?: ""
    }

    private fun extractRawVersionDigits(text: String): String? {
        val decoded = try { URLDecoder.decode(text, "UTF-8") } catch (_: Exception) { text }
        val match = Regex("""[vV]?(\d+(?:\.\d+){1,3}(?:-[0-9A-Za-z.]+)?)""").find(decoded) ?: return null
        return match.groupValues[1]
    }

    private fun parseSemVer(raw: String): SemVer {
        val clean = raw.trim().removePrefix("v").removePrefix("V")
        val core = clean.substringBefore("-").substringBefore("+")
        val pre = if (clean.contains("-")) clean.substringAfter("-").substringBefore("+") else ""
        val parts = core.split(".")
        return SemVer(
            major = parts.getOrNull(0)?.filter(Char::isDigit)?.toIntOrNull() ?: 0,
            minor = parts.getOrNull(1)?.filter(Char::isDigit)?.toIntOrNull() ?: 0,
            patch = parts.getOrNull(2)?.filter(Char::isDigit)?.toIntOrNull() ?: 0,
            preRelease = pre
        )
    }

    fun esVersionMayor(remota: String, local: String): Boolean {
        val cleanRemote = extractRawVersionDigits(remota) ?: remota
        val cleanLocal = extractRawVersionDigits(local) ?: local
        return parseSemVer(cleanRemote) > parseSemVer(cleanLocal)
    }

    private fun cleanReleaseNotes(rawBody: String, version: String): String {
        if (rawBody.isBlank()) {
            return "Nueva versión v$version disponible para descargar e instalar."
        }
        val cleaned = rawBody
            .replace("\r\n", "\n")
            .lineSequence()
            .map { line ->
                val trimmed = line.trim()
                when {
                    trimmed.startsWith("- ") -> "• ${trimmed.drop(2).trim()}"
                    trimmed.startsWith("* ") -> "• ${trimmed.drop(2).trim()}"
                    trimmed.startsWith("#") -> trimmed.trimStart('#').trim()
                    else -> trimmed
                }
            }
            .filter { it.isNotBlank() }
            .joinToString("\n")
            .replace("**", "")
            .replace("__", "")
            .replace("`", "")
            .trim()
        return cleaned.ifBlank { "Nueva versión v$version disponible para descargar e instalar." }
    }

    private fun mostrarNotificacionSistema(context: Context, release: ReleaseInfo): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "POST_NOTIFICATIONS aún no concedido")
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

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_TRIGGER_UPDATE, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIF_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }

        val shortSummary = release.notes.lineSequence().take(3).joinToString(" · ")
        val notification = builder
            .setSmallIcon(R.drawable.ic_m3_download)
            .setContentTitle("RellyFi v${release.version} disponible")
            .setContentText(shortSummary.ifBlank { "Toca para actualizar" })
            .setStyle(Notification.BigTextStyle().bigText(release.notes))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        manager.notify(NOTIF_ID, notification)
        return true
    }

    private fun mostrarDialogoActualizacion(
        activity: Activity,
        release: ReleaseInfo,
        theme: ThemeColors?
    ) {
        val t = theme ?: THEMES["Blanco con rojo"]!!
        val dp: (Int) -> Int = { value -> (value * activity.resources.displayMetrics.density).toInt() }

        showM3ExpressiveDialog(
            activity = activity,
            t = t,
            dp = dp,
            title = "Nueva actualización v${release.version}",
            message = release.notes.take(1200),
            positiveText = "Descargar e instalar",
            onPositive = { dlg ->
                dlg.dismiss()
                startDirectDownloadAndInstall(activity, release, t, dp)
            },
            neutralText = "GitHub",
            onNeutral = { dlg ->
                dlg.dismiss()
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.releasePageUrl)))
                } catch (_: Exception) {}
            },
            negativeText = "Más tarde"
        )
    }

    private fun startDirectDownloadAndInstall(
        activity: Activity,
        release: ReleaseInfo,
        t: ThemeColors,
        dp: (Int) -> Int
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            showM3ExpressiveDialog(
                activity = activity,
                t = t,
                dp = dp,
                title = "Permiso requerido",
                message = "Activa \"Instalar apps desconocidas\" para RellyFi y vuelve a tocar Descargar e instalar.",
                positiveText = "Abrir ajustes",
                onPositive = { dlg ->
                    dlg.dismiss()
                    try {
                        val settingsIntent = Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${activity.packageName}")
                        )
                        activity.startActivity(settingsIntent)
                    } catch (_: Exception) {
                        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.downloadUrl)))
                    }
                },
                negativeText = "Cancelar"
            )
            return
        }

        val (progressDlg, msgTv) = showM3ExpressiveProgressDialog(
            activity = activity,
            t = t,
            dp = dp,
            title = "Descargando RellyFi v${release.version}",
            initialMessage = "Conectando con GitHub Releases..."
        )

        Thread {
            var tmpFile: File? = null
            try {
                val updatesDir = File(activity.cacheDir, "updates").apply { mkdirs() }
                // Limpiar APKs viejos para ahorrar espacio
                updatesDir.listFiles()?.forEach { old ->
                    if (old.isFile && (System.currentTimeMillis() - old.lastModified()) > 10 * 60_000L) {
                        old.delete()
                    }
                }
                val targetFile = File(updatesDir, "RellyFi-v${release.version}.apk")
                tmpFile = File(updatesDir, "RellyFi-v${release.version}.apk.tmp")
                if (tmpFile.exists()) tmpFile.delete()

                val req = Request.Builder()
                    .url(release.downloadUrl)
                    .header("User-Agent", "RellyFi-Android/${BuildConfig.VERSION_NAME}")
                    .build()

                downloadClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IllegalStateException("Respuesta vacía")
                    val totalBytes = body.contentLength()
                    val buf = ByteArray(64 * 1024)
                    var downloaded = 0L
                    var lastUiMs = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                output.write(buf, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastUiMs >= 160L) {
                                    lastUiMs = now
                                    val mbDone = downloaded / (1024.0 * 1024.0)
                                    val line = if (totalBytes > 0) {
                                        val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                        val mbTotal = totalBytes / (1024.0 * 1024.0)
                                        String.format(Locale.US, "Descargando... %d%% (%.1f / %.1f MB)", pct, mbDone, mbTotal)
                                    } else {
                                        String.format(Locale.US, "Descargando... %.1f MB", mbDone)
                                    }
                                    activity.runOnUiThread {
                                        if (!activity.isFinishing && !activity.isDestroyed) {
                                            msgTv.text = line
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (!tmpFile.exists() || tmpFile.length() < 1_000_000L) {
                    throw IllegalStateException("Archivo descargado incompleto")
                }
                if (targetFile.exists()) targetFile.delete()
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }

                @Suppress("DEPRECATION")
                val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    activity.packageManager.getPackageArchiveInfo(
                        targetFile.absolutePath,
                        PackageManager.PackageInfoFlags.of(0)
                    )
                } else {
                    activity.packageManager.getPackageArchiveInfo(targetFile.absolutePath, 0)
                }
                if (pkgInfo == null) {
                    throw IllegalStateException("El paquete descargado no es un APK válido")
                }

                val contentUri = FileProvider.getUriForFile(
                    activity,
                    "${activity.packageName}.fileprovider",
                    targetFile
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(contentUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }

                activity.runOnUiThread {
                    try { progressDlg.dismiss() } catch (_: Exception) {}
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        try {
                            activity.startActivity(installIntent)
                        } catch (e: Exception) {
                            Toast.makeText(activity, "Abriendo descarga en navegador...", Toast.LENGTH_SHORT).show()
                            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.downloadUrl)))
                        }
                    }
                }
            } catch (e: Exception) {
                try { tmpFile?.delete() } catch (_: Exception) {}
                Log.e(TAG, "Error descargando APK: ${e.message}")
                activity.runOnUiThread {
                    try { progressDlg.dismiss() } catch (_: Exception) {}
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        showM3ExpressiveDialog(
                            activity = activity,
                            t = t,
                            dp = dp,
                            title = "No se pudo descargar",
                            message = "Ocurrió un error al descargar la actualización (${e.message ?: "red"}).",
                            positiveText = "Abrir navegador",
                            onPositive = { dlg ->
                                dlg.dismiss()
                                try {
                                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.downloadUrl)))
                                } catch (_: Exception) {}
                            },
                            negativeText = "Cerrar"
                        )
                    }
                }
            }
        }.start()
    }
}
