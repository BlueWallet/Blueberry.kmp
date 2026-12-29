package io.bluewallet.blueberry

import com.btcmedusa.perseverus.minDecoysPerInput
import kotlinx.coroutines.runBlocking
import java.io.File

internal actual fun checkPerseverus() {
    minDecoysPerInput()
    runBlocking {
        ensureProvingKey(File(System.getProperty("java.io.tmpdir"), "perseverus").path) {
            runCatching { loadBundledProvingKey() }.getOrElse { cause ->
                // Plain androidHostTest runs on the host JVM without an Android Context; read from androidHostTest resources.
                val stream = Thread.currentThread().contextClassLoader?.getResourceAsStream(PROVING_KEY_RESOURCE_PATH) ?: throw cause
                stream.use { it.readBytes() }
            }
        }
    }
}
