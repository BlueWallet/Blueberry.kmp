package io.bluewallet.blueberry

import org.junit.Assume.assumeFalse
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

    @Test
    fun checkPerseverus_loads_the_bundled_library_off_macOS() {
        assumeFalse("the macOS libraries are not committed", System.getProperty("os.name").startsWith("Mac"))
        checkPerseverus()
    }
}
