package deltazero.amarok

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import deltazero.amarok.core.Hider
import deltazero.amarok.core.HiderStateRepository.Target
import deltazero.amarok.receivers.DialerReceiver
import deltazero.amarok.ui.DialerLaunchActivity
import deltazero.amarok.ui.ShortcutLaunchActivity
import deltazero.amarok.utils.DialCodeKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@RunWith(RobolectricTestRunner::class)
@Config(
  application = AmarokApplication::class,
  sdk = [35],
  shadows = [SingleAppLaunchTest.TestKey::class],
)
class SingleAppLaunchTest {
  @Implements(value = DialCodeKey::class, isInAndroidSdk = false)
  class TestKey {
    companion object {
      @JvmStatic
      @Implementation
      fun tag(code: String, createKey: Boolean): String? =
        if (code == "0012" && !createKey) "digest" else null
    }
  }

  @Test
  fun dialerAndShortcutEachRevealOnlyTheirTargetBeforeLaunching() = runBlocking {
    withTimeout(10000) {
      val app = ApplicationProvider.getApplicationContext<AmarokApplication>()
      val repo = app.hiderStateRepo
      val pm = shadowOf(app.packageManager)
      val main = shadowOf(Looper.getMainLooper())
      val apps = setOf("test.dial", "test.shortcut", "test.other")
      for (pkg in apps) {
        val launcher = ComponentName(pkg, "$pkg.Main")
        pm.addActivityIfNotPresent(launcher).exported = true
        pm.addIntentFilterForActivity(
          launcher,
          IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
        )
      }
      repo.setManagedApps(apps)
      repo.setShortcut("test.shortcut", true)
      repo.setDialCodeTag("test.dial", "digest")
      repo.updateHidden(Target.APP, apps, Hider.Action.HIDE)
      repo.hiddenApps.first { it == apps }
      repo.launchOptions.first { it.target("digest") != null }
      val broadcast =
        Intent("android.telephony.action.SECRET_CODE", Uri.parse("android_secret_code://0012"))
          .setClass(app, DialerReceiver::class.java)
      app.sendBroadcast(broadcast)
      main.idle()
      val direct = checkNotNull(shadowOf(app).nextStartedActivity)
      assertEquals(DialerLaunchActivity::class.java.name, direct.component?.className)
      assertEquals(apps, repo.hiddenApps.value)
      val dialer = Robolectric.buildActivity(DialerLaunchActivity::class.java, direct).setup()
      while (!dialer.get().isFinishing) {
        main.idle()
        delay(1)
      }
      assertEquals("test.dial", shadowOf(app).nextStartedActivity.component?.packageName)
      assertEquals(apps - "test.dial", repo.hiddenApps.value)
      dialer.pause().stop().destroy()
      val shortcut =
        Intent(app, ShortcutLaunchActivity::class.java)
          .putExtra(ShortcutLaunchActivity.EXTRA_TARGET_PACKAGE, "test.shortcut")
      val pinned = Robolectric.buildActivity(ShortcutLaunchActivity::class.java, shortcut).setup()
      while (!pinned.get().isFinishing) {
        main.idle()
        delay(1)
      }
      assertEquals("test.shortcut", shadowOf(app).nextStartedActivity.component?.packageName)
      assertEquals(setOf("test.other"), repo.hiddenApps.value)
      pinned.pause().stop().destroy()
      Unit
    }
  }
}
