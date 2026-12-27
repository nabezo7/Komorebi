package com.beeregg2001.komorebi.data.recshelf

import com.google.gson.annotations.SerializedName
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 視聴位置の報告1件。JSON の形は README の「視聴位置の報告」が正。 */
data class PositionReport(
    /** 録画番組 ID が、どのシステムの番号か("konomitv" など) */
    @SerializedName("backend") val backend: String,
    @SerializedName("video_id") val videoId: Int,
    /** 視聴位置(秒) */
    @SerializedName("position") val position: Double,
    /** 録画の長さ(秒) */
    @SerializedName("duration") val duration: Double,
    /** その位置を見ていた日時(ISO 8601、タイムゾーンつき) */
    @SerializedName("watched_at") val watchedAt: String
)

/** 専用リンクで頼まれた録画の、再生を始めた知らせ。JSON の形は README の「専用リンクでの再生」が正。 */
data class PlaybackStarted(
    @SerializedName("backend") val backend: String,
    @SerializedName("video_id") val videoId: Int
)

fun formatWatchedAt(millis: Long): String =
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date(millis))

private const val REPORT_PATH = "/api/playback/report"
private const val STARTED_PATH = "/api/playback/started"
private const val UPDATE_PATH = "/api/komorebi/version.json"

/** 入力されたアドレスから、送信先の URL を作る。パスがなければ RecShelf の API のパスを足す。空・不正なら null */
fun reportEndpoint(input: String): String? {
    val text = input.trim()
    val scheme = listOf("http://", "https://").firstOrNull { text.startsWith(it) }
    val rest = text.removePrefix(scheme ?: "").trimEnd('/')
    if (rest.isEmpty() || rest.startsWith("/") || rest.any { it.isWhitespace() }) return null
    val url = (scheme ?: "http://") + rest
    return if ('/' in rest) url else url + REPORT_PATH
}

/** 視聴位置の報告先の設定から、更新情報(version.json)の URL を作る。空・不正なら null */
fun updateEndpoint(input: String): String? = recShelfEndpoint(input, UPDATE_PATH)

/** 視聴位置の報告先の設定から、再生を始めた知らせの送信先の URL を作る。空・不正なら null */
fun startedEndpoint(input: String): String? = recShelfEndpoint(input, STARTED_PATH)

private fun recShelfEndpoint(input: String, path: String): String? {
    val url = reportEndpoint(input)?.toHttpUrlOrNull() ?: return null
    val text = url.toString()
    val base = if (url.encodedPath.endsWith(REPORT_PATH)) {
        text.substringBefore('?').removeSuffix(REPORT_PATH) // RecShelf がサブパスにある場合を残す
    } else {
        "${url.scheme}://${url.toUrl().authority}" // 報告先が別のパスなら、ホストとポートだけを使う
    }
    return base + path
}
