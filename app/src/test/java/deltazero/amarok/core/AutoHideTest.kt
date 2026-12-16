package deltazero.amarok.core

import android.app.Application
import android.content.Context
import android.os.Looper
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import deltazero.amarok.utils.AutoHideUtil
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class AutoHideTest {
  private val context: Context = ApplicationProvider.getApplicationContext()
  private val repo = HiderStateRepository(context)
  private val settings =
    SettingsSnapshot(quickHideService = true, autoHide = true, autoHideDelay = 5)

  @Test
  fun individualRevealsShareOneScreenOffDelayAndAreHiddenTogether() = runBlocking {
    withTimeout(10000) {
      val preferences = SettingsRepository(context)
      preferences.load()
      repo.load()
      val managed = setOf("shortcut", "dialer", "panel", "untouched")
      repo.setManagedApps(managed)
      repo.setShortcut("shortcut", true)
      repo.setDialCodeTag("dialer", "tag")
      repo.updateHidden(HiderStateRepository.Target.APP, managed, Hider.Action.HIDE)
      repo.hiddenApps.first { it == managed }
      val options =
        repo.launchOptions.first { it.target("tag") != null && it.shortcuts.isNotEmpty() }
      val controller = HiderController(context, preferences, repo, ActivityRepository(context))
      controller.init()
      assertNull(AutoHideUtil.request(settings, controller))

      // All three entry points use the single-app UNHIDE operation.
      for (pkg in
        listOf(options.shortcuts.single(), checkNotNull(options.target("tag")), "panel")) {
        val reveal = controller.processApps(context, setOf(pkg), Hider.Action.UNHIDE)
        // Screen off can arrive while the reveal is still being committed.
        assertNotNull(AutoHideUtil.request(settings, controller))
        awaitOnMain { reveal.join() }
        assertFalse(pkg in repo.hiddenApps.value)
        val work = checkNotNull(AutoHideUtil.request(settings, controller))
        assertEquals(TimeUnit.MINUTES.toMillis(5), work.workSpec.initialDelay)
      }
      assertEquals(setOf("untouched"), repo.hiddenApps.value)
      assertEquals(
        0L,
        AutoHideUtil.request(settings.copy(autoHideDelay = 0), controller)!!.workSpec.initialDelay,
      )

      val power = shadowOf(context.getSystemService(PowerManager::class.java))
      power.turnScreenOn(true)
      AutoHideUtil.hideIfNeeded(context, settings, controller)
      assertTrue(controller.hasHideTargets())
      assertTrue(controller.appActions.value.isEmpty())

      power.turnScreenOn(false)
      val disabled = settings.copy(autoHide = false)
      assertNull(AutoHideUtil.request(disabled, controller))
      AutoHideUtil.hideIfNeeded(context, disabled, controller)
      assertEquals(setOf("untouched"), repo.hiddenApps.value)

      awaitOnMain { AutoHideUtil.hideIfNeeded(context, settings, controller) }
      assertEquals(managed, repo.hiddenApps.value)
      assertNull(AutoHideUtil.request(settings, controller))
    }
  }

  // The controller posts back to Android's main looper after DataStore and hider IO.
  private suspend fun awaitOnMain(block: suspend () -> Unit) =
    kotlinx.coroutines.coroutineScope {
      val job = async { block() }
      while (!job.isCompleted) {
        shadowOf(Looper.getMainLooper()).idle()
        delay(1)
      }
      job.await()
    }
}
