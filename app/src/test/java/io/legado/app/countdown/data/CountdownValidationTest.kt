package io.legado.app.countdown.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CountdownValidationTest {
    @Test
    fun `title limit is 500 KiB measured in UTF-8 bytes`() {
        assertTrue(CountdownValidation.isTitleWithinLimit("a".repeat(500 * 1024)))
        assertFalse(CountdownValidation.isTitleWithinLimit("a".repeat(500 * 1024 + 1)))
    }

    @Test
    fun `multibyte title is measured by encoded byte size`() {
        assertTrue(CountdownValidation.isTitleWithinLimit("你".repeat(170_666)))
        assertFalse(CountdownValidation.isTitleWithinLimit("你".repeat(170_667)))
    }
}
