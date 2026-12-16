package deltazero.amarok.utils

import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import androidx.core.graphics.drawable.toBitmap
import deltazero.amarok.ui.ShortcutLaunchActivity

object ShortcutUtil {
  @JvmStatic
  fun pin(context: Context, pkg: String, callback: IntentSender? = null): Boolean {
    val manager = context.getSystemService(ShortcutManager::class.java)
    if (!manager.isRequestPinShortcutSupported) return false
    return try {
      val pm = context.packageManager
      val app = pm.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)
      val intent =
        Intent(context, ShortcutLaunchActivity::class.java)
          .setAction(Intent.ACTION_VIEW)
          .putExtra(ShortcutLaunchActivity.EXTRA_TARGET_PACKAGE, pkg)
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      val shortcut =
        ShortcutInfo.Builder(context, "shortcut_$pkg")
          .setShortLabel(app.loadLabel(pm))
          .setIcon(Icon.createWithBitmap(app.loadIcon(pm).toBitmap(144, 144)))
          .setIntent(intent)
          .build()
      manager.requestPinShortcut(shortcut, callback)
    } catch (_: PackageManager.NameNotFoundException) {
      false
    } catch (_: IllegalStateException) {
      false
    }
  }
}
