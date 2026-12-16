package deltazero.amarok.ui.settings

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import deltazero.amarok.R
import deltazero.amarok.core.HiderStateRepository
import deltazero.amarok.ui.ImportResultActivity
import deltazero.amarok.utils.ConfigPorter
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ConfigSection(repo: HiderStateRepository) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  fun message(id: Int) = Toast.makeText(context, id, Toast.LENGTH_SHORT).show()
  fun perform(error: Int, block: suspend () -> Unit) {
    scope.launch {
      try {
        block()
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        message(error)
      }
    }
  }
  val export =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
      uri ->
      if (uri != null)
        perform(R.string.export_failed) {
          ConfigPorter.export(context, uri, repo)
          message(R.string.export_success)
        }
    }
  val importer =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null)
        perform(R.string.import_failed) {
          val result = ConfigPorter.importFrom(context, uri, repo)
          context.startActivity(ImportResultActivity.buildIntent(context, result))
        }
    }
  PreferenceGroupHeader(stringResource(R.string.data_category_title))
  ClickPreferenceItem(
    stringResource(R.string.export_config),
    stringResource(R.string.export_config_description),
    prefIcon(Icons.Outlined.FileUpload),
  ) {
    val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
    export.launch("amarok_config_$stamp.json")
  }
  ClickPreferenceItem(
    stringResource(R.string.import_config),
    stringResource(R.string.import_config_description),
    prefIcon(Icons.Outlined.FileDownload),
  ) {
    importer.launch(arrayOf("*/*"))
  }
}
