package deltazero.amarok

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import deltazero.amarok.receivers.DialerAppLaunch
import deltazero.amarok.receivers.DialerReceiver
import deltazero.amarok.ui.DialerLaunchActivity
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class DialerAppLaunchTest {
  private val app = ApplicationProvider.getApplicationContext<Application>()
  private val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
  private val main = shadowOf(Looper.getMainLooper())

  @Test
  fun directResumePreventsNotificationEvenWhileWaitingForAuthentication() {
    shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    var finished = false
    DialerAppLaunch.start(app, "tag", SystemClock.elapsedRealtime()) { finished = true }
    val direct = shadowOf(app).nextStartedActivity
    assertEquals(DialerLaunchActivity::class.java.name, direct.component?.className)
    DialerAppLaunch.onResumed(app, direct)
    main.idleFor(2, TimeUnit.SECONDS)
    assertTrue(finished)
    assertTrue(notifications.allNotifications.isEmpty())
  }

  @Test
  fun blockedLaunchOffersTheSamePrivateActivityWithTheOriginalExpiry() {
    shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    val start = SystemClock.elapsedRealtime()
    var finished = false
    DialerAppLaunch.start(app, "opaque-tag", start) { finished = true }
    val direct = shadowOf(app).nextStartedActivity
    main.idleFor(2, TimeUnit.SECONDS)
    assertTrue(finished)
    val notification = notifications.allNotifications.single()
    assertEquals(Notification.VISIBILITY_SECRET, notification.visibility)
    assertFalse(notification.extras.toString().contains("opaque-tag"))
    assertTrue(notification.timeoutAfter in 1L until DialerAppLaunch.VALID_MS)
    val open = shadowOf(notification.contentIntent)
    assertTrue(open.isImmutable)
    assertTrue(open.isActivity)
    val tapped = open.savedIntent
    assertEquals(direct.component, tapped.component)
    assertEquals("opaque-tag", tapped.getStringExtra(DialerLaunchActivity.EXTRA_TAG))
    assertEquals(start, tapped.getLongExtra(DialerReceiver.EXTRA_LAUNCH_TIME, -1))
    DialerAppLaunch.onResumed(app, tapped)
    assertTrue(notifications.allNotifications.isEmpty())
  }

  @Test
  fun notificationForAmarokCannotVerifyDirectDialerAccess() {
    shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    DialerReceiver()
      .onReceive(
        app,
        Intent("android.provider.Telephony.SECRET_CODE", Uri.parse("android_secret_code://262765")),
      )
    val direct = shadowOf(app).nextStartedActivity
    main.idleFor(2, TimeUnit.SECONDS)
    val tapped = shadowOf(notifications.allNotifications.single().contentIntent).savedIntent
    assertEquals(direct.component, tapped.component)
    assertFalse(DialerReceiver.consumeLaunch(tapped))
    assertFalse(DialerReceiver.consumeLaunch(direct))
  }

  @Test
  fun noNotificationPermissionExplainsWhyThereIsNoContinuation() {
    shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
    DialerAppLaunch.start(app, "tag", SystemClock.elapsedRealtime()) {}
    main.idleFor(2, TimeUnit.SECONDS)
    assertTrue(notifications.allNotifications.isEmpty())
    assertEquals(
      app.getString(R.string.dial_code_notifications_disabled),
      ShadowToast.getTextOfLatestToast(),
    )
  }
}
