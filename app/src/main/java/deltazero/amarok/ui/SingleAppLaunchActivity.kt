package deltazero.amarok.ui

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.os.SystemClock
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import deltazero.amarok.AmarokActivity
import deltazero.amarok.R
import deltazero.amarok.core.Hider
import deltazero.amarok.core.HiderStateRepository
import deltazero.amarok.core.HiderStateRepository.LaunchOptions
import deltazero.amarok.receivers.DialerAppLaunch
import deltazero.amarok.receivers.DialerReceiver
import deltazero.amarok.utils.SecurityUtil
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class DialerLaunchActivity : SingleAppLaunchActivity() {
  override fun onResume() {
    DialerAppLaunch.onResumed(this, intent)
    super.onResume()
  }

  override fun target(options: LaunchOptions): String? {
    val started = intent.getLongExtra(DialerReceiver.EXTRA_LAUNCH_TIME, -1)
    if (started < 0 || SystemClock.elapsedRealtime() - started !in 0L..DialerAppLaunch.VALID_MS)
      return null
    return options.target(intent.getStringExtra(EXTRA_TAG))
  }

  companion object {
    const val EXTRA_TAG = "dial_code_tag"
  }
}

@AndroidEntryPoint
class ShortcutLaunchActivity : SingleAppLaunchActivity() {
  override fun target(options: LaunchOptions): String? =
    intent.getStringExtra(EXTRA_TARGET_PACKAGE)?.takeIf { it in options.shortcuts }

  companion object {
    const val EXTRA_TARGET_PACKAGE = "target_package"
  }
}

@AndroidEntryPoint
abstract class SingleAppLaunchActivity : AmarokActivity() {
  @Inject lateinit var repo: HiderStateRepository
  private var started = false

  protected abstract fun target(options: LaunchOptions): String?

  // AmarokActivity handles both the calendar disguise and the app lock first.
  override fun onUnlockedResume() {
    if (started) return
    val pkg = target(repo.launchOptions.value)
    if (pkg == null || !canLaunch(pkg)) return finish()
    started = true
    lifecycleScope.launch {
      val reveal = pkg in repo.hiddenApps.value
      var launched = false
      val job =
        if (reveal) Hider.processApps(applicationContext, setOf(pkg), Hider.Action.UNHIDE) else null
      try {
        job?.join()
        if (pkg in repo.hiddenApps.value) {
          showLaunchError()
          return@launch
        }
        // PackageManager may take a moment to publish the newly enabled launcher entry.
        for (attempt in 0..10) {
          if (!canLaunch(pkg)) return@launch
          val launch = packageManager.getLaunchIntentForPackage(pkg)
          if (launch != null) {
            startActivity(launch)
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
        if (job != null && !launched && !isChangingConfigurations) {
          withContext(NonCancellable) {
            job.join()
            if (pkg !in repo.hiddenApps.value && pkg !in Hider.appActions.value)
              Hider.processApps(applicationContext, setOf(pkg), Hider.Action.HIDE)
          }
        }
        finish()
      }
    }
  }

  private fun canLaunch(pkg: String) =
    lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
      !isFinishing &&
      !getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
      !SecurityUtil.isUnlockRequired(settingsRepo) &&
      !SecurityUtil.isDisguiseNeeded(settingsRepo) &&
      pkg == target(repo.launchOptions.value) &&
      pkg in repo.managedApps.value &&
      pkg !in Hider.appActions.value

  private fun showLaunchError() =
    Toast.makeText(this, R.string.dial_code_launch_error, Toast.LENGTH_SHORT).show()
}
