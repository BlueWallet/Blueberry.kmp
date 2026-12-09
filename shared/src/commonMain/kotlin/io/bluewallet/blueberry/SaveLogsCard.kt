package io.bluewallet.blueberry

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.bluewallet.blueberry.boot.applySaveLogs
import io.bluewallet.blueberry.boot.blueberryLogPath
import io.bluewallet.blueberry.boot.loadSaveLogs
import io.bluewallet.blueberry.boot.saveSaveLogs
import io.bluewallet.blueberry.boot.shareSaveLogs
import io.bluewallet.blueberry.storage.Database
import io.bluewallet.blueberry.ui.BwSwitch
import io.bluewallet.blueberry.ui.MetricCard
import io.bluewallet.blueberry.ui.PillButton

@Composable
internal fun SaveLogsCard(
    db: Database,
    databasePath: String,
) {
    if (blueberryLogPath(databasePath) == null) return
    var on by remember(db) { mutableStateOf(loadSaveLogs(db)) }
    MetricCard(
        label = "Logs",
        value = if (on) "On" else "Off",
        caption = "Save a log file to send to support. Off deletes it.",
        modifier = Modifier.fillMaxWidth(),
        trailing = {
            if (on) {
                PillButton(
                    text = "Share",
                    onClick = { shareSaveLogs(databasePath) },
                )
            }
            BwSwitch(
                checked = on,
                onCheckedChange = { next ->
                    on = next
                    saveSaveLogs(db, next)
                    applySaveLogs(databasePath, enabled = next, announce = next)
                },
                modifier = Modifier.semantics { contentDescription = "Save logs" },
            )
        },
    )
}
