package io.bluewallet.blueberry

import com.btcmedusa.perseverus.minDecoysPerInput

internal actual fun checkPerseverus() {
    minDecoysPerInput()
}
