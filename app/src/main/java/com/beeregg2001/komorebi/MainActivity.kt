package com.beeregg2001.komorebi

import android.content.Intent
import android.os.Bundle
import android.annotation.SuppressLint
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.*
import androidx.media3.common.util.UnstableApi
import com.beeregg2001.komorebi.data.recshelf.PlayRequest
import com.beeregg2001.komorebi.data.recshelf.PositionReporter
import com.beeregg2001.komorebi.data.recshelf.parsePlayLink
import com.beeregg2001.komorebi.ui.theme.KomorebiTheme
import com.beeregg2001.komorebi.ui.components.ExitDialog
import com.beeregg2001.komorebi.ui.main.MainRootScreen
import com.beeregg2001.komorebi.viewmodel.ChannelViewModel
import com.beeregg2001.komorebi.viewmodel.EpgViewModel
import com.beeregg2001.komorebi.viewmodel.HomeViewModel
import com.beeregg2001.komorebi.viewmodel.RecordViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    // Hiltが自動的にRepositoryを注入済みのViewModelを作成します
    // これらはlazyプロパティであり、アクセスされる（MainRootScreenに渡される）までインスタンス化されません。
    private val channelViewModel: ChannelViewModel by viewModels()
    private val epgViewModel: EpgViewModel by viewModels()
    private val homeViewModel: HomeViewModel by viewModels()
    private val recordViewModel: RecordViewModel by viewModels()

    // RecShelf フォーク: 専用リンクで頼まれた再生(まだ処理していないもの)
    @Inject
    lateinit var positionReporter: PositionReporter

    private val playRequest = MutableStateFlow<PlayRequest?>(null)

    private fun takePlayRequest(intent: Intent?) {
        // 「最近使ったアプリ」から開き直したときは、前のリンクが残っているだけなので、再生しない
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        parsePlayLink(intent.dataString)?.let { playRequest.value = PlayRequest(it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takePlayRequest(intent)
    }


    @UnstableApi
    // java.time は desugar により API 24 から利用可能にしている。
    @SuppressLint("NewApi")
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_Komorebi)
        super.onCreate(savedInstanceState)
        ColdStartDiag.mark("MainActivity.onCreate")
        if (savedInstanceState == null) takePlayRequest(intent) // 画面の作り直しでは、同じリンクをもう一度再生しない

        setContent {
            LaunchedEffect(Unit) { ColdStartDiag.mark("setContent (first composition)") }
            KomorebiTheme {
                var showExitDialog by remember { mutableStateOf(false) }
                val requested by playRequest.collectAsState()
                LaunchedEffect(requested) { if (requested != null) showExitDialog = false }

                // アプリのメインナビゲーション
                MainRootScreen(
                    channelViewModel = channelViewModel,
                    epgViewModel = epgViewModel,
                    homeViewModel = homeViewModel,
                    recordViewModel = recordViewModel,
                    playRequest = requested,
                    onPlayRequestStarted = { positionReporter.reportStarted(it.videoId) },
                    onPlayRequestHandled = { playRequest.compareAndSet(it, null) },
                    onExitApp = { showExitDialog = true }
                )

                if (showExitDialog) {
                    ExitDialog(
                        onConfirm = { finish() },
                        onDismiss = { showExitDialog = false }
                    )
                }
            }
        }
    }
}
