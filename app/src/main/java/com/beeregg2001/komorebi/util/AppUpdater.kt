package com.beeregg2001.komorebi.util

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.IntentSender
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.beeregg2001.komorebi.data.SettingsRepository
import com.beeregg2001.komorebi.data.recshelf.updateEndpoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton

sealed class UpdateState {
    object Idle : UpdateState()
    object Checking : UpdateState()
    /** RecShelf の URL が未設定なので、確認していない */
    object NotConfigured : UpdateState()
    data class UpdateAvailable(
        val versionName: String,
        val releaseNotes: String,
        val apkUrl: String
    ) : UpdateState()

    data class Downloading(val progressPercentage: Int) : UpdateState()
    object ReadyToInstall : UpdateState()
    data class Error(val message: String) : UpdateState()
}

@Singleton
class AppUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository
) {
    private val _updateState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val updateState: StateFlow<UpdateState> = _updateState.asStateFlow()

    private val client = OkHttpClient()

    // ★ 修正: 引数に receiveBetaUpdates フラグを追加し、デフォルトは false (Stable) とする
    suspend fun checkForUpdates(receiveBetaUpdates: Boolean = false) = withContext(Dispatchers.IO) {
        // 更新は、設定した RecShelf からだけ受け取る
        val versionJsonUrl = updateEndpoint(settings.recShelfReportUrl.first())
        if (versionJsonUrl == null) {
            _updateState.value = UpdateState.NotConfigured
            return@withContext
        }
        _updateState.value = UpdateState.Checking
        try {
            val request = Request.Builder().url(versionJsonUrl).build()
            val response = client.newCall(request).execute()

            if (response.isSuccessful) {
                val jsonString = response.body?.string() ?: return@withContext
                val rootJson = JSONObject(jsonString)

                // ★ 修正: ベータ版の受信が有効で、かつJSON内に "beta" オブジェクトが定義されていればそちらをパースする
                val targetJson = if (receiveBetaUpdates && rootJson.has("beta")) {
                    rootJson.getJSONObject("beta")
                } else {
                    rootJson
                }

                val latestVersionCode = targetJson.getInt("versionCode")
                val latestVersionName = targetJson.getString("versionName")
                val releaseNotes = targetJson.getString("releaseNotes")
                // 相対パスは、version.json の場所を基準にする
                val apkUrl = versionJsonUrl.toHttpUrl()
                    .resolve(targetJson.getString("apkUrl"))?.toString()
                    ?: throw IllegalArgumentException("apkUrl が不正です")

                val currentVersionCode = getCurrentVersionCode()

                if (latestVersionCode > currentVersionCode) {
                    _updateState.value =
                        UpdateState.UpdateAvailable(latestVersionName, releaseNotes, apkUrl)
                } else {
                    _updateState.value = UpdateState.Idle
                }
            } else {
                _updateState.value = UpdateState.Error("アップデート情報の取得に失敗しました")
            }
        } catch (e: Exception) {
            Log.e("AppUpdater", "Update check failed", e)
            _updateState.value = UpdateState.Error("ネットワークエラーが発生しました")
        }
    }

    suspend fun downloadAndInstallUpdate(apkUrl: String) = withContext(Dispatchers.IO) {
        try {
            _updateState.value = UpdateState.Downloading(0)

            val request = Request.Builder().url(apkUrl).build()
            val response = client.newCall(request).execute()

            if (!response.isSuccessful) throw Exception("APKのダウンロードに失敗しました")

            val body = response.body ?: throw Exception("レスポンスが空です")
            val contentLength = body.contentLength()

            // 以前の方式(インストール画面にファイルを渡す)で残った APK を片付ける
            context.externalCacheDir?.let { File(it, "update.apk").delete() }

            body.byteStream().use { input ->
                installFromStream(input, contentLength)
            }
        } catch (e: Exception) {
            Log.e("AppUpdater", "Download failed", e)
            _updateState.value =
                UpdateState.Error("ダウンロード中にエラーが発生しました: ${e.localizedMessage}")
        }
    }

    /**
     * APK を、ダウンロードしながら Android のインストールのセッションに書き込み、確定する。
     *
     * ファイルをインストール画面に渡す方式(ACTION_VIEW)では、画面側が APK 全体をコピーする。
     * APK が大きいため、TV では応答なし(ANR)と判定され、確認画面が出た直後に OS に強制終了されていた。
     * 先に書き込みを終えておけば、インストール画面は確認を出すだけで済む。
     */
    private fun installFromStream(input: InputStream, contentLength: Long) {
        val installer = context.packageManager.packageInstaller
        // 途中で終わった前回のセッションを片付ける(書きかけの APK が残るため)
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }

        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        if (contentLength > 0) params.setSize(contentLength)

        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite("update.apk", 0, contentLength).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var bytesCopied = 0L
                    var lastProgress = 0
                    var bytes = input.read(buffer)
                    while (bytes >= 0) {
                        output.write(buffer, 0, bytes)
                        bytesCopied += bytes
                        // 1%刻みでFlowを更新する（UIの描画負荷軽減のため）
                        if (contentLength > 0) {
                            val progress = ((bytesCopied * 100) / contentLength).toInt()
                            if (progress > lastProgress) {
                                _updateState.value = UpdateState.Downloading(progress)
                                lastProgress = progress
                            }
                        }
                        bytes = input.read(buffer)
                    }
                    session.fsync(output)
                }

                _updateState.value = UpdateState.ReadyToInstall
                registerInstallReceiver()
                session.commit(installStatusSender(sessionId))
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
    }

    private val installStatusAction = "${context.packageName}.INSTALL_STATUS"
    private var isInstallReceiverRegistered = false

    /** インストールの経過を受け取る。確認が必要なら、確認画面を開く */
    private val installReceiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context, intent: Intent) {
            when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> openConfirmation(intent)
                // 確認画面で取り消したときは、エラーにしない
                PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED ->
                    _updateState.value = UpdateState.Idle

                else -> {
                    val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                    Log.e("AppUpdater", "Install failed: status=$status message=$message")
                    _updateState.value =
                        UpdateState.Error("インストールに失敗しました: ${message ?: "status=$status"}")
                }
            }
        }
    }

    private fun openConfirmation(statusIntent: Intent) {
        try {
            val confirmation = IntentCompat.getParcelableExtra(
                statusIntent, Intent.EXTRA_INTENT, Intent::class.java
            ) ?: throw IllegalStateException("確認画面の情報がありません")
            context.startActivity(confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

            // 確認画面を開いたら状態をIdleに戻す
            _updateState.value = UpdateState.Idle
        } catch (e: Exception) {
            Log.e("AppUpdater", "Install confirmation failed", e)
            _updateState.value = UpdateState.Error("インストーラーの起動に失敗しました")
        }
    }

    private fun registerInstallReceiver() {
        if (isInstallReceiverRegistered) return
        ContextCompat.registerReceiver(
            context, installReceiver, IntentFilter(installStatusAction),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        isInstallReceiverRegistered = true
    }

    private fun installStatusSender(sessionId: Int): IntentSender {
        // 結果は Android が Intent に書き足すので、変更できる PendingIntent にする(宛先は自分のアプリだけ)
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val intent = Intent(installStatusAction).setPackage(context.packageName)
        return PendingIntent.getBroadcast(
            context, sessionId, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable
        ).intentSender
    }

    private fun getCurrentVersionCode(): Long {
        return try {
            val pInfo: PackageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pInfo.versionCode.toLong()
            }
        } catch (e: PackageManager.NameNotFoundException) {
            0
        }
    }

    fun resetState() {
        _updateState.value = UpdateState.Idle
    }
}