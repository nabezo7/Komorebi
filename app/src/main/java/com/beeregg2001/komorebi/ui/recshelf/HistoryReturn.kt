package com.beeregg2001.komorebi.ui.recshelf

import com.beeregg2001.komorebi.ui.home.HomeFocusTicket
import com.beeregg2001.komorebi.ui.home.HomeFocusTicketManager
import com.beeregg2001.komorebi.viewmodel.HomeViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private const val HISTORY_SECTION = "history" // HomeContents の「録画の視聴履歴」の sectionId
private const val HISTORY_TIMEOUT_MS = 1_500L
private const val FOCUS_ATTEMPTS = 3
private const val FOCUS_CHECK_MS = 700L

/**
 * RecShelf フォーク: 専用リンクで始めた再生から戻ったとき、ホームの「録画の視聴履歴」の、その番組にフォーカスを当てる。
 *
 * @param isUserNavigating 利用者がタブの列に移ったか(移っていたら、フォーカスを奪わない)
 */
suspend fun focusHistoryCard(
    programId: String,
    homeViewModel: HomeViewModel,
    ticketManager: HomeFocusTicketManager,
    isUserNavigating: () -> Boolean
) {
    // 止めた位置の保存は、戻るのと並行して進む。保存されると、その番組が先頭に来る
    withTimeoutOrNull(HISTORY_TIMEOUT_MS) {
        homeViewModel.watchHistory.first { it.firstOrNull()?.program?.id == programId }
    }
    if (homeViewModel.watchHistory.value.none { it.program.id == programId }) {
        ticketManager.issue(HomeFocusTicket.TAB_BAR)
        return
    }
    homeViewModel.lastClickedSection = HISTORY_SECTION
    homeViewModel.lastClickedItemId = programId
    repeat(FOCUS_ATTEMPTS) { attempt ->
        if (attempt > 0 && isUserNavigating()) return
        ticketManager.issueForHomeRestore(HISTORY_SECTION, programId)
        delay(FOCUS_CHECK_MS)
        // カードにフォーカスが当たると、記憶が消される。残っていれば、行の表示が間に合わなかったので、やり直す
        if (homeViewModel.lastClickedSection != HISTORY_SECTION || homeViewModel.lastClickedItemId != programId) return
    }
}
