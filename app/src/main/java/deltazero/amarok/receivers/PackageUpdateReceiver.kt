package deltazero.amarok.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import deltazero.amarok.AmarokApplication
import deltazero.amarok.core.Hider
import deltazero.amarok.core.HiderStateRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class PackageUpdateReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != Intent.ACTION_PACKAGE_REPLACED) return
    val pkg = intent.data?.schemeSpecificPart ?: return
    val repo = (context.applicationContext as AmarokApplication).hiderStateRepo
    // An update can re-enable an app. Reflect that in the per-app state for auto-hide.
    if (
      pkg !in repo.hiddenApps.value ||
        pkg in Hider.appActions.value ||
        context.packageManager.getLaunchIntentForPackage(pkg) == null
    )
      return
    val pending = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        repo.updateHidden(HiderStateRepository.Target.APP, setOf(pkg), Hider.Action.UNHIDE)
      } finally {
        pending.finish()
      }
    }
  }
}
