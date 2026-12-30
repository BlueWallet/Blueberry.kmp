package io.bluewallet.blueberry

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PerseverusLifetimeTest {
    @Test
    fun cancelled_caller_does_not_continue_after_an_in_flight_call_and_the_call_still_finishes() =
        runBlocking<Unit> {
            val finish = CompletableDeferred<Unit>()
            var finished = false
            var continued = false
            val caller =
                launch(Dispatchers.Default) {
                    awaitDetached {
                        runBlocking { finish.await() }
                        finished = true
                    }
                    continued = true
                }
            delay(100)

            withTimeout(5_000) { caller.cancelAndJoin() }

            assertFalse(continued, "a cancelled caller must not continue past the call")
            assertFalse(finished)
            finish.complete(Unit)
            withTimeout(5_000) {
                while (!finished) delay(10)
            }
            assertTrue(finished)
        }
}
