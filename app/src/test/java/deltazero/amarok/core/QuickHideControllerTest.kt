package deltazero.amarok.core

import android.Manifest
import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import deltazero.amarok.QuickHideService
import deltazero.amarok.core.Hider.Action.HIDE
import deltazero.amarok.core.Hider.Action.UNHIDE
import deltazero.amarok.core.HiderStateRepository.Target
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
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
class QuickHideControllerTest {
  private val context = ApplicationProvider.getApplicationContext<Application>()
  private val repo = HiderStateRepository(context)
  private val settings = SettingsRepository(context)

  @Test
  fun onlyBulkRevealEnablesQuickHideAndAnyAppHideClearsIt() = runBlocking {
    withTimeout(15000) {
      settings.load()
      settings.setQuickHideService(true)
      settings.settings.first { it.quickHideService }
      repo.load()
      val apps = setOf("one", "two")
      repo.setManagedApps(apps)
      repo.setHiddenApps(apps)
      repo.setManagedFolders(setOf("/folder"))
      repo.setHiddenFolders(setOf("/folder"))
      repo.hiddenApps.first { it == apps }
      repo.hiddenFolders.first { it.isNotEmpty() }
      val hider = HiderController(context, settings, repo, ActivityRepository(context))
      hider.init()
      val app = shadowOf(context)
      app.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
      val main = shadowOf(Looper.getMainLooper())
      val quickHide = QuickHideController(context, settings, hider, repo)
      quickHide.init()
      assertFalse(quickHide.currentShouldRun())

      // Individually opening even the last app must not start the service.
      for (pkg in apps) {
        val reveal = hider.processApps(context, setOf(pkg), UNHIDE)
        assertFalse(quickHide.currentShouldRun())
        awaitMain(reveal)
        assertFalse(quickHide.currentShouldRun())
      }
      assertTrue(repo.hiddenApps.value.isEmpty())
      awaitMain(hider.processAll(context, UNHIDE, Hider.Scope.FILES))
      assertFalse(quickHide.currentShouldRun())

      main.idleFor(300, TimeUnit.MILLISECONDS)
      assertNull(app.nextStartedService)
      awaitMain(hider.processApps(context, setOf("one"), HIDE))
      awaitMain(hider.processAll(context, UNHIDE, Hider.Scope.APPS))
      repo.appsRevealedTogether.first { it }
      assertTrue(quickHide.currentShouldRun())
      main.idleFor(300, TimeUnit.MILLISECONDS)
      assertEquals(QuickHideService::class.java.name, app.nextStartedService?.component?.className)
      quickHide.onServiceCreated()
      awaitMain(hider.processAll(context, HIDE, Hider.Scope.FILES))
      assertTrue(quickHide.currentShouldRun())
      val reloaded = HiderStateRepository(context).apply { load() }
      assertTrue(reloaded.appsRevealedTogether.value)

      awaitMain(hider.processApps(context, setOf("two"), HIDE))
      repo.appsRevealedTogether.first { !it }
      assertFalse(quickHide.currentShouldRun())
      main.idleFor(300, TimeUnit.MILLISECONDS)
      assertEquals(QuickHideService::class.java.name, app.nextStoppedService?.component?.className)
      quickHide.onServiceDestroyed()
      assertNull(app.nextStartedService)
      awaitMain(hider.processAll(context, UNHIDE))
      repo.appsRevealedTogether.first { it }
      assertTrue(quickHide.currentShouldRun())
      settings.setQuickHideService(false)
      settings.settings.first { !it.quickHideService }
      assertFalse(quickHide.currentShouldRun())
    }
  }

  @Test
  fun emptyListPartialResultsAndOneShortcutCannotEnableQuickHide() = runBlocking {
    withTimeout(10000) {
      repo.load()
      repo.setManagedApps(setOf("a", "b"))
      repo.setHiddenApps(setOf("a", "b"))
      repo.updateHidden(Target.APP, setOf("a"), UNHIDE, bulk = true)
      repo.hiddenApps.first { it == setOf("b") }
      assertFalse(repo.appsRevealedTogether.value)
      repo.setManagedApps(setOf("b"))
      repo.updateHidden(Target.APP, setOf("b"), UNHIDE)
      repo.hiddenApps.first { it.isEmpty() }
      assertFalse(repo.appsRevealedTogether.value)
      repo.updateHidden(Target.APP, setOf("b"), HIDE)
      repo.updateHidden(Target.APP, setOf("b"), UNHIDE, bulk = true)
      repo.appsRevealedTogether.first { it }
      repo.setManagedApps(emptySet())
      repo.appsRevealedTogether.first { !it }
      repo.addManagedApp("c")
      repo.managedApps.first { it == setOf("c") }
      assertFalse(repo.appsRevealedTogether.value)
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
