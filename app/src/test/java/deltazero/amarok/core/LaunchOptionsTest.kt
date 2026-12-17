package deltazero.amarok.core

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import deltazero.amarok.R
import deltazero.amarok.receivers.DialerReceiver
import deltazero.amarok.ui.DialerLaunchActivity
import deltazero.amarok.ui.ShortcutLaunchActivity
import deltazero.amarok.utils.ConfigPorter
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class LaunchOptionsTest {
  private val context: Context = ApplicationProvider.getApplicationContext()

  @Test
  fun bothDialerActionsReachTheReceiverButLaunchActivitiesArePrivate() {
    val pm = context.packageManager
    for (action in
      listOf("android.provider.Telephony.SECRET_CODE", "android.telephony.action.SECRET_CODE")) {
      val intent = Intent(action, Uri.parse("android_secret_code://0012"))
      assertTrue(
        pm.queryBroadcastReceivers(intent, 0).any {
          it.activityInfo.name == DialerReceiver::class.java.name
        }
      )
    }
    for (entry in listOf(DialerLaunchActivity::class.java, ShortcutLaunchActivity::class.java)) {
      assertFalse(pm.getActivityInfo(ComponentName(context, entry), 0).exported)
    }
  }

  @Test
  fun tagsAreUniqueAndDisappearOnRemovalButSurviveConfigMerge() = runBlocking {
    withTimeout(10000) {
      val repo = HiderStateRepository(context)
      repo.load()
      repo.setManagedApps(setOf("a", "b"))
      assertEquals(0, repo.setDialCodeTag("a", "tag1"))
      assertEquals(0, repo.setDialCodeTag("b", "tag2"))
      assertEquals(R.string.dial_code_taken, repo.setDialCodeTag("b", "tag1"))
      assertEquals(R.string.dial_code_error, repo.setDialCodeTag("other", "tag3"))
      repo.mergeConfig(setOf("c"), setOf("a", "c", "unknown"), emptySet())
      val options = repo.launchOptions.first { "c" in it.shortcuts }
      assertEquals(setOf("a", "c"), options.shortcuts)
      assertEquals("a", options.target("tag1"))
      assertEquals("b", options.target("tag2"))
      repo.removeManagedApp("a")
      repo.addManagedApp("a")
      val after = repo.launchOptions.first { "a" !in it.shortcuts }
      assertNull(after.target("tag1"))
      assertEquals(0, repo.setDialCodeTag("a", "tag1"))
      assertEquals(0, repo.setDialCodeTag("a", null))
      assertEquals(0, repo.setDialCodeTag("b", "tag1"))
    }
  }

  @Test
  fun legacyImportDeduplicatesAppsAndRejectsOrphanPinsAndOverlappingFolders() {
    val dir = File(context.cacheDir, "photos").apply { mkdirs() }
    val child = File(dir, "nested").apply { mkdirs() }
    val json =
      JSONObject(
        """{"version":1,"hideApps":["a","b","b","missing"],"shortcutApps":["a","b","orphan"],"hideFiles":["${dir.path}","${child.path}"]}"""
      )
    val result = ConfigPorter.parse(json, setOf("a"), emptySet(), emptySet()) { it != "missing" }
    assertEquals(setOf("b"), result.hideImported)
    assertEquals(setOf("missing"), result.hideSkipped)
    assertEquals(setOf("a", "b"), result.scImported)
    assertEquals(setOf("orphan"), result.scSkipped)
    assertEquals(setOf(dir.canonicalPath), result.fileImported)
    assertTrue(child.path in result.fileSkipped)
  }
}
