package bg.norbekov.ochi

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/**
 * Самообновяване от GitHub (същият подход като Брошури мама): проверка на releases/latest,
 * сваляне на APK-то в кеша и пускане на системния инсталатор. Всяка грешка е тиха.
 */
object Updater {
    private const val UA = "norbekov-ochi-app"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ochi", Context.MODE_PRIVATE)

    fun currentName(): String = BuildConfig.VERSION_NAME
    fun currentCode(): Int = BuildConfig.VERSION_CODE

    fun pending(ctx: Context): UpdateInfo? =
        UpdateInfo.decode(prefs(ctx).getString("update_info", null))?.takeIf { it.isNewerThan(currentCode(), currentName()) }

    /** auto=true: най-много веднъж на ден, без грешки. Ръчната проверка хвърля грешка (за „няма връзка“). */
    fun check(ctx: Context, auto: Boolean): UpdateInfo? {
        val p = prefs(ctx)
        val today = LocalDate.now().toString()
        if (auto && p.getString("update_checked", null) == today) return pending(ctx)
        val info = try {
            fetchLatest()
        } catch (e: Exception) {
            if (auto) return pending(ctx) else throw e
        }
        p.edit().putString("update_checked", today).putString("update_info", info?.encode()).apply()
        return info?.takeIf { it.isNewerThan(currentCode(), currentName()) }
    }

    /** „По-късно“ за тази версия: не питаме отново днес. */
    fun snooze(ctx: Context, info: UpdateInfo) {
        prefs(ctx).edit().putString("snoozed", info.versionName + "|" + LocalDate.now()).apply()
    }

    fun isSnoozed(ctx: Context, info: UpdateInfo): Boolean =
        prefs(ctx).getString("snoozed", null) == info.versionName + "|" + LocalDate.now()

    private fun fetchLatest(): UpdateInfo? {
        val c = URL(BuildConfig.UPDATE_URL).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (c.responseCode != 200) throw IOException("GitHub върна ${c.responseCode}")
            return UpdateInfo.parse(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
        } finally {
            c.disconnect()
        }
    }

    fun isMetered(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun apkFile(ctx: Context) = File(File(ctx.cacheDir, "updates").apply { mkdirs() }, UpdateInfo.ASSET)

    /** Сваля APK-то в кеша; progress е 0..1 (или -1, ако размерът не е известен). */
    fun download(ctx: Context, info: UpdateInfo, progress: (Float) -> Unit): File {
        val out = apkFile(ctx)
        val tmp = File(out.parentFile, "part.tmp")
        var url = info.apkUrl
        var conn: HttpURLConnection? = null
        try {
            for (hop in 0 until 5) { // GitHub пренасочва към друг домейн - следваме ръчно
                val c = URL(url).openConnection() as HttpURLConnection
                c.instanceFollowRedirects = false
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                c.setRequestProperty("User-Agent", UA)
                val code = c.responseCode
                if (code in 300..399) {
                    url = URL(URL(url), c.getHeaderField("Location")).toString()
                    c.disconnect()
                    continue
                }
                if (code != 200) { c.disconnect(); throw IOException("Изтеглянето върна $code") }
                conn = c
                break
            }
            val c = conn ?: throw IOException("Твърде много пренасочвания")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: info.sizeBytes
            c.inputStream.use { inp ->
                tmp.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        progress(if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else -1f)
                    }
                }
            }
        } finally {
            conn?.disconnect()
        }
        verify(ctx, tmp)
        out.delete()
        if (!tmp.renameTo(out)) throw IOException("Не можах да запиша файла")
        return out
    }

    /** Файлът трябва да е същото приложение и по-нова версия. */
    private fun verify(ctx: Context, f: File) {
        val pi = ctx.packageManager.getPackageArchiveInfo(f.path, 0) ?: throw IOException("Файлът не е приложение")
        if (pi.packageName != ctx.packageName) throw IOException("Друго приложение")
        val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        if (code <= currentCode()) throw IOException("Не е по-нова версия")
    }

    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    fun unknownSourcesIntent(ctx: Context) =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))

    fun downloadedApk(ctx: Context): File? = apkFile(ctx).takeIf { it.exists() && it.length() > 0 }

    fun install(ctx: Context, f: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }
}
