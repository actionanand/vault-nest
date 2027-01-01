package com.actionanand.vaultnest.wear

import android.content.ContextWrapper
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class WatchVaultRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fixtureName = "watch-test-${UUID.randomUUID()}"
    private val files = File(context.cacheDir, fixtureName).apply { check(mkdir()) }
    private val preferences = context.getSharedPreferences(fixtureName, 0)
    private val isolatedContext = object : ContextWrapper(context) {
        override fun getFilesDir(): File = files
        override fun getSharedPreferences(name: String, mode: Int) = preferences
    }
    private val repository = WatchVaultRepository(isolatedContext)
    private val local = WatchEntry("test-local", "QA entry", "", "Fixture value", "", WatchEntryOrigin.WATCH)

    @After
    fun removeFixtures() {
        files.deleteRecursively()
        context.deleteSharedPreferences(fixtureName)
    }

    @Test
    fun savesAndReopensLocalEntryUsingProviderGeneratedIv() {
        val file = File(files, "watch-vault-v1.enc")
        repository.setupPin("7246")
        repository.addWatchEntry(local)
        val first = JSONObject(file.readText())
        assertTrue(repository.entries().contains(local))
        assertFalse(file.readText().contains(local.password))
        repository.applyPhoneSnapshot(emptyList(), pinRequired = false)
        val second = JSONObject(file.readText())
        assertEquals(1, second.getInt("version"))
        assertEquals(12, Base64.decode(second.getString("iv"), Base64.NO_WRAP).size)
        assertEquals(first.getString("iv"), second.getString("iv"))
        repository.renameWatchEntry(local.id, "Updated label")
        assertFalse(first.getString("iv") == JSONObject(file.readText()).getString("iv"))
        assertEquals(local.password, repository.entries().single().password)
    }

    @Test
    fun staleSnapshotsCannotRestoreCredentialsAfterNewerClearEvenAcrossRestart() {
        repository.setupPin("7246")
        repository.addWatchEntry(local)
        val phone = WatchEntry("phone-entry", "Synthetic account", "", "Fixture value", "")
        val firstId = UUID.randomUUID().toString()
        val clearId = UUID.randomUUID().toString()
        val first = byteArrayOf(1)
        val clear = byteArrayOf(2)
        assertEquals(WatchSnapshotResult.APPLIED,
            repository.applyOrderedPhoneSnapshot(1, "phone", firstId, first, listOf(phone), false))
        assertEquals(WatchSnapshotResult.APPLIED,
            repository.applyOrderedPhoneSnapshot(2, "phone", clearId, clear, null, true))

        val reopened = WatchVaultRepository(isolatedContext)
        assertEquals(2L, reopened.lastPhoneSequence())
        assertEquals(WatchSnapshotResult.STALE,
            reopened.applyOrderedPhoneSnapshot(1, "phone", firstId, first, listOf(phone), false))
        assertEquals(WatchSnapshotResult.STALE,
            reopened.applyOrderedPhoneSnapshot(2, "phone", clearId, first, listOf(phone), false))
        assertEquals(WatchSnapshotResult.STALE,
            reopened.applyOrderedPhoneSnapshot(2, "other-phone", clearId, clear, null, true))
        assertEquals(WatchSnapshotResult.ALREADY_APPLIED,
            reopened.applyOrderedPhoneSnapshot(2, "phone", clearId, clear, null, true))
        assertEquals(listOf(local), reopened.entries())
        assertTrue(reopened.accessState().requiresPin)
        assertEquals(0, reopened.entryRevision.value)
    }

    @Test
    fun interruptedSnapshotCanRetryOnlyTheSameEnvelopeOrANewerSequence() {
        val phone = WatchEntry("phone-entry", "Synthetic account", "", "Fixture value", "")
        val requestId = UUID.randomUUID().toString()
        val blockedFile = File(files, "watch-vault-v1.tmp")
        check(blockedFile.mkdir())
        val sentinel = File(blockedFile, "fixture").apply { writeText("block the atomic replacement") }
        val envelope = byteArrayOf(4)
        assertThrows(java.io.FileNotFoundException::class.java) {
            repository.applyOrderedPhoneSnapshot(4, "phone", requestId, envelope, listOf(phone), false)
        }
        check(sentinel.delete() && blockedFile.delete())

        val reopened = WatchVaultRepository(isolatedContext)
        assertEquals(4L, reopened.lastPhoneSequence())
        assertTrue(reopened.entries().isEmpty())
        assertEquals(WatchSnapshotResult.STALE,
            reopened.applyOrderedPhoneSnapshot(3, "phone", UUID.randomUUID().toString(), envelope, null, true))
        assertEquals(WatchSnapshotResult.APPLIED,
            reopened.applyOrderedPhoneSnapshot(4, "phone", requestId, envelope, listOf(phone), false))
        assertEquals(WatchSnapshotResult.ALREADY_APPLIED,
            reopened.applyOrderedPhoneSnapshot(4, "phone", requestId, envelope, listOf(phone), false))
        assertEquals(listOf(phone), reopened.entries())
    }

    @Test
    fun createsAndReopensWrappedPairingKey() {
        val initial = repository.ownTransportKeyPair()
        val reopened = repository.ownTransportKeyPair()
        assertTrue(initial.public.encoded.contentEquals(repository.ownTransportPublicKey().encoded))
        assertTrue(initial.public.encoded.contentEquals(reopened.public.encoded))
        assertTrue(initial.private.encoded.contentEquals(reopened.private.encoded))
    }

    @Test
    fun syncAndClearNotifyTheOpenVaultEvenWhenPinSettingsDoNotChange() {
        val initialRevision = repository.entryRevision.value
        val phoneEntry = WatchEntry(
            "test-${UUID.randomUUID()}", "QA synced entry", "", "Fixture value", "",
        )
        repository.setupPin("7246")
        repository.addWatchEntry(local)
        repository.applyPhoneSnapshot(listOf(phoneEntry), pinRequired = true)
        assertTrue(repository.entryRevision.value > initialRevision)
        val syncedRevision = repository.entryRevision.value
        assertTrue(repository.entries().contains(phoneEntry))
        repository.clearPhoneEntries()
        assertTrue(repository.entryRevision.value > syncedRevision)
        assertEquals(listOf(local), repository.entries())
    }

    @Test
    fun phoneSnapshotWithPinOffCannotEnableUnprotectedLocalWrites() {
        repository.applyPhoneSnapshot(emptyList(), pinRequired = false)
        assertFalse(repository.accessState().requiresPin)
        assertThrows(IllegalStateException::class.java) { repository.addWatchEntry(local) }
        assertTrue(repository.entries().isEmpty())
        repository.setupPin("7246")
        repository.addWatchEntry(local)
        repository.applyPhoneSnapshot(emptyList(), pinRequired = false)
        assertTrue(repository.accessState().requiresPin)
        assertTrue(repository.visibleEntries(unlocked = false).isEmpty())
        assertFalse(repository.verifyPin("0000").success)
        assertTrue(repository.verifyPin("7246").success)
        assertEquals(listOf(local), repository.visibleEntries(unlocked = true))
    }

    @Test
    fun protectsPreviouslyUnpinnedLocalRecordsUntilSetupCompletes() {
        repository.setupPin("7246")
        repository.addWatchEntry(local)
        check(preferences.edit().remove("pin_hash").remove("pin_salt").putBoolean("pin_required", false).commit())
        val state = repository.accessState()
        assertFalse(state.hasPin)
        assertTrue(state.requiresPin)
        assertTrue(repository.visibleEntries(unlocked = false).isEmpty())
        repository.setupPin("4527")
        assertEquals(listOf(local), repository.visibleEntries(unlocked = true))
    }

    @Test
    fun simultaneousPhoneSyncAndLocalSavePreserveThePinAndBothOrigins() {
        repository.setupPin("7246")
        val phone = WatchEntry("phone-id", "QA account", "", "Fixture value", "")
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val sync = executor.submit {
                check(start.await(5, TimeUnit.SECONDS))
                repository.applyPhoneSnapshot(listOf(phone), pinRequired = false)
            }
            val save = executor.submit {
                check(start.await(5, TimeUnit.SECONDS))
                repository.addWatchEntry(local)
            }
            start.countDown()
            sync.get(5, TimeUnit.SECONDS)
            save.get(5, TimeUnit.SECONDS)
            assertTrue(repository.accessState().requiresPin)
            assertEquals(setOf(local, phone), repository.entries().toSet())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun fillsIndependentLimitsAndKeepsWatchEntriesAfterPhoneRemovalAndClear() {
        repository.setupPin("7246")
        val phoneEntries = (1..BuildConfig.WATCH_VAULT_MAX_ENTRIES).map {
            WatchEntry("phone-$it", "QA account $it", "", "Fixture value", "")
        }
        val localEntries = (1..BuildConfig.WATCH_VAULT_MAX_LOCAL_ENTRIES).map {
            local.copy(id = "watch-$it")
        }
        assertFalse(repository.localStorageNoticeAcknowledged())
        repository.applyPhoneSnapshot(phoneEntries, pinRequired = false)
        localEntries.forEachIndexed { index, entry ->
            repository.addWatchEntry(entry, storageNoticeAccepted = index == 0)
        }
        assertTrue(repository.localStorageNoticeAcknowledged())
        assertEquals(BuildConfig.WATCH_VAULT_MAX_TOTAL_ENTRIES, repository.entries().size)
        assertThrows(IllegalArgumentException::class.java) {
            repository.addWatchEntry(local.copy(id = "one-too-many"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            repository.applyPhoneSnapshot(phoneEntries + phoneEntries.first().copy(id = "extra"), pinRequired = false)
        }
        repository.applyPhoneSnapshot(phoneEntries.dropLast(1), pinRequired = false)
        assertTrue(repository.entries().containsAll(localEntries))
        repository.clearPhoneEntries()
        assertEquals(localEntries, repository.entries())
        assertTrue(repository.localStorageNoticeAcknowledged())
    }

    @Test
    fun onlyLocalEntriesCanBeRenamedOrRegeneratedAndEditsSurvivePhoneSnapshots() {
        repository.setupPin("7246")
        val phone = WatchEntry("test-phone", "Synced account", "", "Fixture value", "")
        repository.applyPhoneSnapshot(listOf(phone), pinRequired = true)
        repository.addWatchEntry(local)

        val revision = repository.entryRevision.value
        repository.applyPhoneSnapshot(listOf(phone), pinRequired = true)
        assertEquals(revision, repository.entryRevision.value)
        assertThrows(IllegalStateException::class.java) { repository.renameWatchEntry(phone.id, "New title") }
        assertThrows(IllegalStateException::class.java) { repository.regenerateWatchPassword(phone.id) }
        assertThrows(IllegalStateException::class.java) { repository.deleteWatchEntry(phone.id) }
        assertThrows(IllegalArgumentException::class.java) { repository.renameWatchEntry(local.id, " ") }
        assertThrows(IllegalArgumentException::class.java) {
            repository.renameWatchEntry(local.id, "a".repeat(WATCH_PASSWORD_LABEL_MAX_LENGTH + 1))
        }
        assertEquals(revision, repository.entryRevision.value)

        repository.renameWatchEntry(local.id, " Travel locker ")
        assertEquals(local.password, repository.entries().single { it.id == local.id }.password)
        repository.regenerateWatchPassword(local.id)
        val regenerated = repository.entries().single { it.id == local.id }
        assertEquals(local.id, regenerated.id)
        assertEquals(WatchEntryOrigin.WATCH, regenerated.origin)
        assertEquals("Travel locker", regenerated.title)
        assertFalse(regenerated.password == local.password)
        repository.applyPhoneSnapshot(listOf(phone), pinRequired = false)
        repository.clearPhoneEntries()
        assertEquals(listOf(regenerated), repository.entries())
    }
}
