package deltazero.amarok.utils

import android.content.Context
import android.os.PowerManager
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.android.EntryPointAccessors
import deltazero.amarok.AmarokApplication
import deltazero.amarok.core.Hider
import deltazero.amarok.core.HiderController
import deltazero.amarok.core.SettingsSnapshot
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AutoHideUtil {

  class AutoHideWorker(context: Context, workerParams: WorkerParameters) :
    CoroutineWorker(context, workerParams) {
    override suspend fun doWork(): Result =
      withContext(Dispatchers.Main.immediate) {
        val entry = repositories(applicationContext)
        hideIfNeeded(
          applicationContext,
          entry.settingsRepository().settings.value,
          entry.hiderController(),
        )
        Result.success()
      }
  }

  companion object {
    private const val AUTO_HIDE_WORK_NAME = "deltazero.amarok.AUTO_HIDE_WORK"

    private fun repositories(context: Context) =
      EntryPointAccessors.fromApplication(
        context.applicationContext,
        AmarokApplication.RepositoryEntryPoint::class.java,
      )

    internal fun request(
      settings: SettingsSnapshot,
      controller: HiderController,
    ): OneTimeWorkRequest? {
      if (!settings.autoHide || !controller.hasHideTargets()) return null
      return OneTimeWorkRequest.Builder(AutoHideWorker::class.java)
        .setInitialDelay(settings.autoHideDelay.toLong(), TimeUnit.MINUTES)
        .build()
    }

    internal suspend fun hideIfNeeded(
      context: Context,
      settings: SettingsSnapshot,
      controller: HiderController,
    ) {
      // A wake broadcast may have been missed while the process was dead.
      if (!settings.autoHide || context.getSystemService(PowerManager::class.java).isInteractive)
        return
      if (controller.hasHideTargets()) controller.processAll(context, Hider.Action.HIDE).join()
    }

    @JvmStatic
    fun setAutoHide(context: Context) {
      val entry = repositories(context)
      val work =
        request(entry.settingsRepository().settings.value, entry.hiderController()) ?: return
      WorkManager.getInstance(context)
        .enqueueUniqueWork(AUTO_HIDE_WORK_NAME, ExistingWorkPolicy.REPLACE, work)
    }

    @JvmStatic
    fun cancelAutoHide(context: Context) {
      WorkManager.getInstance(context).cancelUniqueWork(AUTO_HIDE_WORK_NAME)
    }
  }
}
