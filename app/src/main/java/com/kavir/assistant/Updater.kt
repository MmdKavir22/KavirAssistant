package com.kavir.assistant

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Checks the project's newest release and installs its APK. The repository is never shown in the UI. */
object Updater {
    private const val REPO = "MmdKavir22/KavirAssistant"

    data class Info(val code: Long, val name: String, val notes: String, val apkUrl: String)

    sealed class Check {
        data class Available(val info: Info) : Check()
        object UpToDate : Check()
        object NoRelease : Check()
        object NoNetwork : Check()
    }

    @Suppress("DEPRECATION")
    fun installedCode(ctx: Context): Long {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    }

    fun installedName(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""

    /** Blocking: call from a background thread. Remembers the result so the UI can show a hint. */
    fun check(ctx: Context): Check {
        val prefs = Prefs(ctx)
        try {
            val conn = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 15000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "KavirAssistant")
            val status = conn.responseCode
            if (status == 404) return Check.NoRelease
            if (status != 200) return Check.NoNetwork
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.optString("tag_name")
            val remote = tag.substringAfterLast('.').toLongOrNull() ?: return Check.NoRelease
            var apk = ""
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) {
                        apk = a.optString("browser_download_url")
                        break
                    }
                }
            }
            if (apk.isEmpty()) return Check.NoRelease
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name") == "changelog.json") {
                        Changelog.download(ctx, a.optString("browser_download_url"))
                    }
                }
            }
            prefs.lastUpdateCheck = System.currentTimeMillis()
            if (remote > installedCode(ctx)) {
                val info = Info(remote, tag.removePrefix("v"), json.optString("body"), apk)
                prefs.updateCode = info.code
                prefs.updateName = info.name
                return Check.Available(info)
            }
            prefs.updateCode = 0
            return Check.UpToDate
        } catch (e: Exception) {
            return Check.NoNetwork
        }
    }

    /** Blocking. Returns the downloaded APK or null. */
    fun download(ctx: Context, info: Info, onProgress: (Int) -> Unit): File? {
        return try {
            val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "updates")
            dir.mkdirs()
            val out = File(dir, "KavirAssistant.apk")
            out.delete()
            val conn = URL(info.apkUrl).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.setRequestProperty("User-Agent", "KavirAssistant")
            conn.connect()
            if (conn.responseCode != 200) return null
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                FileOutputStream(out).use { o ->
                    val b = ByteArray(32 * 1024)
                    var done = 0L
                    var last = -1
                    while (true) {
                        val n = input.read(b)
                        if (n < 0) break
                        o.write(b, 0, n)
                        done += n
                        if (total > 0) {
                            val p = (done * 100 / total).toInt()
                            if (p != last) {
                                last = p
                                onProgress(p)
                            }
                        }
                    }
                }
            }
            if (out.length() < 100_000) null else out
        } catch (e: Exception) {
            null
        }
    }

    /** Hands the APK to Android's installer; the system then asks the user to confirm. */
    fun install(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("update", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val intent = Intent(ctx, InstallReceiver::class.java).setAction(InstallReceiver.ACTION)
            val pending = PendingIntent.getBroadcast(ctx, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(pending.intentSender)
        }
    }
}
