package io.bluewallet.blueberry

import com.btcmedusa.perseverus.minDecoysPerInput
import io.bluewallet.perseverus.ensureProvingKey
import java.io.File

internal actual fun checkPerseverus() {
    minDecoysPerInput()
    ensureProvingKey(File(System.getProperty("java.io.tmpdir"), "perseverus").path)
}
