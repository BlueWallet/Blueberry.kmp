package io.bluewallet.blueberry

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import io.bluewallet.blueberry.boot.blueberrySqlitePath
import io.bluewallet.blueberry.boot.clearLogShareActivity
import io.bluewallet.blueberry.boot.installLogShareActivity
import io.bluewallet.blueberry.boot.installTorDirCache
import android.graphics.Color as AndroidColor

class MainActivity : ComponentActivity() {
    override fun onDestroy() {
        clearLogShareActivity(this)
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)

        // Public, re-downloadable Tor directory data: keep it out of backups.
        installTorDirCache(noBackupFilesDir.absolutePath)
        installLogShareActivity(this)
        val path = blueberrySqlitePath(filesDir.absolutePath)
        setContent {
            App(databasePath = path)
        }
    }
}

@Preview
@Composable
fun AppAndroidPreview() {
    App(databasePath = ":memory:")
}
