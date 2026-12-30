package io.bluewallet.blueberry

import com.btcmedusa.perseverus.minDecoysPerInput
import kotlinx.coroutines.runBlocking
import java.io.File

internal actual fun checkPerseverus() {
    minDecoysPerInput()
    // blueberry.data is the wallet data directory desktopApp main opens; java.io.tmpdir (/tmp) can be planted by another user.
    runBlocking { ensureProvingKey(File("blueberry.data", "perseverus").path) }
}
