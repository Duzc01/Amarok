package deltazero.amarok.utils

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.appcompat.app.AppCompatDelegate
import deltazero.amarok.apphider.AppHiderMode
import deltazero.amarok.calendar.CalendarEvent
import deltazero.amarok.calendar.CalendarRepository
import deltazero.amarok.calendar.Reminder
import deltazero.amarok.calendar.Repeat
import deltazero.amarok.core.HiderStateRepository
import deltazero.amarok.core.ImportedSettings
import deltazero.amarok.core.LockTrigger
import deltazero.amarok.core.SettingsRepository
import deltazero.amarok.core.SettingsSnapshot
import deltazero.amarok.core.decodeCommands
import deltazero.amarok.core.encodeCommands
import deltazero.amarok.filehider.FileHiderMode
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Exports and imports Amarok configuration as JSON.
 *
 * Compatible with v1 backups (apps, shortcuts, folders) and v2 backups (adds portable salted dial
 * code tags, application settings, and calendar disguise events). Never transfers runtime hidden
 * state or unverified icon-hiding state.
 */
object ConfigPorter {
  const val CURRENT_VERSION = 2

  data class ImportResult(
    @JvmField val hideImported: Set<String>,
    @JvmField val hideSkipped: Set<String>,
    @JvmField val scImported: Set<String>,
    @JvmField val scSkipped: Set<String>,
    @JvmField val fileImported: Set<String>,
    @JvmField val fileSkipped: Set<String>,
    @JvmField val dialCodeImported: Set<String> = emptySet(),
    @JvmField val dialCodeSkipped: Set<String> = emptySet(),
    @JvmField val settingsAppliedCount: Int = 0,
    @JvmField val calendarImportedCount: Int = 0,
    @JvmField val permissionNotes: List<String> = emptyList(),
  )

  internal data class ParsedData(
    val hideImported: Set<String>,
    val hideSkipped: Set<String>,
    val scImported: Set<String>,
    val scSkipped: Set<String>,
    val fileImported: Set<String>,
    val fileSkipped: Set<String>,
    val dialCodesImported: Map<String, String>,
    val dialCodesSkipped: Set<String>,
    val calendarEvents: List<CalendarEvent>,
  )

  suspend fun export(
    context: Context,
    uri: Uri,
    repo: HiderStateRepository,
    settingsRepo: SettingsRepository? = null,
    calendarRepo: CalendarRepository? = null,
  ) =
    withContext(Dispatchers.IO) {
      val json =
        buildExportJson(
          managedApps = repo.managedApps.value,
          shortcuts = repo.launchOptions.value.shortcuts,
          managedFolders = repo.managedFolders.value,
          dialCodeTags = repo.launchOptions.value.tags,
          settings = settingsRepo?.settings?.value,
          calendarEvents = calendarRepo?.exportEvents().orEmpty(),
        )
      checkNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use {
        it.write(json.toString(2))
      }
    }

  internal fun buildExportJson(
    managedApps: Set<String>,
    shortcuts: Set<String>,
    managedFolders: Set<String>,
    dialCodeTags: Map<String, String> = emptyMap(),
    settings: SettingsSnapshot? = null,
    calendarEvents: List<CalendarEvent> = emptyList(),
  ): JSONObject {
    val json =
      JSONObject()
        .put("version", CURRENT_VERSION)
        .put("hideApps", JSONArray(managedApps))
        .put("shortcutApps", JSONArray(shortcuts))
        .put("hideFiles", JSONArray(managedFolders))

    val portableCodes = JSONObject()
    for ((pkg, tag) in dialCodeTags) {
      if (pkg in managedApps && DialCodeKey.isPortable(tag)) {
        portableCodes.put(pkg, tag)
      }
    }
    json.put("dialCodes", portableCodes)

    if (settings != null) {
      json.put("settings", encodeSettings(settings))
    }

    if (calendarEvents.isNotEmpty()) {
      json.put("calendarEvents", encodeCalendarEvents(calendarEvents))
    }

    return json
  }

  suspend fun readBackupJson(context: Context, uri: Uri): JSONObject =
    withContext(Dispatchers.IO) {
      val json =
        checkNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use {
          JSONObject(it.readText())
        }
      validateHeader(json)
      json
    }

  suspend fun importFrom(context: Context, uri: Uri, repo: HiderStateRepository): ImportResult {
    val json = readBackupJson(context, uri)
    return importData(context, json, repo)
  }

  internal suspend fun importData(
    context: Context,
    json: JSONObject,
    repo: HiderStateRepository,
    calendarRepo: CalendarRepository? = null,
    settingsAppliedCount: Int = 0,
    permissionNotes: List<String> = emptyList(),
  ): ImportResult =
    withContext(Dispatchers.IO) {
      val parsed =
        parseData(
          json = json,
          managed = repo.managedApps.value,
          shortcuts = repo.launchOptions.value.shortcuts,
          folders = repo.managedFolders.value,
          existingDialTags = repo.launchOptions.value.tags,
        ) { pkg ->
          try {
            context.packageManager.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS)
            !pkg.contains("deltazero.amarok")
          } catch (_: PackageManager.NameNotFoundException) {
            false
          }
        }
      repo.mergeConfig(
        apps = parsed.hideImported,
        shortcuts = parsed.scImported,
        folders = parsed.fileImported,
        dialCodes = parsed.dialCodesImported,
      )
      val calendarImported = calendarRepo?.mergeEvents(parsed.calendarEvents) ?: 0
      ImportResult(
        hideImported = parsed.hideImported,
        hideSkipped = parsed.hideSkipped,
        scImported = parsed.scImported,
        scSkipped = parsed.scSkipped,
        fileImported = parsed.fileImported,
        fileSkipped = parsed.fileSkipped,
        dialCodeImported = parsed.dialCodesImported.keys,
        dialCodeSkipped = parsed.dialCodesSkipped,
        settingsAppliedCount = settingsAppliedCount,
        calendarImportedCount = calendarImported,
        permissionNotes = permissionNotes,
      )
    }

  internal fun validateHeader(json: JSONObject) {
    val version = json.optInt("version", 1)
    require(version in 1..CURRENT_VERSION && json.has("hideApps"))
  }

  internal fun hasAnyFolders(json: JSONObject): Boolean {
    val array = json.optJSONArray("hideFiles") ?: return false
    return array.length() > 0
  }

  internal fun parse(
    json: JSONObject,
    managed: Set<String>,
    shortcuts: Set<String>,
    folders: Set<String>,
    installed: (String) -> Boolean,
  ): ImportResult {
    val parsed = parseData(json, managed, shortcuts, folders, emptyMap(), installed)
    return ImportResult(
      hideImported = parsed.hideImported,
      hideSkipped = parsed.hideSkipped,
      scImported = parsed.scImported,
      scSkipped = parsed.scSkipped,
      fileImported = parsed.fileImported,
      fileSkipped = parsed.fileSkipped,
      dialCodeImported = parsed.dialCodesImported.keys,
      dialCodeSkipped = parsed.dialCodesSkipped,
    )
  }

  internal fun parseData(
    json: JSONObject,
    managed: Set<String>,
    shortcuts: Set<String>,
    folders: Set<String>,
    existingDialTags: Map<String, String>,
    installed: (String) -> Boolean,
  ): ParsedData {
    validateHeader(json)
    fun strings(key: String): Set<String> {
      if (!json.has(key)) return emptySet()
      val array = json.getJSONArray(key)
      return (0 until array.length()).map { array.getString(it) }.toSet()
    }
    val requested = strings("hideApps") - managed
    val apps = requested.filterTo(mutableSetOf(), installed)
    val allManaged = managed + apps
    val requestedPins = strings("shortcutApps") - shortcuts
    val pins = requestedPins.intersect(allManaged)
    val requestedFolders = strings("hideFiles") - folders
    val existing = folders.map { File(it).canonicalFile.toPath() }.toMutableList()
    val added = mutableSetOf<String>()
    val skipped = requestedFolders.toMutableSet()
    for (path in requestedFolders) {
      val folder = File(path)
      if (!folder.isAbsolute || !folder.isDirectory) continue
      val candidate = folder.canonicalFile.toPath()
      if (
        candidate.parent == null ||
          existing.any { it.startsWith(candidate) || candidate.startsWith(it) }
      )
        continue
      existing.add(candidate)
      added.add(candidate.toString())
      skipped.remove(path)
    }

    val dialImported = linkedMapOf<String, String>()
    val dialSkipped = mutableSetOf<String>()
    val usedTags = existingDialTags.values.toMutableSet()
    json.optJSONObject("dialCodes")?.let { dialObj ->
      val keys = dialObj.keys()
      while (keys.hasNext()) {
        val pkg = keys.next()
        val tag = dialObj.optString(pkg, "")
        if (pkg in existingDialTags) continue
        if (pkg in allManaged && DialCodeKey.isPortable(tag) && tag !in usedTags) {
          dialImported[pkg] = tag
          usedTags += tag
        } else {
          dialSkipped += pkg
        }
      }
    }

    val calendarEvents = parseCalendarEvents(json.optJSONArray("calendarEvents"))

    return ParsedData(
      hideImported = apps,
      hideSkipped = requested - apps,
      scImported = pins,
      scSkipped = requestedPins - pins,
      fileImported = added,
      fileSkipped = skipped,
      dialCodesImported = dialImported,
      dialCodesSkipped = dialSkipped,
      calendarEvents = calendarEvents,
    )
  }

  internal fun parseSettings(json: JSONObject): ImportedSettings? {
    val obj = json.optJSONObject("settings") ?: return null
    fun optBool(key: String): Boolean? = if (obj.has(key) && !obj.isNull(key)) obj.optBoolean(key) else null
    fun optInt(key: String): Int? =
      if (obj.has(key) && !obj.isNull(key)) (obj.opt(key) as? Number)?.toInt() else null
    fun optStr(key: String): String? =
      if (obj.has(key) && !obj.isNull(key)) obj.opt(key) as? String else null

    val appHiderMode =
      optStr("appHiderMode")?.let { key -> AppHiderMode.entries.find { it.key == key } }
    val fileHiderMode =
      optStr("fileHiderMode")?.let { key -> FileHiderMode.entries.find { it.key == key } }
    val lockTrigger =
      optStr("lockTrigger")?.let { key -> LockTrigger.entries.find { it.key == key } }
    val darkTheme =
      optInt("darkTheme")?.takeIf {
        it == AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM ||
          it == AppCompatDelegate.MODE_NIGHT_NO ||
          it == AppCompatDelegate.MODE_NIGHT_YES
      }
    val updateChannel =
      optStr("updateChannel")?.let { name ->
        UpdateUtil.UpdateChannel.entries.find { it.name == name }
      }
    val shellCommands =
      if (obj.has("shellCommands") && !obj.isNull("shellCommands")) {
        obj.optJSONArray("shellCommands")?.let { decodeCommands(it.toString()) }
      } else {
        null
      }

    return ImportedSettings(
      appHiderMode = appHiderMode,
      fileHiderMode = fileHiderMode,
      obfuscateFileHeader = optBool("obfuscateFileHeader"),
      obfuscateTextFile = optBool("obfuscateTextFile"),
      obfuscateTextFileEnhanced = optBool("obfuscateTextFileEnhanced"),
      xHideEnabled = optBool("xHideEnabled"),
      disableOnlyWithXHide = optBool("disableOnlyWithXHide"),
      password = optStr("password"),
      hasPassword = obj.has("password"),
      biometricAuth = optBool("biometricAuth"),
      lockTrigger = lockTrigger,
      disguise = optBool("disguise"),
      hideFromRecents = optBool("hideFromRecents"),
      blockScreenshots = optBool("blockScreenshots"),
      disableSecurityWhenUnhidden = optBool("disableSecurityWhenUnhidden"),
      disableToasts = optBool("disableToasts"),
      quickHideService = optBool("quickHideService"),
      panicButton = optBool("panicButton"),
      panicButtonColor = optInt("panicButtonColor"),
      panicButtonY = optInt("panicButtonY"),
      panicButtonLeftEdge = optBool("panicButtonLeftEdge"),
      autoHide = optBool("autoHide"),
      autoHideDelay = optInt("autoHideDelay")?.coerceAtLeast(0),
      intentApiEnabled = optBool("intentApiEnabled"),
      intentApiKey = optStr("intentApiKey"),
      hasIntentApiKey = obj.has("intentApiKey"),
      shellCommands = shellCommands,
      dynamicColor = optBool("dynamicColor"),
      darkTheme = darkTheme,
      invertTileColor = optBool("invertTileColor"),
      updateChannel = updateChannel,
      autoUpdate = optBool("autoUpdate"),
    )
  }

  private fun encodeSettings(s: SettingsSnapshot): JSONObject {
    val obj =
      JSONObject()
        .put("appHiderMode", s.appHiderMode.key)
        .put("fileHiderMode", s.fileHiderMode.key)
        .put("obfuscateFileHeader", s.obfuscateFileHeader)
        .put("obfuscateTextFile", s.obfuscateTextFile)
        .put("obfuscateTextFileEnhanced", s.obfuscateTextFileEnhanced)
        .put("xHideEnabled", s.xHideEnabled)
        .put("disableOnlyWithXHide", s.disableOnlyWithXHide)
        .put("password", s.password ?: JSONObject.NULL)
        .put("biometricAuth", s.biometricAuth)
        .put("lockTrigger", s.lockTrigger.key)
        .put("disguise", s.disguise)
        .put("hideFromRecents", s.hideFromRecents)
        .put("blockScreenshots", s.blockScreenshots)
        .put("disableSecurityWhenUnhidden", s.disableSecurityWhenUnhidden)
        .put("disableToasts", s.disableToasts)
        .put("quickHideService", s.quickHideService)
        .put("panicButton", s.panicButton)
        .put("panicButtonColor", s.panicButtonColor)
        .put("panicButtonY", s.panicButtonY)
        .put("panicButtonLeftEdge", s.panicButtonLeftEdge)
        .put("autoHide", s.autoHide)
        .put("autoHideDelay", s.autoHideDelay)
        .put("intentApiEnabled", s.intentApi.enabled)
        .put("intentApiKey", s.intentApi.key ?: JSONObject.NULL)
        .put("shellCommands", JSONArray(s.shellCommands.encodeCommands()))
        .put("dynamicColor", s.dynamicColor)
        .put("darkTheme", s.darkTheme)
        .put("invertTileColor", s.invertTileColor)
        .put("updateChannel", s.updateChannel.name)
        .put("autoUpdate", s.autoUpdate)
    return obj
  }

  private fun encodeCalendarEvents(events: List<CalendarEvent>): JSONArray {
    val array = JSONArray()
    for (event in events) {
      array.put(
        JSONObject()
          .put("id", event.id)
          .put("title", event.title)
          .put("date", event.date.toString())
          .put("start", event.start?.toString())
          .put("end", event.end?.toString())
          .put("repeat", event.repeat.name)
          .put("reminder", event.reminder.name)
      )
    }
    return array
  }

  private fun parseCalendarEvents(array: JSONArray?): List<CalendarEvent> {
    if (array == null) return emptyList()
    return buildList {
      for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        try {
          val id = obj.optString("id", "")
          val title = obj.optString("title", "")
          if (id.isBlank() || title.isBlank()) continue
          val date = LocalDate.parse(obj.getString("date"))
          val start = if (obj.has("start") && !obj.isNull("start")) LocalTime.parse(obj.getString("start")) else null
          val end = if (obj.has("end") && !obj.isNull("end")) LocalTime.parse(obj.getString("end")) else null
          val repeat = Repeat.entries.find { it.name == obj.optString("repeat") } ?: Repeat.NONE
          val reminder = Reminder.entries.find { it.name == obj.optString("reminder") } ?: Reminder.NONE
          add(CalendarEvent(id, title, date, start, end, repeat, reminder))
        } catch (_: Exception) {
          // Skip malformed event entries
        }
      }
    }
  }
}
