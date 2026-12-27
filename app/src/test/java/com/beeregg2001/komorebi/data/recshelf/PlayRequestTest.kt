package com.beeregg2001.komorebi.data.recshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayRequestTest {
    @Test
    fun link_has_the_video_id() {
        assertEquals(25385, parsePlayLink("komorebi-recshelf://play/25385"))
        assertEquals(1, parsePlayLink("komorebi-recshelf://play/1/"))
    }

    @Test
    fun other_links_are_ignored() {
        listOf(
            null, "", "komorebi-recshelf://play/", "komorebi-recshelf://play/0", "komorebi-recshelf://play/-1",
            "komorebi-recshelf://play/abc", "komorebi-recshelf://play/1/2", "komorebi-recshelf://play/99999999999",
            "komorebi-recshelf://stop/1", "https://play/1"
        ).forEach { assertNull(it, parsePlayLink(it)) }
    }
}
