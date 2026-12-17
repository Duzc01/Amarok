package deltazero.amarok.ui

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.SystemClock
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import deltazero.amarok.AmarokActivity
import deltazero.amarok.R
import deltazero.amarok.applyWindowPrivacy
import deltazero.amarok.core.Hider
import deltazero.amarok.core.HiderStateRepository
import deltazero.amarok.core.HiderStateRepository.LaunchOptions
import deltazero.amarok.core.SettingsRepository
import deltazero.amarok.receivers.DialerReceiver
import deltazero.amarok.utils.SecurityUtil
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class DialerLaunchActivity : AppCompatActivity() {
  @Inject lateinit var repo: HiderStateRepository
  @Inject lateinit var settingsRepo: SettingsRepository
  private val launcher = SingleAppLauncher(this, ::target)

  override fun onStart() {
    applyWindowPrivacy(settingsRepo.settings.value)
    super.onStart()
  }

  // DialerReceiver verifies the code before starting this non-exported activity.
  // It never unlocks Amarok or dismisses its disguise.
  override fun onResume() {
    super.onResume()
    launcher.start(repo)
  }

  private fun target(options: LaunchOptions): String? {
    if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
    val started = intent.getLongExtra(DialerReceiver.EXTRA_LAUNCH_TIME, -1)
    if (started < 0 || SystemClock.elapsedRealtime() - started !in 0L..60_000L) return null
    return options.target(intent.getStringExtra(EXTRA_TAG))
  }

  companion object {
    const val EXTRA_TAG = "dial_code_tag"
  }
}

@AndroidEntryPoint
class ShortcutLaunchActivity : AmarokActivity() {
  @Inject lateinit var repo: HiderStateRepository
  private val launcher = SingleAppLauncher(this, ::target)

  override fun onUnlockedResume() = launcher.start(repo)

  private fun target(options: LaunchOptions): String? {
    if (SecurityUtil.isUnlockRequired(settingsRepo) || SecurityUtil.isDisguiseNeeded(settingsRepo))
      return null
    return intent.getStringExtra(EXTRA_TARGET_PACKAGE)?.takeIf { it in options.shortcuts }
  }

  companion object {
    const val EXTRA_TARGET_PACKAGE = "target_package"
  }
}

private class SingleAppLauncher(
  private val activity: AppCompatActivity,
  private val target: (LaunchOptions) -> String?,
) {
  private var started = false

  fun start(repo: HiderStateRepository) {
    fun canLaunch(pkg: String) =
      activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
        !activity.isFinishing &&
        !activity.getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
        pkg == target(repo.launchOptions.value) &&
        pkg in repo.managedApps.value &&
        pkg !in Hider.appActions.value

    if (started) return
    val pkg = target(repo.launchOptions.value)
    if (pkg == null || !canLaunch(pkg)) return activity.finish()
    started = true
    activity.lifecycleScope.launch {
      val applicationContext = activity.applicationContext
      val reveal = pkg in repo.hiddenApps.value
      var launched = false
      val job =
        if (reveal) Hider.processApps(applicationContext, setOf(pkg), Hider.Action.UNHIDE) else null
      try {
        job?.join()
        if (pkg in repo.hiddenApps.value) return@launch
        // PackageManager may take a moment to publish the newly enabled launcher entry.
        for (attempt in 0..10) {
          if (!canLaunch(pkg)) return@launch
          val launch = activity.packageManager.getLaunchIntentForPackage(pkg)
          if (launch != null) {
            activity.startActivity(launch)
            launched = true
            return@launch
          }
          if (!reveal || attempt == 10) break
          delay(150)
        }
        showLaunchError()
      } catch (_: ActivityNotFoundException) {
        showLaunchError()
      } catch (_: SecurityException) {
        showLaunchError()
      } finally {
        if (job != null && !launched && !activity.isChangingConfigurations) {
          withContext(NonCancellable) {
            job.join()
            if (pkg !in repo.hiddenApps.value && pkg !in Hider.appActions.value)
              Hider.processApps(applicationContext, setOf(pkg), Hider.Action.HIDE)
          }
        }
        activity.finish()
      }
    }
  }

  private fun showLaunchError() =
    Toast.makeText(activity, R.string.dial_code_launch_error, Toast.LENGTH_SHORT).show()
}
