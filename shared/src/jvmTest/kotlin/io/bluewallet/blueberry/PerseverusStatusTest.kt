package io.bluewallet.blueberry

import kotlin.test.Test
import kotlin.test.assertEquals

class PerseverusStatusTest {
    @Test
    fun perseverusStatusLine_reports_a_native_load_failure() {
        assertEquals(
            "perseverus: no perseverus_sdk in java.library.path",
            perseverusStatusLine { throw UnsatisfiedLinkError("no perseverus_sdk in java.library.path") },
        )
    }
}
