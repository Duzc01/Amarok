package deltazero.amarok

import android.app.Activity
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import deltazero.amarok.receivers.DialerReceiver
import deltazero.amarok.ui.DialerLaunchActivity
import deltazero.amarok.ui.MainActivity
import deltazero.amarok.ui.ShortcutLaunchActivity
import deltazero.amarok.utils.SecurityUtil
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
// A separate SDK sandbox keeps real app initialization out of the manifest-only tests.
@Config(application = AmarokApplication::class, sdk = [36])
class LockedDialerLaunchTest {
  private val app = ApplicationProvider.getApplicationContext<AmarokApplication>()
  private val repo = app.hiderStateRepo
  private val settings = app.settingsRepo
  private val main = shadowOf(Looper.getMainLooper())
  private val keyguard = shadowOf(app.getSystemService(KeyguardManager::class.java))
  private val target = "test.dial"
  private val apps = setOf(target, "test.other")

  @Before
  fun prepare() {
    runBlocking {
      withTimeout(10000) {
        settings.setPassword("test-lock")
        settings.setDisableSecurityWhenUnhidden(false)
        settings.setDisguise(true)
        settings.settings.first {
          it.password != null && it.disguise && !it.disableSecurityWhenUnhidden
        }
        SecurityUtil.lockAndDisguise()
        repo.setManagedApps(apps)
        repo.setHiddenApps(apps)
        assertEquals(0, repo.setDialCode(target, "0012"))
        repo.hiddenApps.first { it == apps }
        repo.launchOptions.first { target in it.tags }
      }
    }
  }

  @After
  fun cleanup() {
    keyguard.setKeyguardLocked(false)
    runBlocking {
      repo.setManagedApps(emptySet())
      settings.setPassword(null)
      settings.setDisguise(false)
    }
  }

  private fun dial(code: String): Intent? {
    val broadcast =
      Intent("android.telephony.action.SECRET_CODE", Uri.parse("android_secret_code://$code"))
        .setClass(app, DialerReceiver::class.java)
    app.sendBroadcast(broadcast)
    main.idle()
    return shadowOf(app).nextStartedActivity
  }

  @Test
  fun matchingCodeLaunchesOnlyItsAppAndLeavesAmarokLocked() = runBlocking {
    settings.setDisguise(false)
    withTimeout(10000) { settings.settings.first { !it.disguise } }
    verifyDirectLaunch()
  }

  @Test
  fun matchingCodeLeavesCalendarDisguiseInPlace() = runBlocking {
    verifyDirectLaunch()
    assertTrue(SecurityUtil.isDisguiseNeeded(settings))
  }

  private fun shortcutIntent() =
    Intent(app, ShortcutLaunchActivity::class.java)
      .setAction(Intent.ACTION_VIEW)
      .putExtra(ShortcutLaunchActivity.EXTRA_TARGET_PACKAGE, target)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

  @Test
  fun existingPinnedShortcutLeavesAmarokLocked() = runBlocking {
    settings.setDisguise(false)
    withTimeout(10000) { settings.settings.first { !it.disguise } }
    enableShortcut()
    verifyLaunch(
      ShortcutLaunchActivity::class.java,
      shortcutIntent().addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK),
    )
  }

  @Test
  fun pinnedShortcutDirectlyOpensOnlyItsTargetWhileLockedAndDisguised() = runBlocking {
    enableShortcut()
    verifyLaunch(ShortcutLaunchActivity::class.java, shortcutIntent())
    assertTrue(SecurityUtil.isDisguiseNeeded(settings))
  }

  private suspend fun enableShortcut() {
    repo.setShortcut(target, true)
    withTimeout(10000) { repo.launchOptions.first { target in it.shortcuts } }
  }

  @Test
  fun shortcutDoesNotOpenAmarokOrRevealAnAppWhenDisabledOrDeviceLocked() = runBlocking {
    fun verifyRejected(intent: Intent = shortcutIntent()) {
      val activity = Robolectric.buildActivity(ShortcutLaunchActivity::class.java, intent).setup()
      try {
        assertTrue(activity.get().isFinishing)
        assertNull(shadowOf(app).nextStartedActivity)
        assertEquals(apps, repo.hiddenApps.value)
      } finally {
        activity.pause().stop().destroy()
      }
    }
    verifyRejected()
    enableShortcut()
    verifyRejected(shortcutIntent().setAction(Intent.ACTION_MAIN))
    verifyRejected(shortcutIntent().addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
    keyguard.setKeyguardLocked(true)
    verifyRejected()
  }

  private suspend fun verifyDirectLaunch() {
    val direct = checkNotNull(dial("0012"))
    assertEquals(DialerLaunchActivity::class.java.name, direct.component?.className)
    verifyLaunch(DialerLaunchActivity::class.java, direct)
  }

  private suspend fun <T : Activity> verifyLaunch(entry: Class<T>, intent: Intent) {
    val launcher = ComponentName(target, "$target.Main")
    val pm = shadowOf(app.packageManager)
    pm.addActivityIfNotPresent(launcher).exported = true
    pm.addIntentFilterForActivity(
      launcher,
      IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
    )
    val activity = Robolectric.buildActivity(entry, intent).setup()
    try {
      val started =
        withTimeout(10000) {
          while (shadowOf(app).peekNextStartedActivity() == null) {
            main.idle()
            delay(1)
          }
          shadowOf(app).nextStartedActivity
        }
      assertEquals(launcher, started.component)
      assertEquals(apps - target, repo.hiddenApps.value)
      assertTrue(SecurityUtil.isUnlockRequired(settings))
      assertTrue(activity.get().isFinishing)
      assertNull(shadowOf(app).nextStartedActivity)
    } finally {
      activity.pause().stop().destroy()
    }
  }

  @Test
  fun wrongCodeAndDeviceLockCannotRevealAppsAndReservedCodeStillOpensAmarok() {
    assertNull(dial("1234"))
    keyguard.setKeyguardLocked(true)
    assertNull(dial("0012"))
    keyguard.setKeyguardLocked(false)
    assertEquals(MainActivity::class.java.name, dial("262765")?.component?.className)
    assertEquals(apps, repo.hiddenApps.value)
  }

  @Test
  fun expiredLaunchFinishesWithoutShowingAmarok() {
    val intent = checkNotNull(dial("0012"))
    intent.putExtra(DialerReceiver.EXTRA_LAUNCH_TIME, SystemClock.elapsedRealtime() - 60_001L)
    val activity = Robolectric.buildActivity(DialerLaunchActivity::class.java, intent).setup()
    try {
      assertTrue(activity.get().isFinishing)
      assertNull(shadowOf(app).nextStartedActivity)
      assertEquals(apps, repo.hiddenApps.value)
    } finally {
      activity.pause().stop().destroy()
    }
  }
}
