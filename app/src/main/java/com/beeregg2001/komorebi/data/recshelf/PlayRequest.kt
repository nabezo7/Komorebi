package com.beeregg2001.komorebi.data.recshelf

/** 専用リンクで頼まれた、録画の再生1件。同じ録画を続けて頼まれても別の依頼として扱うので、data class にしない。 */
class PlayRequest(val videoId: Int)

private val PLAY_LINK = Regex("""komorebi-recshelf://play/(\d+)/?""")

/** 専用リンク(形は README の「専用リンクでの再生」が正)から、録画番組 ID を取り出す。違う形なら null */
fun parsePlayLink(link: String?): Int? =
    link?.let { PLAY_LINK.matchEntire(it) }?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
