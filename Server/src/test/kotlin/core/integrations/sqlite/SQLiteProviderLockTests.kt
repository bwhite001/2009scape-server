package core.integrations.sqlite

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertTimeoutPreemptively
import java.io.File
import java.time.Duration

class SQLiteProviderLockTests {

    private fun newProvider(): SQLiteProvider {
        val tmp = File.createTempFile("sqliteprovider-test", ".db")
        tmp.deleteOnExit()
        // initTables() sets the internal sqlitePath even when no tables are expected.
        return SQLiteProvider(tmp.absolutePath).apply { initTables() }
    }

    @Test
    fun throwingClosureDoesNotWedgeTheLock() {
        val provider = newProvider()

        // A closure that throws must not leave dbRunLock held.
        runCatching { provider.run { throw RuntimeException("boom") } }

        // If the lock leaked, this would block 10s then throw IllegalMonitorStateException.
        assertTimeoutPreemptively(Duration.ofSeconds(3)) {
            var ran = false
            provider.run { conn ->
                conn.prepareStatement("SELECT 1").executeQuery()
                ran = true
            }
            Assertions.assertTrue(ran, "second run() closure should execute")
        }
    }
}
