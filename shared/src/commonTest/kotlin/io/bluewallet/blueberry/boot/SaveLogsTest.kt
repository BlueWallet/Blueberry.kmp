package io.bluewallet.blueberry.boot

import io.bluewallet.blueberry.storage.createSqliteDatabase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SaveLogsTest {
    @Test
    fun log_path_sits_beside_the_database_and_memory_has_none() {
        assertEquals("/tmp/data/blueberry.log", blueberryLogPath("/tmp/data/blueberry.sqlite"))
        assertEquals("/tmp/data/blueberry.log", blueberryLogPath("/tmp/data/blueberry.sqlite"))
        assertNull(blueberryLogPath(":memory:"))
        assertNull(blueberryLogPath(""))
    }

    @Test
    fun missing_or_invalid_kv_loads_as_off() {
        val db = createSqliteDatabase(":memory:")
        assertFalse(loadSaveLogs(db))
        db.keyValue.set(SAVE_LOGS_KEY, "nope")
        assertFalse(loadSaveLogs(db))
        db.keyValue.set(SAVE_LOGS_KEY, "")
        assertFalse(loadSaveLogs(db))
        db.close()
    }

    @Test
    fun save_load_round_trip() {
        val db = createSqliteDatabase(":memory:")
        saveSaveLogs(db, false)
        assertEquals("0", db.keyValue.get(SAVE_LOGS_KEY))
        assertFalse(loadSaveLogs(db))
        saveSaveLogs(db, true)
        assertEquals("1", db.keyValue.get(SAVE_LOGS_KEY))
        assertTrue(loadSaveLogs(db))
        db.close()
    }
}
