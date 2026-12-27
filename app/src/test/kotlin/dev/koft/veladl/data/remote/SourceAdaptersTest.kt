package dev.koft.veladl.data.remote

import dev.koft.veladl.domain.model.extractInfoHash
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceAdaptersTest {

    @Test
    fun extractInfoHash_handlesHexBase32AndInvalidInput() {
        assertNull(extractInfoHash("magnet:?xt=urn:btih:short"))
        assertEquals(
            "0000000000000000000000000000000000000000",
            extractInfoHash("magnet:?xt=urn:btih:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"),
        )
        assertEquals(
            "a".repeat(40),
            extractInfoHash("magnet:?xt=urn:btih:" + "A".repeat(40)),
        )
    }
}
