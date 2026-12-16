package deltazero.amarok.core

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.appcompat.app.AppCompatDelegate
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.hjq.permissions.OnPermissionCallback
import com.hjq.permissions.Permission
import com.hjq.permissions.XXPermissions
import dagger.hilt.android.qualifiers.ApplicationContext
import deltazero.amarok.R
import deltazero.amarok.apphider.AppHiderMode
import deltazero.amarok.calendar.CalendarRepository
import deltazero.amarok.filehider.FileHiderMode
import deltazero.amarok.ui.ImportResultActivity
import deltazero.amarok.utils.ConfigPorter
import deltazero.amarok.utils.LauncherIconController
import deltazero.amarok.utils.SecurityUtil
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Orchestrates two-phase configuration imports:
 * 1. Persist the backup and import non-disruptive app settings.
 * 2. Sequentially request required permissions & hider authorizations (Storage, Shizuku/Dhizuku/Root,
 *    Notifications, Overlay), persisting progress before every external prompt so Activity recreation
 *    or OS process restarts after permission grants resume automatically.
 * 3. Automatically continue importing hidden apps, dial codes, shortcuts, hidden folders, calendar
 *    events, and deferred lock/disguise/theme settings, then show [ImportResultActivity].
 */
@Singleton
class ConfigImportCoordinator
@Inject
constructor(
  @param:ApplicationContext private val appContext: Context,
  private val settingsRepo: SettingsRepository,
  private val hiderStateRepo: HiderStateRepository,
  private val hiderController: HiderController,
  private val calendarRepo: CalendarRepository,
) {
  enum class Stage {
    APPLY_SETTINGS,
    STORAGE,
    STORAGE_VERIFY,
    APP_HIDER,
    FILE_HIDER,
    NOTIFICATION,
    NOTIFICATION_VERIFY,
    OVERLAY,
    OVERLAY_VERIFY,
    IMPORT_DATA,
  }

  internal data class PendingImport(
    var stage: Stage,
    val backup: JSONObject,
    var settingsAppliedCount: Int = 0,
    val notes: MutableList<String> = mutableListOf(),
  ) {
    fun toJson(): JSONObject =
      JSONObject()
        .put("stage", stage.name)
        .put("backup", backup)
        .put("settingsAppliedCount", settingsAppliedCount)
        .put("notes", JSONArray(notes))

    companion object {
      fun fromJson(obj: JSONObject): PendingImport {
        val stage = Stage.entries.find { it.name == obj.optString("stage") } ?: Stage.APPLY_SETTINGS
        val backup = obj.getJSONObject("backup")
        ConfigPorter.validateHeader(backup)
        val count = obj.optInt("settingsAppliedCount", 0)
        val notesArray = obj.optJSONArray("notes")
        val notes = mutableListOf<String>()
        if (notesArray != null) {
          for (i in 0 until notesArray.length()) {
            val s = notesArray.optString(i, "")
            if (s.isNotEmpty()) notes += s
          }
        }
        return PendingImport(stage, backup, count, notes)
      }
    }
  }

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var activeJob: Job? = null
  private var activeActivityId: Int = 0

  internal fun pendingFile(): File = File(appContext.noBackupFilesDir, PENDING_FILE_NAME)

  fun hasPendingImport(): Boolean = pendingFile().isFile

  fun startImport(activity: ComponentActivity, uri: Uri) {
    if (activeJob?.isActive == true) return
    activeActivityId = System.identityHashCode(activity)
    activeJob =
      scope.launch {
        try {
          val backup = ConfigPorter.readBackupJson(activity, uri)
          val state = PendingImport(stage = Stage.APPLY_SETTINGS, backup = backup)
          savePending(state)
          runPipeline(activity, state, resumed = false)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.w(TAG, "Failed to start config import", e)
          clearPending()
          Toast.makeText(activity, R.string.import_failed, Toast.LENGTH_SHORT).show()
        } finally {
          SecurityUtil.suppressLockTriggers = false
        }
      }
  }

  fun resumeIfPending(activity: ComponentActivity) {
    if (activeJob?.isActive == true) return
    if (!hasPendingImport()) return
    activeActivityId = System.identityHashCode(activity)
    activeJob =
      scope.launch {
        try {
          val state = loadPending() ?: return@launch
          Toast.makeText(activity, R.string.import_resuming, Toast.LENGTH_SHORT).show()
          runPipeline(activity, state, resumed = true)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.w(TAG, "Failed to resume config import", e)
          clearPending()
          Toast.makeText(activity, R.string.import_failed, Toast.LENGTH_SHORT).show()
        } finally {
          SecurityUtil.suppressLockTriggers = false
        }
      }
  }

  fun onActivityDestroyed(activity: ComponentActivity) {
    if (activeActivityId != System.identityHashCode(activity)) return
    activeJob?.cancel()
    activeJob = null
    activeActivityId = 0
    SecurityUtil.suppressLockTriggers = false
  }

  private suspend fun runPipeline(
    activity: ComponentActivity,
    state: PendingImport,
    resumed: Boolean,
  ) {
    SecurityUtil.suppressLockTriggers = true
    val settings = ConfigPorter.parseSettings(state.backup)

    while (true) {
      when (state.stage) {
        Stage.APPLY_SETTINGS -> {
          if (settings != null) {
            state.settingsAppliedCount += settingsRepo.applyImportedBaseSettings(settings)
          }
          state.stage = Stage.STORAGE
          savePending(state)
        }

        Stage.STORAGE -> {
          val needsStorage =
            ConfigPorter.hasAnyFolders(state.backup) ||
              settings?.fileHiderMode in setOf(FileHiderMode.OBFUSCATE, FileHiderMode.NOMEDIA)
          if (!needsStorage || XXPermissions.isGranted(activity, Permission.MANAGE_EXTERNAL_STORAGE)) {
            state.stage = Stage.APP_HIDER
            savePending(state)
          } else {
            val proceed =
              showPermissionIntroDialog(
                activity = activity,
                titleRes = R.string.import_perm_storage_title,
                messageRes = R.string.import_perm_storage_msg,
              )
            if (!proceed) {
              state.notes += activity.getString(R.string.import_perm_storage_skipped)
              state.stage = Stage.APP_HIDER
              savePending(state)
            } else {
              // Persist verification stage BEFORE launching system settings in case Android
              // restarts the app process once MANAGE_EXTERNAL_STORAGE is granted.
              state.stage = Stage.STORAGE_VERIFY
              savePending(state)
              requestPermission(activity, Permission.MANAGE_EXTERNAL_STORAGE)
            }
          }
        }

        Stage.STORAGE_VERIFY -> {
          val granted = XXPermissions.isGranted(activity, Permission.MANAGE_EXTERNAL_STORAGE)
          state.notes +=
            activity.getString(
              if (granted) R.string.import_perm_storage_granted
              else R.string.import_perm_storage_denied
            )
          state.stage = Stage.APP_HIDER
          savePending(state)
        }

        Stage.APP_HIDER -> {
          state.stage = Stage.FILE_HIDER
          savePending(state)
          val mode = settings?.appHiderMode
          if (mode != null) {
            state.settingsAppliedCount++
            if (mode == AppHiderMode.NONE) {
              hiderController.switchAppHiderAndAwait(AppHiderMode.NONE)
            } else {
              val result =
                withTimeoutOrNull(HIDER_ACTIVATION_TIMEOUT_MS) {
                  hiderController.switchAppHiderAndAwait(mode)
                }
              state.notes +=
                formatHiderNote(activity, R.string.switch_app_hider, appHiderName(activity, mode), result)
            }
            savePending(state)
          }
        }

        Stage.FILE_HIDER -> {
          state.stage = Stage.NOTIFICATION
          savePending(state)
          val mode = settings?.fileHiderMode
          if (mode != null && hiderStateRepo.hiddenFolders.value.isEmpty()) {
            state.settingsAppliedCount++
            val result =
              withTimeoutOrNull(HIDER_ACTIVATION_TIMEOUT_MS) {
                hiderController.switchFileHiderAndAwait(mode)
              }
            if (mode != FileHiderMode.NONE) {
              state.notes +=
                formatHiderNote(activity, R.string.switch_file_hider, fileHiderName(activity, mode), result)
            }
            savePending(state)
          }
        }

        Stage.NOTIFICATION -> {
          val wantQuickHide = settings?.quickHideService
          when {
            wantQuickHide == null -> {
              state.stage = Stage.OVERLAY
              savePending(state)
            }
            !wantQuickHide -> {
              settingsRepo.setQuickHideService(false)
              state.settingsAppliedCount++
              state.stage = Stage.OVERLAY
              savePending(state)
            }
            XXPermissions.isGranted(activity, Permission.NOTIFICATION_SERVICE) -> {
              settingsRepo.setQuickHideService(true)
              state.settingsAppliedCount++
              state.stage = Stage.OVERLAY
              savePending(state)
            }
            else -> {
              val proceed =
                showPermissionIntroDialog(
                  activity = activity,
                  titleRes = R.string.import_perm_notification_title,
                  messageRes = R.string.import_perm_notification_msg,
                )
              if (!proceed) {
                settingsRepo.setQuickHideService(false)
                state.notes += activity.getString(R.string.import_perm_notification_skipped)
                state.stage = Stage.OVERLAY
                savePending(state)
              } else {
                state.stage = Stage.NOTIFICATION_VERIFY
                savePending(state)
                requestPermission(activity, Permission.NOTIFICATION_SERVICE)
              }
            }
          }
        }

        Stage.NOTIFICATION_VERIFY -> {
          val granted = XXPermissions.isGranted(activity, Permission.NOTIFICATION_SERVICE)
          settingsRepo.setQuickHideService(granted)
          if (granted) state.settingsAppliedCount++
          state.notes +=
            activity.getString(
              if (granted) R.string.import_perm_notification_granted
              else R.string.import_perm_notification_denied
            )
          state.stage = Stage.OVERLAY
          savePending(state)
        }

        Stage.OVERLAY -> {
          val wantPanic = settings?.panicButton
          val quickHideEnabled = settingsRepo.settings.value.quickHideService
          when {
            wantPanic == null -> {
              state.stage = Stage.IMPORT_DATA
              savePending(state)
            }
            !wantPanic -> {
              settingsRepo.setPanicButton(false)
              state.settingsAppliedCount++
              state.stage = Stage.IMPORT_DATA
              savePending(state)
            }
            !quickHideEnabled -> {
              settingsRepo.setPanicButton(false)
              state.notes += activity.getString(R.string.import_perm_overlay_skipped)
              state.stage = Stage.IMPORT_DATA
              savePending(state)
            }
            XXPermissions.isGranted(activity, Permission.SYSTEM_ALERT_WINDOW) -> {
              settingsRepo.setPanicButton(true)
              state.settingsAppliedCount++
              state.stage = Stage.IMPORT_DATA
              savePending(state)
            }
            else -> {
              val proceed =
                showPermissionIntroDialog(
                  activity = activity,
                  titleRes = R.string.import_perm_overlay_title,
                  messageRes = R.string.import_perm_overlay_msg,
                )
              if (!proceed) {
                settingsRepo.setPanicButton(false)
                state.notes += activity.getString(R.string.import_perm_overlay_skipped)
                state.stage = Stage.IMPORT_DATA
                savePending(state)
              } else {
                state.stage = Stage.OVERLAY_VERIFY
                savePending(state)
                requestPermission(activity, Permission.SYSTEM_ALERT_WINDOW)
              }
            }
          }
        }

        Stage.OVERLAY_VERIFY -> {
          val granted = XXPermissions.isGranted(activity, Permission.SYSTEM_ALERT_WINDOW)
          settingsRepo.setPanicButton(granted)
          if (granted) state.settingsAppliedCount++
          state.notes +=
            activity.getString(
              if (granted) R.string.import_perm_overlay_granted
              else R.string.import_perm_overlay_denied
            )
          state.stage = Stage.IMPORT_DATA
          savePending(state)
        }

        Stage.IMPORT_DATA -> {
          val deferredCount = applyDeferredSettings(settings)
          val result =
            ConfigPorter.importData(
              context = activity,
              json = state.backup,
              repo = hiderStateRepo,
              calendarRepo = calendarRepo,
              settingsAppliedCount = state.settingsAppliedCount + deferredCount,
              permissionNotes = state.notes.toList(),
            )
          clearPending()
          SecurityUtil.suppressLockTriggers = false
          activity.startActivity(ImportResultActivity.buildIntent(activity, result))
          settings?.darkTheme?.let { AppCompatDelegate.setDefaultNightMode(it) }
          return
        }
      }
    }
  }

  private suspend fun applyDeferredSettings(settings: ImportedSettings?): Int {
    if (settings == null) return 0
    var count = 0
    if (settings.hasPassword) {
      val hash = settings.password?.takeIf { it.isNotBlank() }
      settingsRepo.setPassword(hash)
      if (hash != null) SecurityUtil.unlock()
      count++
    }
    if (settings.disguise != null) {
      val current = settingsRepo.settings.value
      if (settings.disguise && !current.hideAmarokIcon) {
        settingsRepo.setDisguise(true)
        SecurityUtil.dismissDisguise()
        LauncherIconController.setIconState(appContext, LauncherIconController.IconState.DISGUISED)
        count++
      } else if (!settings.disguise && current.disguise) {
        settingsRepo.setDisguise(false)
        LauncherIconController.setIconState(appContext, LauncherIconController.IconState.VISIBLE)
        count++
      }
    }
    if (settings.darkTheme != null) {
      settingsRepo.setDarkTheme(settings.darkTheme)
      count++
    }
    return count
  }

  private fun appHiderName(context: Context, mode: AppHiderMode): String =
    context.getString(
      when (mode) {
        AppHiderMode.NONE -> R.string.apphider_none
        AppHiderMode.ROOT -> R.string.apphider_root
        AppHiderMode.SHIZUKU -> R.string.apphider_shizuku
        AppHiderMode.DHIZUKU -> R.string.apphider_dhizuku
      }
    )

  private fun fileHiderName(context: Context, mode: FileHiderMode): String =
    context.getString(
      when (mode) {
        FileHiderMode.NONE -> R.string.filehider_none
        FileHiderMode.OBFUSCATE -> R.string.filehider_obfuscate
        FileHiderMode.NOMEDIA -> R.string.filehider_nomedia
        FileHiderMode.CHMOD -> R.string.filehider_chmod
      }
    )

  private fun formatHiderNote(
    context: Context,
    labelRes: Int,
    modeName: String,
    result: ActivationResult?,
  ): String {
    val label = context.getString(labelRes)
    return when {
      result?.success == true ->
        context.getString(R.string.import_perm_hider_granted, label, modeName)
      result != null && result.msgResId != 0 ->
        context.getString(
          R.string.import_perm_hider_failed,
          label,
          modeName,
          context.getString(result.msgResId),
        )
      else -> context.getString(R.string.import_perm_hider_timeout, label, modeName)
    }
  }

  private suspend fun showPermissionIntroDialog(
    activity: Activity,
    titleRes: Int,
    messageRes: Int,
  ): Boolean =
    suspendCancellableCoroutine { cont ->
      val dialog =
        MaterialAlertDialogBuilder(activity)
          .setTitle(titleRes)
          .setMessage(messageRes)
          .setPositiveButton(R.string.import_perm_authorize) { _, _ ->
            if (cont.isActive) cont.resume(true)
          }
          .setNegativeButton(R.string.import_perm_skip) { _, _ ->
            if (cont.isActive) cont.resume(false)
          }
          .setOnCancelListener { if (cont.isActive) cont.resume(false) }
          .show()
      cont.invokeOnCancellation { dialog.dismiss() }
    }

  private suspend fun requestPermission(activity: Activity, permission: String): Boolean =
    suspendCancellableCoroutine { cont ->
      XXPermissions.with(activity)
        .permission(permission)
        .request(
          object : OnPermissionCallback {
            override fun onGranted(permissions: MutableList<String>, all: Boolean) {
              if (cont.isActive) cont.resume(all)
            }

            override fun onDenied(permissions: MutableList<String>, never: Boolean) {
              if (cont.isActive) cont.resume(false)
            }
          }
        )
    }

  private suspend fun savePending(state: PendingImport) =
    withContext(Dispatchers.IO) {
      val target = pendingFile()
      val tmp = File(target.parentFile, "$PENDING_FILE_NAME.tmp")
      tmp.writeText(state.toJson().toString())
      if (!tmp.renameTo(target)) {
        target.writeText(state.toJson().toString())
        tmp.delete()
      }
    }

  private suspend fun loadPending(): PendingImport? =
    withContext(Dispatchers.IO) {
      val file = pendingFile()
      if (!file.isFile) return@withContext null
      try {
        PendingImport.fromJson(JSONObject(file.readText()))
      } catch (e: Exception) {
        Log.w(TAG, "Corrupted pending import file; clearing", e)
        file.delete()
        null
      }
    }

  internal suspend fun clearPending() =
    withContext(Dispatchers.IO) {
      pendingFile().delete()
      File(pendingFile().parentFile, "$PENDING_FILE_NAME.tmp").delete()
    }

  companion object {
    private const val TAG = "ConfigImportCoordinator"
    private const val PENDING_FILE_NAME = "pending_config_import.json"
    private const val HIDER_ACTIVATION_TIMEOUT_MS = 90_000L
  }
}
