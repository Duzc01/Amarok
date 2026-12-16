package deltazero.amarok.receivers

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.telephony.TelephonyManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import deltazero.amarok.AmarokApplication
import deltazero.amarok.utils.DialCodeKey
import deltazero.amarok.utils.DialCodes

class DialerReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (Build.VERSION.SDK_INT < 29 && intent.action == TelephonyManager.ACTION_SECRET_CODE) return
    val action = intent.action ?: return
    val code = DialCodes.parse(action, intent.dataString) ?: return
    val startedAt = SystemClock.elapsedRealtime()
    if (code != CODE) {
      if (context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
      val repo = (context.applicationContext as? AmarokApplication)?.hiderStateRepo ?: return
      val options = repo.launchOptions.value
      if (options.tags.isEmpty()) return
      val tag = DialCodeKey.tag(code, false) ?: return
      val target = options.target(tag) ?: return
      if (!launches.shouldLaunch(target, action, startedAt)) return
      launch(context, tag, startedAt)
      return
    }
    if (!launches.shouldLaunch(context.packageName, action, startedAt)) return
    val visible =
      ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    // A blocked launch can be queued in an existing task and delivered on a manual return.
    val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    pendingLaunch = if (!visible && activityManager.appTasks.isEmpty()) startedAt else null
    launch(context, null, startedAt)
  }

  private fun launch(context: Context, tag: String?, startedAt: Long) {
    val result = goAsync()
    DialerAppLaunch.start(context, tag, startedAt) { result?.finish() }
  }

  companion object {
    private val launches = DialCodes()
    private const val CODE = DialCodes.AMAROK
    internal const val DIAL_SEQUENCE = "*#*#$CODE#*#*"
    internal const val EXTRA_LAUNCH_TIME = "dialerLaunchTime"
    internal const val EXTRA_CONTINUATION = "dialerNotification"
    private var pendingLaunch: Long? = null

    fun consumeLaunch(intent: Intent): Boolean {
      val startedAt = pendingLaunch ?: return false
      pendingLaunch = null
      return !intent.getBooleanExtra(EXTRA_CONTINUATION, false) &&
        intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 &&
        intent.getLongExtra(EXTRA_LAUNCH_TIME, -1) == startedAt &&
        SystemClock.elapsedRealtime() - startedAt < 5_000
    }
  }
}
