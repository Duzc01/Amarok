package deltazero.amarok.receivers

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import deltazero.amarok.R
import deltazero.amarok.ui.DialerLaunchActivity
import deltazero.amarok.ui.MainActivity

/**
 * The notification opens the same entry point as the direct launch, never the target app itself.
 */
internal object DialerAppLaunch {
  const val VALID_MS = 60_000L
  private const val CHANNEL = "dialer_continue"
  private const val NOTIFICATION_ID = 2
  private var pending: Long? = null

  fun start(context: Context, tag: String?, startedAt: Long, finishBroadcast: () -> Unit) {
    val app = context.applicationContext
    val intent =
      if (tag == null) {
        Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
      } else {
        Intent(app, DialerLaunchActivity::class.java)
          .setAction(Intent.ACTION_VIEW)
          .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
          .putExtra(DialerLaunchActivity.EXTRA_TAG, tag)
      }
    intent
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      .putExtra(DialerReceiver.EXTRA_LAUNCH_TIME, startedAt)
    pending = startedAt
    app.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    try {
      context.startActivity(intent)
    } catch (_: SecurityException) {
      Log.w("DialerAppLaunch", "Direct activity launch denied")
    }

    // A blocked background launch may return normally without ever resuming the activity.
    Handler(Looper.getMainLooper())
      .postDelayed(
        {
          try {
            if (
              pending == startedAt &&
                !app.getSystemService(KeyguardManager::class.java).isKeyguardLocked
            ) {
              showContinuation(app, intent, startedAt)
            }
          } finally {
            finishBroadcast()
          }
        },
        900L,
      )
  }

  fun onResumed(context: Context, intent: Intent) {
    if (pending != intent.getLongExtra(DialerReceiver.EXTRA_LAUNCH_TIME, -1)) return
    pending = null
    context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
  }

  private fun showContinuation(context: Context, intent: Intent, startedAt: Long) {
    val remaining = VALID_MS - (SystemClock.elapsedRealtime() - startedAt)
    if (remaining <= 0) return
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(
      NotificationChannel(
        CHANNEL,
        context.getString(R.string.dial_code_channel),
        NotificationManager.IMPORTANCE_DEFAULT,
      )
    )
    if (
      (Build.VERSION.SDK_INT >= 33 &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED) ||
        !manager.areNotificationsEnabled() ||
        manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
    ) {
      Toast.makeText(context, R.string.dial_code_notifications_disabled, Toast.LENGTH_LONG).show()
      return
    }
    val open =
      PendingIntent.getActivity(
        context,
        0,
        Intent(intent).putExtra(DialerReceiver.EXTRA_CONTINUATION, true),
        PendingIntent.FLAG_IMMUTABLE or
          PendingIntent.FLAG_ONE_SHOT or
          PendingIntent.FLAG_CANCEL_CURRENT,
      )
    manager.notify(
      NOTIFICATION_ID,
      NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_paw)
        .setContentTitle(context.getString(R.string.dial_code_continue))
        .setVisibility(NotificationCompat.VISIBILITY_SECRET)
        .setLocalOnly(true)
        .setSilent(true)
        .setTimeoutAfter(remaining)
        .setAutoCancel(true)
        .setContentIntent(open)
        .build(),
    )
  }
}
