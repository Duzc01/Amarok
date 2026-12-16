package deltazero.amarok.core

import android.app.Application
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.test.core.app.ApplicationProvider
import deltazero.amarok.R
import deltazero.amarok.apphider.AppHiderMode
import deltazero.amarok.calendar.CalendarEvent
import deltazero.amarok.calendar.Reminder
import deltazero.amarok.calendar.Repeat
import deltazero.amarok.filehider.FileHiderMode
import deltazero.amarok.utils.ConfigPorter
import deltazero.amarok.utils.DialCodeKey
import deltazero.amarok.utils.SecurityUtil
import deltazero.amarok.utils.UpdateUtil
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ConfigBackupTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun portableDialCodeRoundTripsAndPreservesUniqueness() = runBlocking {
    withTimeout(10000) {
      val tag = DialCodeKey.createPortableTag("0012")
      assertNotNull(tag)
      assertTrue(DialCodeKey.isPortable(tag))
      assertTrue(DialCodeKey.matches("0012", tag))
      assertFalse(DialCodeKey.matches("0013", tag))
      assertFalse(DialCodeKey.isPortable("legacy-hmac-tag"))
      assertFalse(DialCodeKey.isPortable("p1:bad:tag"))

      val repo = HiderStateRepository(context)
      repo.load()
      repo.setManagedApps(setOf("pkg.one", "pkg.two"))
      assertEquals(0, repo.setDialCode("pkg.one", "0012"))
      assertEquals(R.string.dial_code_taken, repo.setDialCode("pkg.two", "0012"))
      assertEquals(0, repo.setDialCode("pkg.two", "987654"))

      val options = repo.launchOptions.first { "pkg.two" in it.tags }
      assertEquals("pkg.one", options.targetForCode("0012"))
      assertEquals("pkg.two", options.targetForCode("987654"))
      assertNull(options.targetForCode("1111"))
    }
  }

  @Test
  fun fullExportAndImportPreservesSettingsDialCodesAndCalendarEventsWithoutHideIcon() {
    val folder = File(context.cacheDir, "vault_export_test").apply { mkdirs() }
    val portableA = DialCodeKey.createPortableTag("4321")!!
    val snapshot =
      SettingsSnapshot(
        appHiderMode = AppHiderMode.SHIZUKU,
        fileHiderMode = FileHiderMode.OBFUSCATE,
        obfuscateFileHeader = true,
        obfuscateTextFile = true,
        obfuscateTextFileEnhanced = false,
        xHideEnabled = true,
        disableOnlyWithXHide = true,
        password = "hash-value",
        biometricAuth = true,
        lockTrigger = LockTrigger.APP_BACKGROUND,
        disguise = true,
        hideAmarokIcon = true, // Must never be exported
        hideFromRecents = true,
        blockScreenshots = true,
        disableSecurityWhenUnhidden = true,
        disableToasts = true,
        quickHideService = true,
        panicButton = true,
        panicButtonColor = 0xFF112233.toInt(),
        panicButtonY = 480,
        panicButtonLeftEdge = true,
        autoHide = true,
        autoHideDelay = 5,
        intentApi = IntentApiSettings(enabled = true, key = "secret-api-key"),
        shellCommands =
          listOf(
            ShellCommand(
              id = "cmd-1",
              trigger = CommandTrigger.HIDE_FINISHED,
              command = "echo hidden",
              allowExternal = true,
            )
          ),
        dynamicColor = false,
        darkTheme = AppCompatDelegate.MODE_NIGHT_YES,
        invertTileColor = true,
        updateChannel = UpdateUtil.UpdateChannel.BETA,
        autoUpdate = false,
      )
    val event =
      CalendarEvent(
        id = "ev-1",
        title = "Dentist",
        date = LocalDate.of(2026, 12, 20),
        start = LocalTime.of(10, 0),
        end = LocalTime.of(11, 0),
        repeat = Repeat.WEEKLY,
        reminder = Reminder.AT_START,
      )

    val json =
      ConfigPorter.buildExportJson(
        managedApps = setOf("pkg.a", "pkg.b"),
        shortcuts = setOf("pkg.a"),
        managedFolders = setOf(folder.path),
        dialCodeTags = mapOf("pkg.a" to portableA, "pkg.b" to "legacy-non-portable"),
        settings = snapshot,
        calendarEvents = listOf(event),
      )

    assertEquals(ConfigPorter.CURRENT_VERSION, json.getInt("version"))
    assertFalse(json.getJSONObject("settings").has("hideAmarokIcon"))
    assertTrue(json.getJSONObject("dialCodes").has("pkg.a"))
    assertFalse(json.getJSONObject("dialCodes").has("pkg.b"))

    val parsedSettings = ConfigPorter.parseSettings(json)!!
    assertEquals(AppHiderMode.SHIZUKU, parsedSettings.appHiderMode)
    assertEquals(FileHiderMode.OBFUSCATE, parsedSettings.fileHiderMode)
    assertEquals(true, parsedSettings.obfuscateFileHeader)
    assertEquals(true, parsedSettings.obfuscateTextFile)
    assertEquals(false, parsedSettings.obfuscateTextFileEnhanced)
    assertEquals(true, parsedSettings.xHideEnabled)
    assertEquals(true, parsedSettings.disableOnlyWithXHide)
    assertEquals("hash-value", parsedSettings.password)
    assertTrue(parsedSettings.hasPassword)
    assertEquals(true, parsedSettings.biometricAuth)
    assertEquals(LockTrigger.APP_BACKGROUND, parsedSettings.lockTrigger)
    assertEquals(true, parsedSettings.disguise)
    assertEquals(true, parsedSettings.hideFromRecents)
    assertEquals(true, parsedSettings.blockScreenshots)
    assertEquals(true, parsedSettings.disableSecurityWhenUnhidden)
    assertEquals(true, parsedSettings.disableToasts)
    assertEquals(true, parsedSettings.quickHideService)
    assertEquals(true, parsedSettings.panicButton)
    assertEquals(0xFF112233.toInt(), parsedSettings.panicButtonColor)
    assertEquals(480, parsedSettings.panicButtonY)
    assertEquals(true, parsedSettings.panicButtonLeftEdge)
    assertEquals(true, parsedSettings.autoHide)
    assertEquals(5, parsedSettings.autoHideDelay)
    assertEquals(true, parsedSettings.intentApiEnabled)
    assertEquals("secret-api-key", parsedSettings.intentApiKey)
    assertEquals(1, parsedSettings.shellCommands?.size)
    assertEquals("echo hidden", parsedSettings.shellCommands?.first()?.command)
    assertEquals(false, parsedSettings.dynamicColor)
    assertEquals(AppCompatDelegate.MODE_NIGHT_YES, parsedSettings.darkTheme)
    assertEquals(true, parsedSettings.invertTileColor)
    assertEquals(UpdateUtil.UpdateChannel.BETA, parsedSettings.updateChannel)
    assertEquals(false, parsedSettings.autoUpdate)

    val parsedData =
      ConfigPorter.parseData(
        json = json,
        managed = emptySet(),
        shortcuts = emptySet(),
        folders = emptySet(),
        existingDialTags = emptyMap(),
      ) {
        it == "pkg.a"
      }
    assertEquals(setOf("pkg.a"), parsedData.hideImported)
    assertEquals(setOf("pkg.b"), parsedData.hideSkipped)
    assertEquals(setOf("pkg.a"), parsedData.scImported)
    assertEquals(mapOf("pkg.a" to portableA), parsedData.dialCodesImported)
    assertTrue(DialCodeKey.matches("4321", parsedData.dialCodesImported["pkg.a"]))
    assertEquals(setOf(folder.canonicalPath), parsedData.fileImported)
    assertEquals(listOf(event), parsedData.calendarEvents)
  }

  @Test
  fun pendingImportStateSurvivesJsonRoundTripAndSuppressesBackgroundLock() = runBlocking {
    withTimeout(10000) {
      val backup =
        ConfigPorter.buildExportJson(
          managedApps = setOf("pkg.a"),
          shortcuts = emptySet(),
          managedFolders = emptySet(),
        )
      val original =
        ConfigImportCoordinator.PendingImport(
          stage = ConfigImportCoordinator.Stage.STORAGE_VERIFY,
          backup = backup,
          settingsAppliedCount = 12,
          notes = mutableListOf("Storage permission: granted"),
        )
      val restored = ConfigImportCoordinator.PendingImport.fromJson(original.toJson())
      assertEquals(ConfigImportCoordinator.Stage.STORAGE_VERIFY, restored.stage)
      assertEquals(12, restored.settingsAppliedCount)
      assertEquals(listOf("Storage permission: granted"), restored.notes)

      val settingsRepo = SettingsRepository(context)
      settingsRepo.load()
      settingsRepo.setPassword("pw-hash")
      settingsRepo.setLockTrigger(LockTrigger.APP_BACKGROUND)
      settingsRepo.settings.first { it.password == "pw-hash" && it.lockTrigger == LockTrigger.APP_BACKGROUND }

      SecurityUtil.unlock()
      SecurityUtil.suppressLockTriggers = true
      try {
        SecurityUtil.onTrigger(LockTrigger.APP_BACKGROUND, settingsRepo)
        assertFalse(SecurityUtil.isUnlockRequired(settingsRepo))
      } finally {
        SecurityUtil.suppressLockTriggers = false
      }
      SecurityUtil.onTrigger(LockTrigger.APP_BACKGROUND, settingsRepo)
      assertTrue(SecurityUtil.isUnlockRequired(settingsRepo))
    }
  }
}
