package io.github.jackwener.dsh.feature.conversation

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.capability.tools.hasAllFilesAccess
import io.github.jackwener.dsh.core.designsystem.BtnVariant
import io.github.jackwener.dsh.core.designsystem.DButton
import io.github.jackwener.dsh.core.designsystem.DDialog
import io.github.jackwener.dsh.core.designsystem.Dsh
import io.github.jackwener.dsh.core.designsystem.DshType
import io.github.jackwener.dsh.feature.settings.PermissionCatalog

/**
 * Asks for all-files access (#92: a working directory on shared storage): the system's "All files access"
 * page for this app on Android 11+, the storage permission on Android 10 (its settings page once denied
 * for good). [onResult] gets whether it is granted now.
 */
@Composable
fun rememberAllFilesAccessRequest(onResult: (Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    val result by rememberUpdatedState(onResult)
    val page = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result(hasAllFilesAccess(context)) }
    val runtime = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.none { it } && PermissionCatalog.permanentlyDenied(context, res.keys)) runCatching { page.launch(PermissionCatalog.appDetails(context)) }
        else result(hasAllFilesAccess(context))
    }
    return {
        val rt = PermissionCatalog.byId("files")?.runtime
        if (Build.VERSION.SDK_INT < 30 && rt != null) runtime.launch(rt.toTypedArray())
        else runCatching { page.launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:${context.packageName}"))) }
            // Some ROMs only have the list of apps.
            .recoverCatching { page.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            .onFailure { runCatching { page.launch(PermissionCatalog.appDetails(context)) } }
    }
}

/** A folder on shared storage was picked without all-files access: what it is for, then 去授权 (#92). */
@Composable
fun WorkdirAccessDialog(path: String, onGrant: () -> Unit, onDismiss: () -> Unit) {
    DDialog(onDismiss, stringResource(R.string.workdir_access_title), buttons = {
        DButton(stringResource(R.string.cancel), onDismiss, variant = BtnVariant.Outline)
        DButton(stringResource(R.string.go_grant), onGrant)
    }) {
        Text(stringResource(R.string.workdir_access_body, path), style = DshType.s14, color = Dsh.colors.labelSecondary)
    }
}
