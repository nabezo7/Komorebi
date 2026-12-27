package com.beeregg2001.komorebi.ui.recshelf

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import com.beeregg2001.komorebi.data.model.KonomiHistoryProgram
import com.beeregg2001.komorebi.data.model.RecordedProgram
import com.beeregg2001.komorebi.data.recshelf.PlayRequest
import com.beeregg2001.komorebi.ui.main.MainRootState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private const val READY_TIMEOUT_MS = 60_000L
private const val UI_READY_TIMEOUT_MS = 5_000L
private const val FETCH_ATTEMPTS = 3
private const val FETCH_RETRY_MS = 2_000L

/**
 * RecShelf フォーク: 専用リンクで頼まれた録画を、録画プレイヤーで開く。
 * 処理の途中で次の依頼が来たら、前の依頼はやめる。
 *
 * @param isReady ホーム画面を出せる状態か(起動時のデータの読み込みが終わったか)
 * @param fetchProgram 録画番組 ID から番組を取る
 * @param clearRecordSearch 録画の一覧の絞り込みを解く(一覧を閉じるときに呼ぶ)
 * @param onStarted 頼まれた録画の再生画面を出した
 * @param onHandled 依頼の処理が終わった(再生を始めた・あきらめた)
 */
@Composable
fun PlayRequestEffect(
    request: PlayRequest?,
    state: MainRootState,
    isReady: Boolean,
    backendType: String,
    watchHistory: List<KonomiHistoryProgram>,
    fetchProgram: suspend (Int) -> Result<RecordedProgram>,
    closeSettings: () -> Unit,
    closeAiConcierge: () -> Unit,
    clearRecordSearch: () -> Unit,
    onStarted: (PlayRequest) -> Unit,
    onHandled: (PlayRequest) -> Unit
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentIsReady by rememberUpdatedState(isReady)
    val currentBackendType by rememberUpdatedState(backendType)
    val currentWatchHistory by rememberUpdatedState(watchHistory)
    val currentCloseSettings by rememberUpdatedState(closeSettings)
    val currentClearRecordSearch by rememberUpdatedState(clearRecordSearch)
    val currentCloseAiConcierge by rememberUpdatedState(closeAiConcierge)

    LaunchedEffect(request) {
        if (request == null) return@LaunchedEffect
        // このリンクで起動したときは、「起動時に開くチャンネル」を開かない
        state.hasAppliedStartupChannel = true

        // 裏から復帰すると、MainRootScreen が再生画面を閉じる。その後に始める
        lifecycle.withResumed { }
        if (state.isSettingsOpen) {
            currentCloseSettings() // 設定の変更を反映するため、データを読み直す
            repeat(2) { withFrameNanos { } } // 読み直しの始まりが isReady に届いてから、下で待つ
        }

        val ready = withTimeoutOrNull(READY_TIMEOUT_MS) { snapshotFlow { currentIsReady }.first { it } }
        if (ready == null) {
            onHandled(request)
            return@LaunchedEffect
        }
        if (currentBackendType != "KONOMITV") {
            state.toastMessage = "接続先が KonomiTV のときだけ、頼まれた録画を再生できます"
            onHandled(request)
            return@LaunchedEffect
        }

        val program = fetchWithRetry(request.videoId, fetchProgram)
        if (program == null || program.recordedVideo.hasKeyFrames == false) {
            state.toastMessage =
                if (program == null) "頼まれた録画を開けませんでした" else "KonomiTV が解析中の録画なので、まだ再生できません"
            onHandled(request)
            return@LaunchedEffect
        }

        // ホーム画面の準備が終わるまで、読み込み中の画面がプレイヤーの手前に出る
        withTimeoutOrNull(UI_READY_TIMEOUT_MS) { snapshotFlow { state.isUiReady }.first { it } }
        state.isUiReady = true

        if (state.isAiConciergeOpen) currentCloseAiConcierge()
        state.closeForeground()
        if (state.selectedProgram?.id == program.id) {
            state.isMiniPlayerMode = false // もう再生しているので、止めずに全画面へ
        } else {
            // 録画プレイヤーは、開いたまま番組を差し替えられない。いったん閉じる(前の録画の視聴位置も、このとき報告される)
            if (state.selectedChannel != null || state.selectedProgram != null || state.selectedSmbItem != null) {
                state.selectedChannel = null
                state.selectedProgram = null
                state.selectedSmbItem = null
                repeat(2) { withFrameNanos { } }
            }
            if (state.isRecordListOpen || state.isSeriesListOpen) currentClearRecordSearch()
            state.openRecorded(program, resumePositionMs(program, currentWatchHistory))
        }
        onStarted(request)
        onHandled(request)
    }
}

private suspend fun fetchWithRetry(videoId: Int, fetch: suspend (Int) -> Result<RecordedProgram>): RecordedProgram? {
    repeat(FETCH_ATTEMPTS) { attempt ->
        if (attempt > 0) delay(FETCH_RETRY_MS) // TV をつけた直後は、つながらないことがある
        fetch(videoId).onSuccess { return it }
    }
    return null
}

/** 続きから再生する位置。録画の一覧(MainRootBackground の RecordListScreen)から開いたときと同じ規則 */
private fun resumePositionMs(program: RecordedProgram, history: List<KonomiHistoryProgram>): Long {
    val duration = program.recordedVideo.duration
    fun usable(position: Double) = position > 5.0 && (duration <= 0 || position < duration - 10)
    val watched = history.find { it.program.id.toString() == program.id.toString() }?.playback_position
    val seconds = listOfNotNull(program.playbackPosition, watched).firstOrNull(::usable) ?: 0.0
    return (seconds * 1000).toLong()
}

/** プレイヤーの手前に出る画面を閉じる */
private fun MainRootState.closeForeground() {
    showAiKeyboardInput = false
    selectedConditionReserveItem = null
    editingCondition = null
    editingNewProgram = null
    editingReserveItem = null
    reserveToDelete = null
    selectedProgramForAutoReserve = null
    showDeleteConfirmDialog = false
    epgSelectedProgram = null
    selectedReserve = null
    isEpgJumpMenuOpen = false
}

/** 再生から戻ったときに、ホームの「録画の視聴履歴」から再開できるよう、プレイヤーの裏をホームにしておく */
private fun MainRootState.showHome() {
    isRecordListOpen = false
    isSeriesListOpen = false
    openedSeriesTitle = null
    isSmbLibraryOpen = false
    currentTabIndex = 0
}

private fun MainRootState.openRecorded(program: RecordedProgram, positionMs: Long) {
    isPlayerMiniListOpen = false
    playerIsSubMenuOpen = false
    isPlayerSubMenuOpen = false
    isPlayerSceneSearchOpen = false
    isMiniPlayerMode = false
    initialPlaybackPositionMs = positionMs
    selectedProgram = program
    lastSelectedProgramId = program.id.toString()
    lastSelectedChannelId = null
    requestedProgramId = program.id.toString()
    showHome()
    lastPlayedRecordingId = program.id
    showPlayerControls = true
    isReturningFromPlayer = false
}
