package com.magicvoice.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var web: WebView
    private val prefs by lazy { getSharedPreferences("magic_voice", Context.MODE_PRIVATE) }
    private val permReq = 1201

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        setContentView(web)

        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = true
        s.mediaPlaybackRequiresUserGesture = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        s.userAgentString = s.userAgentString + " MagicVoiceAndroid/1.0"

        web.webViewClient = WebViewClient()
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(Bridge(), "MagicBridge")

        val deepToken = intent?.getStringExtra("token")
        val deepAddr = intent?.getStringExtra("addr")
        if (!deepToken.isNullOrBlank() && !deepAddr.isNullOrBlank()) {
            prefs.edit().putString("addr", deepAddr).putString("token", deepToken).apply()
        }
        loadServer()

        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT < 33) needed.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), permReq)
        }
    }

    private fun serverUrl(): String {
        val addr = (prefs.getString("addr", "") ?: "").trimEnd('/')
        val token = prefs.getString("token", "") ?: ""
        return if (addr.isEmpty()) {
            "file:///android_asset/offline.html"
        } else {
            "$addr/?token=$token"
        }
    }

    private fun loadServer() {
        web.loadUrl(serverUrl())
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    private fun download(url: String, filename: String): File? {
        val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "魔法声音")
        if (!dir.exists()) dir.mkdirs()
        val safe = filename.replace(Regex("[^A-Za-z0-9_.\\u4e00-\\u9fa5-]"), "_")
        val out = File(dir, safe)
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 120000
        conn.inputStream.use { input ->
            FileOutputStream(out).use { it.write(input.readBytes()) }
        }
        return out.takeIf { it.length() > 1000 }
    }

    private fun notifyUi(text: String) {
        runOnUiThread { Toast.makeText(this, text, Toast.LENGTH_SHORT).show() }
    }

    inner class Bridge {
        @JavascriptInterface
        fun getServer(): String {
            val o = JSONObject()
            o.put("addr", prefs.getString("addr", "") ?: "")
            o.put("token", prefs.getString("token", "") ?: "")
            return o.toString()
        }

        @JavascriptInterface
        fun setServer(addr: String, token: String) {
            prefs.edit().putString("addr", addr.trimEnd('/')).putString("token", token.trim()).apply()
            runOnUiThread { loadServer() }
        }

        @JavascriptInterface
        fun shareAudio(url: String, filename: String) {
            try {
                val file = download(url, filename) ?: throw Exception("下载失败")
                val uri = FileProvider.getUriForFile(
                    this@MainActivity,
                    "${packageName}.fileprovider",
                    file
                )
                runOnUiThread {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "audio/wav"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "魔法声音 · 合成语音")
                        putExtra(Intent.EXTRA_TEXT, "本语音由魔法声音生成，为合成语音。")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(intent, "发送到微信 / QQ"))
                }
            } catch (e: Exception) {
                notifyUi("分享失败：${e.message}")
            }
        }

        @JavascriptInterface
        fun saveAudio(url: String, filename: String) {
            try {
                val file = download(url, filename) ?: throw Exception("下载失败")
                val safe = file.name
                if (Build.VERSION.SDK_INT >= 29) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, safe)
                        put(MediaStore.Downloads.MIME_TYPE, "audio/wav")
                        put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/魔法声音")
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        contentResolver.openOutputStream(uri)?.use { it.write(file.readBytes()) }
                    }
                } else {
                    val pub = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        "魔法声音"
                    )
                    if (!pub.exists()) pub.mkdirs()
                    file.copyTo(File(pub, safe), overwrite = true)
                }
                notifyUi("已保存到手机 Download/魔法声音/（带合成标识）")
            } catch (e: Exception) {
                notifyUi("保存失败：${e.message}")
            }
        }

        @JavascriptInterface
        fun copyText(text: String) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("魔法声音", text))
            notifyUi("已复制到剪贴板")
        }
    }
}
