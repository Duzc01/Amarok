package deltazero.amarok.core

import android.Manifest
import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import deltazero.amarok.QuickHideService
import deltazero.amarok.core.Hider.Action.HIDE
import deltazero.amarok.core.Hider.Action.UNHIDE
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class QuickHideControllerTest {
  private val context = ApplicationProvider.getApplicationContext<Application>()
  private val repo = HiderStateRepository(context)
  private val settings = SettingsRepository(context)

  // Robolectric can reuse the process-wide DataStore delegates across test classes.
  @After
  fun clearQuickHideFixtures() {
    runBlocking {
      settings.setQuickHideService(false)
      repo.setManagedFolders(emptySet())
      repo.setManagedApps(emptySet())
    }
  }

  @Test
  fun serviceRunsUntilLastVisibleAppWithoutAShortcutIsHidden() = runBlocking {
    withTimeout(15000) {
      settings.load()
      settings.setQuickHideService(true)
      settings.settings.first { it.quickHideService }
      val apps = setOf("pinned", "one", "two")
      repo.setManagedApps(apps)
      repo.setShortcut("pinned", true)
      repo.setHiddenApps(apps)
      repo.setManagedFolders(setOf("/folder"))
      repo.setHiddenFolders(setOf("/folder"))
      repo.load()
      val hider = HiderController(context, settings, repo, ActivityRepository(context))
      hider.init()
      val app = shadowOf(context)
      app.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
      val main = shadowOf(Looper.getMainLooper())
      val quickHide = QuickHideController(context, settings, hider, repo)
      quickHide.init()
      assertFalse(quickHide.currentShouldRun())

      awaitMain(hider.processApps(context, setOf("pinned"), UNHIDE))
      awaitMain(hider.processAll(context, UNHIDE, Hider.Scope.FILES))
      main.idleFor(300, TimeUnit.MILLISECONDS)
      assertFalse(quickHide.currentShouldRun())
      assertNull(app.nextStartedService)

      awaitMain(hider.processApps(context, setOf("one"), UNHIDE))
      repo.hasVisibleAppWithoutShortcut.first { it }
      main.idleFor(300, TimeUnit.MILLISECONDS)
      assertTrue(quickHide.currentShouldRun())
      assertEquals(QuickHideService::class.java.name, app.nextStartedService?.component?.className)
      quickHide.onServiceCreated()
      awaitMain(hider.processAll(context, UNHIDE, Hider.Scope.APPS))
      awaitMain(hider.processApps(context, setOf("one"), HIDE))
      main.idleFor(300, TimeUnit.MILLISECONDS)
      assertTrue(quickHide.currentShouldRun())
      assertNull(app.nextStoppedService)
      val reloaded = HiderStateRepository(context).apply { load() }
      assertTrue(reloaded.hasVisibleAppWithoutShortcut.value)

      awaitMain(hider.processApps(context, setOf("two"), HIDE))
      repo.hasVisibleAppWithoutShortcut.first { !it }
      assertFalse(quickHide.currentShouldRun())
      main.idleFor(300, TimeUnit.MILLISECONDS)
      assertEquals(QuickHideService::class.java.name, app.nextStoppedService?.component?.className)
      quickHide.onServiceDestroyed()
      assertNull(app.nextStartedService)
    }
  }

  @Test
  fun shortcutEditsAndManagedListChangesReevaluateQuickHide() = runBlocking {
    withTimeout(10000) {
      settings.setQuickHideService(false)
      settings.load()
      repo.setManagedApps(emptySet())
      repo.load()
      val hider = HiderController(context, settings, repo, ActivityRepository(context))
      val quickHide = QuickHideController(context, settings, hider, repo)
      assertFalse(repo.hasVisibleAppWithoutShortcut.value)
      repo.mergeConfig(setOf("a", "b"), setOf("a", "b"), emptySet())
      repo.launchOptions.first { it.shortcuts.size == 2 }
      assertFalse(repo.hasVisibleAppWithoutShortcut.value)
      repo.setShortcut("b", false)
      repo.hasVisibleAppWithoutShortcut.first { it }
      assertFalse(quickHide.currentShouldRun())
      settings.setQuickHideService(true)
      settings.settings.first { it.quickHideService }
      assertTrue(quickHide.currentShouldRun())
      repo.setShortcut("b", true)
      repo.hasVisibleAppWithoutShortcut.first { !it }
      assertFalse(quickHide.currentShouldRun())
      repo.addManagedApp("c")
      repo.hasVisibleAppWithoutShortcut.first { it }
      repo.removeManagedApp("c")
      repo.hasVisibleAppWithoutShortcut.first { !it }
      assertFalse(quickHide.currentShouldRun())
    }
  }

  private suspend fun awaitMain(job: Job) {
    while (!job.isCompleted) {
      shadowOf(Looper.getMainLooper()).idle()
      delay(1)
    }
    assertFalse(job.isCancelled)
  }
}
