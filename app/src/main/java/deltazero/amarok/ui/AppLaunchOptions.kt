package deltazero.amarok.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import deltazero.amarok.R
import deltazero.amarok.core.HiderStateRepository
import deltazero.amarok.utils.AppInfoUtil.AppInfo
import deltazero.amarok.utils.DialCodeKey
import deltazero.amarok.utils.DialCodes
import deltazero.amarok.utils.ShortcutUtil
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AppLaunchOptions(app: AppInfo, repo: HiderStateRepository) {
  val context = LocalContext.current
  val options by repo.launchOptions.collectAsState()
  val pkg = app.packageName()
  val hasCode = pkg in options.tags
  val pinned = pkg in options.shortcuts
  val scope = rememberCoroutineScope()
  var editing by remember { mutableStateOf(false) }
  Row(
    Modifier.fillMaxWidth()
      .background(MaterialTheme.colorScheme.surfaceContainer)
      .padding(start = 56.dp, end = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    TextButton(onClick = { editing = true }) {
      Text(stringResource(if (hasCode) R.string.dial_code_edit else R.string.dial_code_set))
    }
    Spacer(Modifier.weight(1f))
    Row(
      Modifier.toggleable(value = pinned, role = Role.Checkbox) { enable ->
          if (enable && !ShortcutUtil.pin(context, pkg)) {
            Toast.makeText(context, R.string.shortcut_not_supported, Toast.LENGTH_SHORT).show()
          } else {
            scope.launch { repo.setShortcut(pkg, enable) }
          }
        }
        .heightIn(min = 48.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(stringResource(R.string.create_shortcut), style = MaterialTheme.typography.labelMedium)
      Checkbox(checked = pinned, onCheckedChange = null, modifier = Modifier.padding(start = 12.dp))
    }
  }
  if (!editing) return
  var code by remember { mutableStateOf("") }
  var visible by remember { mutableStateOf(false) }
  var error by remember { mutableIntStateOf(0) }
  var saving by remember { mutableStateOf(false) }

  fun save(clear: Boolean) {
    if (saving) return
    val digits = code
    saving = true
    scope.launch {
      error =
        try {
          when {
            clear -> repo.setDialCodeTag(pkg, null)
            !DialCodes.valid(digits) -> R.string.dial_code_invalid
            digits == DialCodes.AMAROK -> R.string.dial_code_reserved
            else -> {
              val tag = withContext(Dispatchers.IO) { DialCodeKey.tag(digits, true) }
              if (tag == null) R.string.dial_code_error else repo.setDialCodeTag(pkg, tag)
            }
          }
        } catch (_: IOException) {
          R.string.dial_code_error
        }
      saving = false
      if (error == 0) editing = false
    }
  }

  AlertDialog(
    onDismissRequest = { if (!saving) editing = false },
    title = { Text(stringResource(R.string.dial_code_title, app.label())) },
    text = {
      Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(stringResource(R.string.dial_code_help))
        OutlinedTextField(
          value = code,
          onValueChange = {
            code = it
            error = 0
          },
          enabled = !saving,
          singleLine = true,
          label = { Text(stringResource(R.string.dial_code_hint)) },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
          visualTransformation =
            if (visible) VisualTransformation.None else PasswordVisualTransformation(),
          trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
              Icon(
                if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                stringResource(R.string.dial_code_visibility),
              )
            }
          },
          isError = error != 0,
          supportingText = { if (error != 0) Text(stringResource(error)) },
        )
        if (hasCode)
          TextButton(enabled = !saving, onClick = { save(true) }) {
            Text(stringResource(R.string.dial_code_remove), color = MaterialTheme.colorScheme.error)
          }
      }
    },
    confirmButton = {
      TextButton(enabled = !saving, onClick = { save(false) }) {
        Text(stringResource(R.string.dial_code_save))
      }
    },
    dismissButton = {
      TextButton(enabled = !saving, onClick = { editing = false }) {
        Text(stringResource(R.string.cancel))
      }
    },
  )
}
