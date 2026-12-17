package deltazero.amarok.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import deltazero.amarok.R
import deltazero.amarok.utils.DialCodeKey
import deltazero.amarok.utils.DialCodes
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private val Context.hiderStateDataStore: DataStore<Preferences> by
  preferencesDataStore("hider_state")

/**
 * Persists managed item lists and hidden item lists. Kept in a separate DataStore from settings so
 * that frequent hide/unhide operations don't trigger spurious recompositions of the settings UI.
 */
@Singleton
class HiderStateRepository @Inject constructor(@ApplicationContext context: Context) {

  private val dataStore = context.applicationContext.hiderStateDataStore
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  lateinit var managedApps: StateFlow<Set<String>>
    private set

  lateinit var managedFolders: StateFlow<Set<String>>
    private set

  lateinit var hiddenApps: StateFlow<Set<String>>
    private set

  // Keep the origin of the reveal across process restarts. Opening the last app individually
  // leaves the same hidden set as "reveal all", but must not start Quick Hide.
  lateinit var appsRevealedTogether: StateFlow<Boolean>
    private set

  lateinit var hiddenFolders: StateFlow<Set<String>>
    private set

  data class LaunchOptions(
    val tags: Map<String, String> = emptyMap(),
    val shortcuts: Set<String> = emptySet(),
  ) {
    fun target(tag: String?): String? = DialCodes.findTarget(tag, tags.keys, tags::get)

    fun targetForCode(
      code: String?,
      matcher: (String, String) -> Boolean = DialCodeKey::matches,
    ): String? = DialCodes.findTargetByCode(code, tags, matcher)
  }

  lateinit var launchOptions: StateFlow<LaunchOptions>
    private set

  // Hider reads all four values synchronously when deciding how to handle a cold-start toggle.
  suspend fun load() {
    val prefs = dataStore.data.stateIn(scope)
    launchOptions = prefs.map { it.launchOptions() }.stateIn(scope)
    managedApps = prefs.map { it[Keys.MANAGED_APPS].orEmpty() }.stateIn(scope)
    managedFolders = prefs.map { it[Keys.MANAGED_FOLDERS].orEmpty() }.stateIn(scope)
    hiddenApps =
      prefs
        .map { it[Keys.HIDDEN_APPS].orEmpty().intersect(it[Keys.MANAGED_APPS].orEmpty()) }
        .stateIn(scope)
    appsRevealedTogether =
      prefs
        .map {
          it[Keys.APPS_REVEALED_TOGETHER] == true &&
            it[Keys.MANAGED_APPS].orEmpty().isNotEmpty() &&
            it[Keys.HIDDEN_APPS].orEmpty().isEmpty()
        }
        .stateIn(scope)
    hiddenFolders =
      prefs
        .map { it[Keys.HIDDEN_FOLDERS].orEmpty().intersect(it[Keys.MANAGED_FOLDERS].orEmpty()) }
        .stateIn(scope)
  }

  private fun Preferences.launchOptions(): LaunchOptions {
    val managed = this[Keys.MANAGED_APPS].orEmpty()
    return LaunchOptions(
      managed.mapNotNull { pkg -> this[Keys.tag(pkg)]?.let { pkg to it } }.toMap(),
      this[Keys.SHORTCUTS].orEmpty().intersect(managed),
    )
  }

  // Validate uniqueness and membership against the same revision as the write.
  suspend fun setDialCodeTag(pkg: String, tag: String?): Int {
    var error = 0
    dataStore.edit { prefs ->
      val owner = prefs.launchOptions().target(tag)
      when {
        pkg !in prefs[Keys.MANAGED_APPS].orEmpty() -> error = R.string.dial_code_error
        tag == null -> prefs.remove(Keys.tag(pkg))
        owner != null && owner != pkg -> error = R.string.dial_code_taken
        else -> prefs[Keys.tag(pkg)] = tag
      }
    }
    return error
  }

  suspend fun setDialCode(pkg: String, code: String?): Int {
    if (code == null) return setDialCodeTag(pkg, null)
    if (!DialCodes.valid(code)) return R.string.dial_code_invalid
    if (code == DialCodes.AMAROK) return R.string.dial_code_reserved
    val portableTag = DialCodeKey.createPortableTag(code) ?: return R.string.dial_code_error
    var error = 0
    dataStore.edit { prefs ->
      val managed = prefs[Keys.MANAGED_APPS].orEmpty()
      val owner = prefs.launchOptions().targetForCode(code)
      when {
        pkg !in managed -> error = R.string.dial_code_error
        owner != null && owner != pkg -> error = R.string.dial_code_taken
        else -> prefs[Keys.tag(pkg)] = portableTag
      }
    }
    return error
  }

  suspend fun setShortcut(pkg: String, enabled: Boolean) {
    dataStore.edit { prefs ->
      val shortcuts = prefs[Keys.SHORTCUTS].orEmpty()
      prefs[Keys.SHORTCUTS] =
        if (enabled && pkg in prefs[Keys.MANAGED_APPS].orEmpty()) shortcuts + pkg
        else shortcuts - pkg
    }
  }

  private fun MutablePreferences.replaceApps(apps: Set<String>) {
    (this[Keys.MANAGED_APPS].orEmpty() - apps).forEach { remove(Keys.tag(it)) }
    this[Keys.SHORTCUTS] = this[Keys.SHORTCUTS].orEmpty().intersect(apps)
    if (apps.isEmpty()) remove(Keys.APPS_REVEALED_TOGETHER)
    this[Keys.MANAGED_APPS] = apps
    this[Keys.HIDDEN_APPS] = this[Keys.HIDDEN_APPS].orEmpty().intersect(apps)
  }

  suspend fun mergeConfig(
    apps: Set<String>,
    shortcuts: Set<String>,
    folders: Set<String>,
    dialCodes: Map<String, String> = emptyMap(),
  ) {
    dataStore.edit { prefs ->
      val managed = prefs[Keys.MANAGED_APPS].orEmpty() + apps
      prefs[Keys.MANAGED_APPS] = managed
      prefs[Keys.SHORTCUTS] = (prefs[Keys.SHORTCUTS].orEmpty() + shortcuts).intersect(managed)
      prefs[Keys.MANAGED_FOLDERS] = prefs[Keys.MANAGED_FOLDERS].orEmpty() + folders
      val usedTags = prefs.launchOptions().tags.values.toMutableSet()
      for ((pkg, tag) in dialCodes) {
        if (pkg !in managed || !DialCodeKey.isPortable(tag)) continue
        if (prefs[Keys.tag(pkg)] != null || tag in usedTags) continue
        prefs[Keys.tag(pkg)] = tag
        usedTags += tag
      }
    }
  }

  // Setters

  suspend fun setManagedApps(apps: Set<String>) = dataStore.edit { it.replaceApps(apps) }

  suspend fun addManagedApp(pkgName: String) =
    dataStore.edit { prefs ->
      prefs[Keys.MANAGED_APPS] = (prefs[Keys.MANAGED_APPS] ?: emptySet()) + pkgName
    }

  internal suspend fun removeManagedApp(pkgName: String) =
    removeVisible(pkgName, Keys.MANAGED_APPS, Keys.HIDDEN_APPS, managedApps)

  suspend fun setManagedFolders(folders: Set<String>) =
    dataStore.edit {
      it[Keys.MANAGED_FOLDERS] = folders
      it[Keys.HIDDEN_FOLDERS] = (it[Keys.HIDDEN_FOLDERS] ?: emptySet()).intersect(folders)
    }

  suspend fun addManagedFolder(path: String) =
    dataStore.edit { prefs ->
      prefs[Keys.MANAGED_FOLDERS] = (prefs[Keys.MANAGED_FOLDERS] ?: emptySet()) + path
    }

  internal suspend fun removeManagedFolder(path: String) =
    removeVisible(path, Keys.MANAGED_FOLDERS, Keys.HIDDEN_FOLDERS, managedFolders)

  private suspend fun removeVisible(
    key: String,
    managedKey: Preferences.Key<Set<String>>,
    hiddenKey: Preferences.Key<Set<String>>,
    managed: StateFlow<Set<String>>,
  ) {
    val updated =
      dataStore.edit { prefs ->
        if (key !in prefs[hiddenKey].orEmpty()) {
          val remaining = prefs[managedKey].orEmpty() - key
          if (managedKey == Keys.MANAGED_APPS) prefs.replaceApps(remaining)
          else prefs[managedKey] = remaining
        }
      }
    // Keep the controller's reservation until its target snapshot reflects the edit.
    if (key !in updated[managedKey].orEmpty()) managed.first { key !in it }
  }

  // Hidden-state writes must only be performed by Hider after the corresponding hide/unhide
  // side effect succeeds. UI and other callers should change managed items, not hidden state.
  suspend fun setHiddenApps(apps: Set<String>) =
    dataStore.edit {
      it[Keys.HIDDEN_APPS] = apps.intersect(it[Keys.MANAGED_APPS] ?: emptySet())
      it.remove(Keys.APPS_REVEALED_TOGETHER)
    }

  suspend fun setHiddenFolders(folders: Set<String>) =
    dataStore.edit {
      it[Keys.HIDDEN_FOLDERS] = folders.intersect(it[Keys.MANAGED_FOLDERS] ?: emptySet())
    }

  suspend fun addManagedApps(apps: Set<String>) {
    if (apps.isEmpty()) return
    dataStore.edit { it[Keys.MANAGED_APPS] = (it[Keys.MANAGED_APPS] ?: emptySet()) + apps }
  }

  suspend fun removeManagedApps(apps: Set<String>) {
    if (apps.isEmpty()) return
    dataStore.edit {
      val managed = (it[Keys.MANAGED_APPS] ?: emptySet()) - apps
      it.replaceApps(managed)
    }
  }

  suspend fun addManagedFolders(folders: Set<String>) {
    if (folders.isEmpty()) return
    dataStore.edit { it[Keys.MANAGED_FOLDERS] = (it[Keys.MANAGED_FOLDERS] ?: emptySet()) + folders }
  }

  suspend fun removeManagedFolders(folders: Set<String>) {
    if (folders.isEmpty()) return
    dataStore.edit {
      val managed = (it[Keys.MANAGED_FOLDERS] ?: emptySet()) - folders
      it[Keys.MANAGED_FOLDERS] = managed
      it[Keys.HIDDEN_FOLDERS] = (it[Keys.HIDDEN_FOLDERS] ?: emptySet()).intersect(managed)
    }
  }

  enum class Target {
    APP,
    FOLDER,
  }

  enum class Visibility {
    HIDDEN,
    PARTIAL,
    VISIBLE,
  }

  // Managed lists can change during processing. Read all four sets at the same DataStore revision.
  suspend fun visibility(): Visibility {
    val prefs = dataStore.data.first()
    val apps = prefs[Keys.MANAGED_APPS].orEmpty()
    val folders = prefs[Keys.MANAGED_FOLDERS].orEmpty()
    val hiddenApps = prefs[Keys.HIDDEN_APPS].orEmpty()
    val hiddenFolders = prefs[Keys.HIDDEN_FOLDERS].orEmpty()
    val hidden = apps.count { it in hiddenApps } + folders.count { it in hiddenFolders }
    return when (hidden) {
      0 -> Visibility.VISIBLE
      apps.size + folders.size -> Visibility.HIDDEN
      else -> Visibility.PARTIAL
    }
  }

  suspend fun updateHidden(
    target: Target,
    keys: Set<String>,
    action: Hider.Action,
    bulk: Boolean = false,
  ): Int {
    val managedKey = if (target == Target.APP) Keys.MANAGED_APPS else Keys.MANAGED_FOLDERS
    val hiddenKey = if (target == Target.APP) Keys.HIDDEN_APPS else Keys.HIDDEN_FOLDERS
    var changed = 0
    dataStore.edit { prefs ->
      val managed = prefs[managedKey].orEmpty()
      val before = prefs[hiddenKey].orEmpty().intersect(managed)
      val after =
        when (action) {
          Hider.Action.HIDE -> before + keys.intersect(managed)
          Hider.Action.UNHIDE -> before - keys
        }
      prefs[hiddenKey] = after
      if (target == Target.APP) {
        prefs[Keys.APPS_REVEALED_TOGETHER] =
          bulk && action == Hider.Action.UNHIDE && after.isEmpty() && managed.isNotEmpty()
      }
      changed = kotlin.math.abs(after.size - before.size)
    }
    return changed
  }

  // Preference keys

  private object Keys {
    fun tag(pkg: String) = stringPreferencesKey("dialCode.$pkg")

    val SHORTCUTS = stringSetPreferencesKey("shortcutPkgNames")
    val MANAGED_APPS = stringSetPreferencesKey("hidePkgNames")
    val MANAGED_FOLDERS = stringSetPreferencesKey("hideFilePath")
    val APPS_REVEALED_TOGETHER = booleanPreferencesKey("appsRevealedTogether")
    val HIDDEN_APPS = stringSetPreferencesKey("hiddenApps")
    val HIDDEN_FOLDERS = stringSetPreferencesKey("hiddenFolders")
  }
}
