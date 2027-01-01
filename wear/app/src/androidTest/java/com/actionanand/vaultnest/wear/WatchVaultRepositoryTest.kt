package com.actionanand.vaultnest.wear

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WatchVaultRepositoryTest {
    // Run on a disposable QA installation with a free local slot.
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val repository = WatchVaultRepository.getInstance(context)

    @Test
    fun savesAndReopensLocalEntryUsingProviderGeneratedIv() {
        val entry = WatchEntry(
            "test-${UUID.randomUUID()}", "QA entry", "", "Fixture value", "", WatchEntryOrigin.WATCH,
        )
        val file = File(context.filesDir, "watch-vault-v1.enc")
        try {
            repository.addWatchEntry(entry)
            val first = JSONObject(file.readText())
            assertTrue(repository.entries().contains(entry))
            assertFalse(file.readText().contains(entry.password))
            repository.replace(repository.entries())
            val second = JSONObject(file.readText())
            assertEquals(1, second.getInt("version"))
            assertEquals(12, Base64.decode(second.getString("iv"), Base64.NO_WRAP).size)
            assertFalse(first.getString("iv") == second.getString("iv"))
            assertTrue(repository.entries().contains(entry))
        } finally {
            if (repository.entries().any { it.id == entry.id }) repository.deleteWatchEntry(entry.id)
        }
    }

    @Test
    fun createsAndReopensWrappedPairingKey() {
        val initial = repository.ownTransportKeyPair()
        val reopened = repository.ownTransportKeyPair()
        assertTrue(initial.public.encoded.contentEquals(reopened.public.encoded))
        assertTrue(initial.private.encoded.contentEquals(reopened.private.encoded))
    }

    @Test
    fun syncAndClearNotifyTheOpenVaultEvenWhenPinSettingsDoNotChange() {
        val previous = repository.entries()
        val initialRevision = repository.entryRevision.value
        val phoneEntry = WatchEntry(
            "test-${UUID.randomUUID()}", "QA synced entry", "", "Fixture value", "",
        )
        try {
            repository.replacePhoneEntries(listOf(phoneEntry))
            assertTrue(repository.entryRevision.value > initialRevision)
            val syncedRevision = repository.entryRevision.value
            assertTrue(repository.entries().contains(phoneEntry))
            repository.clearPhoneEntries()
            assertTrue(repository.entryRevision.value > syncedRevision)
            assertEquals(previous.filter { it.origin == WatchEntryOrigin.WATCH }, repository.entries())
        } finally {
            repository.replace(previous)
        }
    }
}
