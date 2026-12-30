package com.ldjx.accountmanager

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.util.Log
import android.widget.Toast
import com.norman.webviewup.lib.UpgradeCallback
import com.norman.webviewup.lib.WebViewUpgrade
import com.norman.webviewup.lib.source.UpgradeAssetSource
import com.norman.webviewup.lib.source.UpgradeFileSource
import java.io.File

/**
 * Fork-only (qq66711607): swap the in-app WebView kernel to the bundled
 * Google WebView 133 before any WebView is created.
 *
 * ContentProvider.onCreate runs before Application.onCreate and before
 * MainActivity, so this is the earliest in-process hook available without
 * touching the generated Tauri Android project.
 *
 * First launch copies the ~241MB kernel APK out of assets, which takes a
 * few seconds; the main WebView may bind the system (Huawei 114) kernel
 * during that first process. Force-stop and relaunch once after the
 * "kernel ready" toast; later cold starts hit the cached copy and the
 * replace is posted before MainActivity creates its WebView.
 */
class WebViewUpgradeInitProvider : ContentProvider() {

    @Volatile
    private var fallbackTried = false

    override fun onCreate(): Boolean {
        val ctx = context ?: return true
        try {
            WebViewUpgrade.addUpgradeCallback(object : UpgradeCallback {
                override fun onUpgradeProcess(percent: Float) {
                    Log.i(TAG, "webview kernel upgrade ${(percent * 100).toInt()}%")
                }

                override fun onUpgradeComplete() {
                    Log.i(
                        TAG,
                        "webview kernel ready: " +
                            "${WebViewUpgrade.getUpgradeWebViewPackageName()} " +
                            "${WebViewUpgrade.getUpgradeWebViewVersion()}"
                    )
                    Toast.makeText(
                        ctx,
                        "WebView 内核 133 已就绪，如刚首次安装请杀掉 App 重开一次",
                        Toast.LENGTH_LONG
                    ).show()
                }

                override fun onUpgradeError(throwable: Throwable) {
                    Log.e(TAG, "webview kernel upgrade failed", throwable)
                    // Fallback: asset may be stored compressed in some
                    // build variants, which breaks AssetManager.openFd.
                    // Copy it out via a plain stream and retry as file.
                    if (!fallbackTried) {
                        fallbackTried = true
                        Thread {
                            try {
                                val out = File(ctx.filesDir, ASSET_NAME)
                                if (!out.exists() || out.length() == 0L) {
                                    ctx.assets.open(ASSET_NAME).use { input ->
                                        out.outputStream().use { input.copyTo(it) }
                                    }
                                }
                                Log.i(TAG, "retrying webview kernel upgrade from file")
                                WebViewUpgrade.upgrade(UpgradeFileSource(ctx, out))
                            } catch (t: Throwable) {
                                Log.e(TAG, "webview kernel file fallback failed", t)
                            }
                        }.start()
                        return
                    }
                    Toast.makeText(
                        ctx,
                        "WebView 内核升级失败，将使用系统内核: ${throwable.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            })
            // Pinned asset: Google WebView 133.0.6943.138 arm32+64,
            // sha256 6e61b4190a9ee01945a10c4fd09b9623d3097eb304873eaed74d7bb65c16d43c
            // (verified in CI before packaging; never downloaded at runtime).
            // core:0.1.0 (Maven Central) only has the 3-arg
            // (Context, String, File) constructor; the 2-arg and
            // (Context, String, String) forms exist only on upstream HEAD.
            WebViewUpgrade.upgrade(
                UpgradeAssetSource(ctx, ASSET_NAME, File(ctx.filesDir, ASSET_NAME))
            )
        } catch (t: Throwable) {
            Log.e(TAG, "webview kernel upgrade init failed", t)
        }
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        private const val TAG = "DiehaoWebViewUpgrade"
        const val ASSET_NAME = "webview-133.0.6943.138-arm32_64.apk"
    }
}
