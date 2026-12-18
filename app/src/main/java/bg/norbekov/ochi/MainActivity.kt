package bg.norbekov.ochi

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {

    private lateinit var web: WebView
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingExport: String? = null
    private var pendingInstall: UpdateInfo? = null
    private var updateDialogOpen = false

    // Експорт: системният прозорец „Запази като“ (Изтегляния, Drive и т.н.)
    private val createDoc = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = pendingExport
        pendingExport = null
        if (uri == null || text == null) return@registerForActivityResult
        try {
            contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            toast("Прогресът е запазен")
        } catch (_: Exception) {
            toast("Не успях да запазя файла")
        }
    }

    // Импорт: избор на файл за <input type="file">
    private val openDoc = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        fileCallback?.onReceiveValue(if (uri != null) arrayOf(uri) else null)
        fileCallback = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(BG) }
        if (BuildConfig.WEB_DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        web = WebView(this).apply { setBackgroundColor(BG) }
        root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)

        // Android 15 рисува под лентите - отместваме съдържанието с размера им
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsetsCompat.CONSUMED
        }

        // Вградените файлове се отварят от постоянен https адрес - така localStorage (прогресът) остава при обновяване
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
            builtInZoomControls = false
            textZoom = 100
        }
        web.addJavascriptInterface(NativeBridge(this), "NativeApp")
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                if (u.host == WebViewAssetLoader.DEFAULT_DOMAIN) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (_: Exception) {}
                return true
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams,
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return try {
                    openDoc.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"))
                    true
                } catch (_: Exception) {
                    fileCallback = null
                    false
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                web.evaluateJavascript("(window.appBack && window.appBack()) === true") { r ->
                    if (r != "true") finish()
                }
            }
        })

        if (savedInstanceState != null) web.restoreState(savedInstanceState)
        else web.loadUrl(START_URL)

        checkForUpdate(manual = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onPause() {
        // спира текущата сесия, както при излизане от браузъра
        web.evaluateJavascript("window.appPause && window.appPause()", null)
        setKeepScreenOn(false)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        // връщане от екрана „Инсталиране на неизвестни приложения“
        val info = pendingInstall
        if (info != null && Updater.canInstall(this)) {
            pendingInstall = null
            startDownload(info)
        }
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    // ---------- извиквани от NativeBridge (на основната нишка) ----------

    fun setKeepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    fun vibrate(pattern: LongArray) {
        val v: Vibrator = if (android.os.Build.VERSION.SDK_INT >= 31)
            getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") getSystemService(Vibrator::class.java)
        if (!v.hasVibrator()) return
        // navigator.vibrate започва с вибрация, createWaveform - с пауза
        val timings = LongArray(pattern.size + 1).also { System.arraycopy(pattern, 0, it, 1, pattern.size) }
        val effect = VibrationEffect.createWaveform(timings, -1)
        // като медия, а не „докосване“: иначе изключената вибрация при докосване я заглушава
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            v.vibrate(effect, android.os.VibrationAttributes.createForUsage(android.os.VibrationAttributes.USAGE_MEDIA))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(effect, android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).build())
        }
    }

    fun saveFile(name: String, content: String) {
        pendingExport = content
        try {
            createDoc.launch(name)
        } catch (_: Exception) {
            pendingExport = null
            toast("Не успях да отворя запазването")
        }
    }

    // ---------- самообновяване ----------

    fun checkForUpdate(manual: Boolean) {
        if (manual) toast("Проверявам…")
        thread {
            val result = try {
                Result.success(Updater.check(this, auto = !manual))
            } catch (e: Exception) {
                Result.failure(e)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val info = result.getOrNull()
                when {
                    result.isFailure -> if (manual) toast("Няма връзка с интернет. Опитайте пак по-късно.")
                    info == null -> if (manual) toast("Имате последната версия (${Updater.currentName()})")
                    !manual && Updater.isSnoozed(this, info) -> Unit
                    else -> askToUpdate(info)
                }
            }
        }
    }

    private fun askToUpdate(info: UpdateInfo) {
        if (updateDialogOpen) return
        updateDialogOpen = true
        AlertDialog.Builder(this)
            .setTitle("Има нова версия ${info.versionName}")
            .setMessage("Обнови?\n\nПрогресът ти се запазва.")
            .setPositiveButton("Да") { _, _ -> confirmNetworkThenDownload(info) }
            .setNegativeButton("По-късно") { _, _ -> Updater.snooze(this, info) }
            .setOnDismissListener { updateDialogOpen = false }
            .show()
    }

    private fun confirmNetworkThenDownload(info: UpdateInfo) {
        if (!Updater.isMetered(this)) return ensureInstallAllowed(info)
        val mb = if (info.sizeBytes > 0) String.format("%.1f", info.sizeBytes / 1_048_576.0) else "около 2"
        AlertDialog.Builder(this)
            .setTitle("Мобилни данни")
            .setMessage("Не сте на Wi-Fi. Ще се свалят $mb MB. Продължи?")
            .setPositiveButton("Да") { _, _ -> ensureInstallAllowed(info) }
            .setNegativeButton("По-късно", null)
            .show()
    }

    private fun ensureInstallAllowed(info: UpdateInfo) {
        if (Updater.canInstall(this)) return startDownload(info)
        AlertDialog.Builder(this)
            .setTitle("Нужно е разрешение")
            .setMessage("За да се обнови, Android иска разрешение „Инсталиране на неизвестни приложения“ за Норбеков Очи. Включете го на следващия екран и натиснете Назад.")
            .setPositiveButton("Добре") { _, _ ->
                pendingInstall = info
                try { startActivity(Updater.unknownSourcesIntent(this)) } catch (_: Exception) { pendingInstall = null }
            }
            .setNegativeButton("Отказ", null)
            .show()
    }

    private fun startDownload(info: UpdateInfo) {
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; isIndeterminate = true }
        val label = TextView(this).apply { text = "Свалям…"; textSize = 16f; setTextColor(Color.WHITE) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(64, 40, 64, 16)
            gravity = Gravity.CENTER_HORIZONTAL
            addView(label); addView(bar)
        }
        val dlg = AlertDialog.Builder(this).setTitle("Нова версия ${info.versionName}").setView(box).setCancelable(false).show()
        thread {
            val res = try {
                Result.success(Updater.download(this, info) { p ->
                    runOnUiThread {
                        if (p >= 0) { bar.isIndeterminate = false; bar.progress = (p * 100).toInt(); label.text = "Свалям… ${(p * 100).toInt()}%" }
                    }
                })
            } catch (e: Exception) {
                Result.failure(e)
            }
            runOnUiThread {
                try { dlg.dismiss() } catch (_: Exception) {}
                val f = res.getOrNull()
                if (f == null) toast("Свалянето не успя. Опитайте пак по-късно.")
                else try { Updater.install(this, f) } catch (_: Exception) { toast("Не успях да пусна инсталацията") }
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private val BG = Color.parseColor("#0B0F14")
        private const val START_URL = "https://${WebViewAssetLoader.DEFAULT_DOMAIN}/assets/www/index.html"
    }
}
