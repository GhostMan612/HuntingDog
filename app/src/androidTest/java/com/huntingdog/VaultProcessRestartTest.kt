// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import android.content.Context
import android.os.Process
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.data.vault.JournalEntry
import com.huntingdog.data.vault.VaultDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Two instrumentation invocations separated by force-stop; see tools/verify_android_vault.py. */
@RunWith(AndroidJUnit4::class)
class VaultProcessRestartTest {
    @Test fun vaultSurvivesActualProcessRestart() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("gatePhase")
        assumeTrue("Requires the host-driven restart gate", phase != null)
        val token = requireNotNull(args.getString("gateToken"))
        require(Regex("[a-f0-9]{32}").matches(token))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "restart_$token.db"
        val prefs = context.getSharedPreferences("restart_gate_$token", Context.MODE_PRIVATE)
        when (phase) {
            "write" -> {
                VaultDatabase.open(context, name).useVault {
                    it.dao().insertJournal(JournalEntry(token, "Restart gate", "encrypted sentinel $token", 1))
                }
                assertTrue(prefs.edit().putInt("writerPid", Process.myPid()).commit())
            }
            "read" -> {
                val writerPid = prefs.getInt("writerPid", -1)
                assertTrue(writerPid > 0)
                assertNotEquals("Same-process close/reopen is insufficient", writerPid, Process.myPid())
                VaultDatabase.open(context, name).useVault {
                    assertEquals("encrypted sentinel $token", it.dao().journal().single { row -> row.id == token }.body)
                }
            }
            else -> error("Unknown restart phase")
        }
        // The host requires this positive proof, not merely an "OK" from a skipped test.
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
            putString("vaultGatePhase", phase)
            putString("vaultGateToken", token)
            putInt("vaultGatePid", Process.myPid())
        })
    }
}
