package io.bluewallet.blueberry

import com.btcmedusa.perseverus.minDecoysPerInput
import kotlin.test.Test
import kotlin.test.assertEquals

class PerseverusIosSpikeTest {
    @Test
    fun calls_the_linked_rust_sdk() {
        val n = minDecoysPerInput()
        println("SPIKE minDecoysPerInput=$n")
        assertEquals(4u, n)
        checkPerseverus()
    }
}
