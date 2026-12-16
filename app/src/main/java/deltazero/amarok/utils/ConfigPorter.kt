package deltazero.amarok.utils

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import deltazero.amarok.core.HiderStateRepository
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Compatible with the v0.10 JSON format. Never transfer dial codes or hidden state. */
object ConfigPorter {
  data class ImportResult(
    @JvmField val hideImported: Set<String>,
    @JvmField val hideSkipped: Set<String>,
    @JvmField val scImported: Set<String>,
    @JvmField val scSkipped: Set<String>,
    @JvmField val fileImported: Set<String>,
    @JvmField val fileSkipped: Set<String>,
  )

  suspend fun export(context: Context, uri: Uri, repo: HiderStateRepository) =
    withContext(Dispatchers.IO) {
      val json =
        JSONObject()
          .put("version", 1)
          .put("hideApps", JSONArray(repo.managedApps.value))
          .put("shortcutApps", JSONArray(repo.launchOptions.value.shortcuts))
          .put("hideFiles", JSONArray(repo.managedFolders.value))
      checkNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use {
        it.write(json.toString(2))
      }
    }

  suspend fun importFrom(context: Context, uri: Uri, repo: HiderStateRepository) =
    withContext(Dispatchers.IO) {
      val json =
        checkNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use {
          JSONObject(it.readText())
        }
      val result =
        parse(
          json,
          repo.managedApps.value,
          repo.launchOptions.value.shortcuts,
          repo.managedFolders.value,
        ) { pkg ->
          try {
            context.packageManager.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS)
            !pkg.contains("deltazero.amarok")
          } catch (_: PackageManager.NameNotFoundException) {
            false
          }
        }
      repo.mergeConfig(result.hideImported, result.scImported, result.fileImported)
      result
    }

  internal fun parse(
    json: JSONObject,
    managed: Set<String>,
    shortcuts: Set<String>,
    folders: Set<String>,
    installed: (String) -> Boolean,
  ): ImportResult {
    require(json.optInt("version", 1) == 1 && json.has("hideApps"))
    fun strings(key: String): Set<String> {
      if (!json.has(key)) return emptySet()
      val array = json.getJSONArray(key)
      return (0 until array.length()).map { array.getString(it) }.toSet()
    }
    val requested = strings("hideApps") - managed
    val apps = requested.filterTo(mutableSetOf(), installed)
    val requestedPins = strings("shortcutApps") - shortcuts
    val pins = requestedPins.intersect(managed + apps)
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
    return ImportResult(apps, requested - apps, pins, requestedPins - pins, added, skipped)
  }
}
