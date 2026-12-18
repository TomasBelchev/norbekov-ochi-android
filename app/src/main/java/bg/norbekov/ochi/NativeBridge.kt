package bg.norbekov.ochi

import android.webkit.JavascriptInterface
import org.json.JSONArray

/**
 * window.NativeApp в уеб приложението. Методите се викат от нишката на WebView,
 * затова всичко с екрана минава през runOnUiThread в MainActivity.
 */
class NativeBridge(private val act: MainActivity) {

    @JavascriptInterface
    fun version(): String = Updater.currentName()

    /** Шаблон като navigator.vibrate: [вибрация, пауза, вибрация, ...] в милисекунди. */
    @JavascriptInterface
    fun vibrate(patternJson: String) {
        val ms = try {
            val a = JSONArray(patternJson)
            LongArray(a.length()) { a.optLong(it).coerceIn(0, 5000) }
        } catch (_: Exception) {
            return
        }
        if (ms.isEmpty() || ms.size > 40) return
        act.runOnUiThread { act.vibrate(ms) }
    }

    @JavascriptInterface
    fun keepScreenOn(on: Boolean) {
        act.runOnUiThread { act.setKeepScreenOn(on) }
    }

    @JavascriptInterface
    fun saveFile(name: String, content: String) {
        if (content.length > 5_000_000) return
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifEmpty { "norbekov.json" }
        act.runOnUiThread { act.saveFile(safe, content) }
    }

    @JavascriptInterface
    fun checkUpdate() {
        act.runOnUiThread { act.checkForUpdate(manual = true) }
    }
}
