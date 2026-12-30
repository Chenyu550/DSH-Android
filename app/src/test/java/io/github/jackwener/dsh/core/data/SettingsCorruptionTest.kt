package io.github.jackwener.dsh.core.data

import android.app.Application
import androidx.datastore.core.CorruptionException
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.core.app.ApplicationProvider
import io.github.jackwener.dsh.core.model.PermissionPreset
import io.github.jackwener.dsh.core.model.ToolGroup
import io.github.jackwener.dsh.core.model.Trigger
import io.github.jackwener.dsh.core.remote.RemoteHost
import io.github.jackwener.dsh.core.remote.RemoteHostStore
import io.github.jackwener.dsh.core.remote.RemoteSecrets
import io.github.jackwener.dsh.core.trigger.DeviceEvent
import io.github.jackwener.dsh.core.trigger.canReadNotificationContent
import io.github.jackwener.dsh.core.trigger.describeNotificationEvent
import io.github.jackwener.dsh.core.trigger.matchesNotificationTrigger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class SettingsCorruptionTest {

    @Rule @JvmField val tmp = TemporaryFolder()

    private suspend fun <T> withSettingsStore(file: File, block: suspend (SettingsRepository) -> T): T {
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        return try {
            block(SettingsRepository(SettingsRepository.createStore(scope) { file }))
        } finally {
            job.cancelAndJoin()
        }
    }

    private suspend fun <T> withRemoteStore(file: File, secrets: SecretStore, block: suspend (RemoteHostStore) -> T): T {
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        return try {
            block(RemoteHostStore(RemoteHostStore.createStore(scope) { file }, secrets))
        } finally {
            job.cancelAndJoin()
        }
    }

    private fun tempStoreFile(name: String): File =
        tmp.newFolder().resolve("$name.preferences_pb")

    @Test fun `invalid settings wire type recovers via delegate without clearing conversations or secrets`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val file = app.preferencesDataStoreFile("settings")
        file.parentFile!!.mkdirs()
        val invalid = byteArrayOf(0x0f) // field 1, invalid protobuf wire type 7 (InvalidWireTypeException)
        file.writeBytes(invalid)

        val database = app.getDatabasePath("dsh.db").apply { parentFile!!.mkdirs(); writeText("database sentinel") }
        val session = File(app.filesDir, "dsh-home/sessions/example.jsonl").apply { parentFile!!.mkdirs(); writeText("session sentinel") }
        val secret = File(app.noBackupFilesDir, "deepseek.key").apply { parentFile!!.mkdirs(); writeText("secret sentinel") }
        val remoteSibling = app.preferencesDataStoreFile("remote_hosts").apply { parentFile!!.mkdirs(); writeText("remote sentinel") }

        val repository = SettingsRepository(app)
        val recovered = repository.current()
        assertEquals(ThemeMode.System, recovered.theme)
        assertEquals(PermissionPreset.ReadOnly, recovered.defaultPreset)
        assertEquals(ToolGroup.entries.toSet(), recovered.disabledGroups)
        assertTrue(recovered.enabledGroups.isEmpty())
        assertFalse(recovered.allowExternalApps)
        assertFalse(recovered.floatingBall)
        assertFalse(recovered.engineKeepAlive)
        assertFalse(file.readBytes().contentEquals(invalid))

        // Subsequent reads and writes succeed cleanly after recovery.
        assertEquals(recovered, repository.current())
        repository.setTheme(ThemeMode.Dark)
        repository.setGroupEnabled(ToolGroup.Files, true)
        repository.setDefaultPreset(PermissionPreset.Ask)
        val updated = repository.current()
        assertEquals(ThemeMode.Dark, updated.theme)
        assertEquals(setOf(ToolGroup.Files), updated.enabledGroups)
        assertEquals(PermissionPreset.Ask, updated.defaultPreset)

        // Conversations, secrets, and sibling DataStore files are never touched.
        assertEquals("database sentinel", database.readText())
        assertEquals("session sentinel", session.readText())
        assertEquals("secret sentinel", secret.readText())
        assertEquals("remote sentinel", remoteSibling.readText())
    }

    @Test fun `corrupt settings persists recovery across restarts`() = runBlocking {
        val file = tempStoreFile("settings-restart")
        file.writeBytes(byteArrayOf(0x0a, 0x20, 0x01)) // truncated length-delimited protobuf field

        val firstRead = withSettingsStore(file) { repo -> repo.current() }
        assertEquals(PermissionPreset.ReadOnly, firstRead.defaultPreset)
        assertTrue(firstRead.enabledGroups.isEmpty())

        // Fresh DataStore instance (simulated cold restart) reads the repaired file and persists edits.
        val afterRestart = withSettingsStore(file) { repo ->
            val current = repo.current()
            repo.setTheme(ThemeMode.Light)
            repo.setDefaultPreset(PermissionPreset.Ask)
            current
        }
        assertEquals(PermissionPreset.ReadOnly, afterRestart.defaultPreset)
        assertTrue(afterRestart.enabledGroups.isEmpty())

        val afterEditRestart = withSettingsStore(file) { repo -> repo.current() }
        assertEquals(ThemeMode.Light, afterEditRestart.theme)
        assertEquals(PermissionPreset.Ask, afterEditRestart.defaultPreset)
        assertTrue(afterEditRestart.enabledGroups.isEmpty())

        // First touch being an edit (rather than a read) also recovers fail-closed and applies the edit.
        val editFirstFile = tempStoreFile("settings-edit-first")
        editFirstFile.writeBytes(byteArrayOf(0x0f))
        withSettingsStore(editFirstFile) { repo -> repo.setTheme(ThemeMode.Dark) }
        val afterEditFirst = withSettingsStore(editFirstFile) { repo -> repo.current() }
        assertEquals(ThemeMode.Dark, afterEditFirst.theme)
        assertEquals(PermissionPreset.ReadOnly, afterEditFirst.defaultPreset)
        assertTrue(afterEditFirst.enabledGroups.isEmpty())
    }

    @Test fun `fresh install keeps out-of-box settings defaults`() = runBlocking {
        val file = tempStoreFile("settings-fresh")
        assertFalse(file.exists())

        val fresh = withSettingsStore(file) { repo -> repo.current() }
        assertEquals(PermissionPreset.Full, fresh.defaultPreset)
        assertEquals(ToolGroup.entries.toSet(), fresh.enabledGroups)
        assertTrue(fresh.disabledGroups.isEmpty())
        assertTrue(fresh.notificationBlocked.isEmpty())
        assertEquals(ThemeMode.System, fresh.theme)
    }

    @Test fun `healthy settings file is preserved untouched`() = runBlocking {
        val file = tempStoreFile("settings-healthy")
        withSettingsStore(file) { repo ->
            repo.setTheme(ThemeMode.Dark)
            repo.setDefaultPreset(PermissionPreset.Ask)
            repo.setGroupEnabled(ToolGroup.Browser, false)
            repo.setNotificationBlocked(setOf("com.bank.app"))
            repo.setModel("", "deepseek-reasoner")
            repo.setAllowExternalApps(true)
        }

        val reloaded = withSettingsStore(file) { repo -> repo.current() }
        assertEquals(ThemeMode.Dark, reloaded.theme)
        assertEquals(PermissionPreset.Ask, reloaded.defaultPreset)
        assertEquals(setOf(ToolGroup.Browser), reloaded.disabledGroups)
        assertEquals(ToolGroup.entries.toSet() - ToolGroup.Browser, reloaded.enabledGroups)
        assertEquals(setOf("com.bank.app"), reloaded.notificationBlocked)
        assertEquals("deepseek-reasoner", reloaded.model)
        assertTrue(reloaded.allowExternalApps)
    }

    @Test fun `ordinary settings IOException is not swallowed or overwritten`() = runBlocking {
        val dir = tempStoreFile("settings-io-dir").apply { mkdirs() }
        val sentinel = File(dir, "keep.txt").apply { writeText("keep") }

        try {
            withSettingsStore(dir) { repo -> repo.current() }
            fail("Expected IOException when DataStore path is a directory")
        } catch (e: IOException) {
            assertFalse("Ordinary I/O error must not be treated as CorruptionException", e is CorruptionException)
        }
        assertTrue(dir.isDirectory)
        assertEquals("keep", sentinel.readText())
    }

    @Test fun `wildcard notification triggers hide content and block keyword matching after corruption`() = runBlocking {
        val file = tempStoreFile("settings-notif-guard")
        file.writeBytes(byteArrayOf(0x0f))
        val recovered = withSettingsStore(file) { repo -> repo.current() }

        val bankNotif = DeviceEvent.Notification("com.bank.app", "Bank Alert", "OTP 123456")
        val wildcard = Trigger.Notification(packageName = null, keyword = null)
        val wildcardKeyword = Trigger.Notification(packageName = null, keyword = "123456")
        val appBound = Trigger.Notification(packageName = "com.bank.app", keyword = "123456")

        // After corruption recovery (Notifications group disabled), wildcard rules must not read or match content.
        assertFalse(canReadNotificationContent(wildcard, bankNotif.packageName, recovered))
        val hiddenDesc = describeNotificationEvent(wildcard, bankNotif, recovered)
        assertFalse(hiddenDesc.contains("Bank Alert"))
        assertFalse(hiddenDesc.contains("123456"))
        assertTrue(hiddenDesc.contains("turned off"))
        assertFalse(matchesNotificationTrigger(wildcardKeyword, bankNotif, recovered))

        // Explicit app-bound rule still represents user consent for that specific package.
        assertTrue(canReadNotificationContent(appBound, bankNotif.packageName, recovered))
        assertTrue(matchesNotificationTrigger(appBound, bankNotif, recovered))
        assertTrue(describeNotificationEvent(appBound, bankNotif, recovered).contains("OTP 123456"))

        // Healthy settings with Notifications enabled still honor notificationBlocked for wildcard rules.
        val healthy = Settings(notificationBlocked = setOf("com.bank.app"))
        assertFalse(canReadNotificationContent(wildcard, "com.bank.app", healthy))
        assertFalse(matchesNotificationTrigger(wildcardKeyword, bankNotif, healthy))
        val blockedDesc = describeNotificationEvent(wildcard, bankNotif, healthy)
        assertFalse(blockedDesc.contains("123456"))
        assertTrue(blockedDesc.contains("user blocked"))

        val chatNotif = DeviceEvent.Notification("com.example.chat", "Alice", "hello 123456")
        assertTrue(canReadNotificationContent(wildcard, "com.example.chat", healthy))
        assertTrue(matchesNotificationTrigger(wildcardKeyword, chatNotif, healthy))
        assertTrue(describeNotificationEvent(wildcard, chatNotif, healthy).contains("hello 123456"))
    }

    @Test fun `corrupt remote_hosts recovers cleanly without touching conversations, settings, or secrets`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val secrets = SecretStore(app)
        val remoteFile = app.preferencesDataStoreFile("remote_hosts")
        remoteFile.parentFile!!.mkdirs()
        val invalid = byteArrayOf(0x0f)
        remoteFile.writeBytes(invalid)

        val database = app.getDatabasePath("dsh.db").apply { parentFile!!.mkdirs(); writeText("database sentinel") }
        val session = File(app.filesDir, "dsh-home/sessions/remote.jsonl").apply { parentFile!!.mkdirs(); writeText("remote session sentinel") }
        val settingsSibling = app.preferencesDataStoreFile("settings").apply { parentFile!!.mkdirs(); writeText("settings sentinel") }
        val secretFile = File(app.noBackupFilesDir, "secret-remote-h1-password.key").apply { parentFile!!.mkdirs(); writeText("encrypted sentinel") }

        val store = RemoteHostStore(app, secrets)
        assertTrue(store.all().isEmpty())
        assertNull(store.workspace.first())
        assertFalse(remoteFile.readBytes().contentEquals(invalid))

        val host = RemoteHost(id = "h1", name = "Dev", host = "10.0.0.2", user = "dev")
        store.save(host, RemoteSecrets())
        store.setWorkspace("h1")
        assertEquals(listOf(host), store.all())
        assertEquals("h1", store.workspace.first())

        assertEquals("database sentinel", database.readText())
        assertEquals("remote session sentinel", session.readText())
        assertEquals("settings sentinel", settingsSibling.readText())
        assertEquals("encrypted sentinel", secretFile.readText())
    }

    @Test fun `healthy remote_hosts persists and ordinary IOException is not swallowed`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val secrets = SecretStore(app)
        val file = tempStoreFile("remote-healthy")
        val host = RemoteHost(id = "h1", name = "Box", host = "192.168.1.5", user = "alice", hostKey = "ssh-ed25519 AAAA", hostKeyFingerprint = "SHA256:abc")

        withRemoteStore(file, secrets) { store ->
            store.save(host, RemoteSecrets())
            store.setWorkspace(host.id)
        }
        val (reloadedHosts, reloadedWs) = withRemoteStore(file, secrets) { store ->
            store.all() to store.workspace.first()
        }
        assertEquals(listOf(host), reloadedHosts)
        assertEquals("h1", reloadedWs)

        val dir = tempStoreFile("remote-io-dir").apply { mkdirs() }
        val sentinel = File(dir, "keep.txt").apply { writeText("keep") }
        try {
            withRemoteStore(dir, secrets) { store -> store.all() }
            fail("Expected IOException when remote_hosts DataStore path is a directory")
        } catch (e: IOException) {
            assertFalse("Ordinary I/O error must not be treated as CorruptionException", e is CorruptionException)
        }
        assertTrue(dir.isDirectory)
        assertEquals("keep", sentinel.readText())
    }

    @Test fun `every preferencesDataStore in main sources configures a corruptionHandler`() {
        val root = File("src/main/java/io/github/jackwener/dsh")
        assertTrue("run from the app module: ${root.absolutePath}", root.isDirectory)
        val comments = Regex("""/\*[\s\S]*?\*/|//[^\n]*""")
        val callStart = Regex("""\b(preferencesDataStore|PreferenceDataStoreFactory\.create(?:WithPath)?|DataStoreFactory\.create)\s*\(""")
        val nonNullHandler = Regex("""\bcorruptionHandler\s*=\s*(?!null\b)\S""")
        var totalCalls = 0
        val missing = mutableListOf<String>()

        root.walk().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            val src = comments.replace(f.readText(), "")
            callStart.findAll(src).forEach { m ->
                totalCalls++
                var depth = 0
                var i = m.range.last
                while (i < src.length) {
                    when (src[i]) {
                        '(' -> depth++
                        ')' -> {
                            depth--
                            if (depth == 0) break
                        }
                    }
                    i++
                }
                val args = src.substring(m.range.last, (i + 1).coerceAtMost(src.length))
                if (!nonNullHandler.containsMatchIn(args)) {
                    missing += "${f.relativeTo(root).invariantSeparatorsPath}: ${m.value}..."
                }
            }
        }
        assertTrue("expected DataStore factories in main sources", totalCalls >= 2)
        assertEquals("DataStore definitions missing non-null corruptionHandler", emptyList<String>(), missing)
    }
}
