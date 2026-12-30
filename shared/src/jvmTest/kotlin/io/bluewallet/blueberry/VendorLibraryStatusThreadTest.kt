package io.bluewallet.blueberry

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

class VendorLibraryStatusThreadTest {
    @Test
    fun diagnostics_run_off_the_calling_thread() {
        val caller = Thread.currentThread().name
        var ranOn = caller
        runBlocking {
            runVendorLibraryStatus {
                ranOn = Thread.currentThread().name
                listOf("ok")
            }
        }
        assertTrue(ranOn != caller && ranOn.startsWith("DefaultDispatcher"), "ran on $ranOn, called from $caller")
    }
}
