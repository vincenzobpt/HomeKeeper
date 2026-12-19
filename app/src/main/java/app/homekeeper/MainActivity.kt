package app.homekeeper

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        firstRun()
        setContent { HomeKeeperTheme { MainScreen() } }
    }

    override fun onResume() {
        super.onResume()
        Privileged.refresh()
        Store.bump()
    }

    /** Starts with the launcher that is Home now, unless it is one the phone forces. */
    private fun firstRun() {
        val store = Store(this)
        if (store.target != null) return
        val current = Homes.current(this) ?: return
        if (current !in Homes.STOCK_LAUNCHERS && current != Homes.PAPER_MODE_HOME) store.target = current
    }
}

@Composable
private fun HomeKeeperTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val scheme: ColorScheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    MaterialTheme(colorScheme = scheme, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen() {
    val context = LocalContext.current
    val store = remember { Store(context) }
    val tick by Store.changes.collectAsStateWithLifecycle()
    val shizuku by Privileged.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var busy by remember { mutableStateOf(false) }
    var askDisable by remember { mutableStateOf(false) }

    val homes = remember(tick) { Homes.installed(context) }
    val current = remember(tick) { Homes.current(context) }
    val target = remember(tick) { store.target }
    val enabled = remember(tick) { store.enabled }
    val log = remember(tick) { store.entries() }
    val keeperOn = remember(tick) { KeeperService.isEnabled(context) }
    val locked = remember(tick) { KeeperService.isLockedInRecents(context) }

    // A force-stop turns the service off; put both back as soon as Shizuku can.
    LaunchedEffect(shizuku) {
        if (shizuku != ShizukuState.READY) return@LaunchedEffect
        if (!KeeperService.isEnabled(context)) KeeperService.enableWithShell(context)
        KeeperService.lockInRecents(context)
        Store.bump()
    }
    val notifications = remember(tick) { Notifier.canNotify(context) }
    val tclDisabled = remember(tick) { TclLauncher.isDisabled(context) }

    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { Store.bump() }

    fun restore() {
        if (busy) return
        busy = true
        scope.launch {
            val message = Fixer.check(context, manual = true)
            busy = false
            Store.bump()
            if (message != null) snackbar.showSnackbar(message)
        }
    }

    fun setTclDisabled(disabled: Boolean) {
        scope.launch {
            val message = TclLauncher.setDisabled(context, disabled)
            Store.bump()
            snackbar.showSnackbar(message)
        }
    }

    if (askDisable) {
        AlertDialog(
            onDismissRequest = { askDisable = false },
            title = { Text(stringResource(R.string.tcl_confirm_title)) },
            text = { Text(stringResource(R.string.tcl_confirm_text)) },
            confirmButton = {
                TextButton(onClick = { askDisable = false; setTclDisabled(true) }) {
                    Text(stringResource(R.string.tcl_disable))
                }
            },
            dismissButton = {
                TextButton(onClick = { askDisable = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }

    // Through Shizuku when it can, so no trip to the settings; otherwise the Accessibility page.
    fun turnOnKeeper() {
        scope.launch {
            val done = Privileged.state.value == ShizukuState.READY && KeeperService.enableWithShell(context)
            if (!done) context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Store.bump()
        }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 4.dp,
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                StatusCard(
                    enabled = enabled,
                    targetLabel = target?.let { Homes.label(context, it) },
                    healthy = shizuku == ShizukuState.READY && keeperOn && locked,
                    onToggle = {
                        store.enabled = it
                        if (it && !notifications) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    },
                )
            }

            item { SectionTitle(stringResource(R.string.section_setup)) }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        when (shizuku) {
                            ShizukuState.READY -> Requirement(true, stringResource(R.string.shizuku_ready), null)
                            ShizukuState.NO_PERMISSION -> Requirement(
                                false,
                                stringResource(R.string.shizuku_no_permission),
                                stringResource(R.string.shizuku_why),
                                stringResource(R.string.shizuku_allow),
                            ) { Privileged.requestPermission() }
                            ShizukuState.NOT_RUNNING -> Requirement(
                                false,
                                stringResource(R.string.shizuku_not_running),
                                stringResource(R.string.shizuku_why),
                                stringResource(R.string.shizuku_open),
                            ) { openShizuku(context) }
                            ShizukuState.NOT_INSTALLED -> Requirement(
                                false,
                                stringResource(R.string.shizuku_not_installed),
                                stringResource(R.string.shizuku_why),
                                stringResource(R.string.shizuku_get),
                            ) {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/thedjchi/Shizuku/releases")),
                                )
                            }
                        }
                        if (keeperOn) {
                            Requirement(true, stringResource(R.string.a11y_ok), null)
                        } else {
                            Requirement(
                                false,
                                stringResource(R.string.a11y_off),
                                stringResource(R.string.a11y_why),
                                stringResource(R.string.a11y_allow),
                            ) { turnOnKeeper() }
                        }
                        if (locked) {
                            Requirement(true, stringResource(R.string.locked_ok), null)
                        } else {
                            Requirement(
                                false,
                                stringResource(R.string.locked_off),
                                stringResource(R.string.locked_why),
                                stringResource(R.string.locked_allow),
                            ) {
                                scope.launch {
                                    KeeperService.lockInRecents(context)
                                    Store.bump()
                                }
                            }
                        }
                        if (notifications) {
                            Requirement(true, stringResource(R.string.notifications_ok), null)
                        } else {
                            Requirement(
                                false,
                                stringResource(R.string.notifications_off),
                                stringResource(R.string.notifications_why),
                                stringResource(R.string.notifications_allow),
                            ) { askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
                        }
                    }
                }
            }

            item { SectionTitle(stringResource(R.string.section_launcher)) }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        homes.forEach { home ->
                            LauncherRow(
                                home = home,
                                selected = home.packageName == target,
                                isCurrent = home.packageName == current,
                            ) {
                                store.target = home.packageName
                                restore()
                            }
                        }
                    }
                }
            }
            item {
                Button(
                    onClick = { restore() },
                    enabled = !busy && target != null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.restore_now))
                }
            }

            if (tclDisabled != null) {
                item { SectionTitle(stringResource(R.string.section_tcl)) }
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                        Requirement(
                            true,
                            stringResource(if (tclDisabled) R.string.tcl_disabled else R.string.tcl_enabled),
                            stringResource(R.string.tcl_why),
                            stringResource(if (tclDisabled) R.string.tcl_enable else R.string.tcl_disable),
                        ) { if (tclDisabled) setTclDisabled(false) else askDisable = true }
                    }
                }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle(stringResource(R.string.section_activity), Modifier.weight(1f))
                    if (log.isNotEmpty()) {
                        TextButton(onClick = { store.clearLog() }) { Text(stringResource(R.string.activity_clear)) }
                    }
                }
            }
            if (log.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.activity_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            } else {
                items(log) { entry -> LogRow(entry) }
            }
        }
    }

    LaunchedEffect(Unit) { Privileged.refresh() }
}

@Composable
private fun StatusCard(enabled: Boolean, targetLabel: String?, healthy: Boolean, onToggle: (Boolean) -> Unit) {
    val good = enabled && targetLabel != null && healthy
    val colors = MaterialTheme.colorScheme
    val (title, text) = when {
        targetLabel == null -> stringResource(R.string.status_no_target_title) to stringResource(R.string.status_no_target_text)
        !enabled -> stringResource(R.string.status_off_title) to stringResource(R.string.status_off_text)
        else -> stringResource(R.string.status_on_title, targetLabel) to stringResource(R.string.status_on_text, targetLabel)
    }
    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (good) colors.primaryContainer else colors.surfaceContainerHigh,
            contentColor = if (good) colors.onPrimaryContainer else colors.onSurface,
        ),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(Modifier.size(56.dp))
                Spacer(Modifier.weight(1f))
                Text(stringResource(R.string.status_switch), style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.width(12.dp))
                Switch(checked = enabled, onCheckedChange = onToggle)
            }
            Spacer(Modifier.padding(top = 16.dp))
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.padding(top = 4.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun AppIcon(modifier: Modifier) {
    val context = LocalContext.current
    val bitmap = remember { context.packageManager.getApplicationIcon(context.packageName).toBitmap(192, 192).asImageBitmap() }
    Image(bitmap = bitmap, contentDescription = null, modifier = modifier.clip(RoundedCornerShape(50)))
}

@Composable
private fun Requirement(ok: Boolean, title: String, detail: String?, action: String? = null, onAction: () -> Unit = {}) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        StateIcon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.Warning, if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (action != null) {
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun StateIcon(icon: ImageVector, tint: Color) {
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
}

@Composable
private fun LauncherRow(home: HomeApp, selected: Boolean, isCurrent: Boolean, onClick: () -> Unit) {
    val icon = remember(home.packageName) { home.icon?.toBitmap(144, 144)?.asImageBitmap() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        if (icon != null) {
            Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(40.dp))
        } else {
            Icon(painterResource(R.drawable.ic_notification), contentDescription = null, modifier = Modifier.size(40.dp))
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(home.label, style = MaterialTheme.typography.bodyLarge)
            if (isCurrent) {
                Text(
                    stringResource(R.string.launcher_current),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        RadioButton(selected = selected, onClick = onClick)
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 4.dp, top = 8.dp),
    )
}

@Composable
private fun LogRow(entry: LogEntry) {
    // Seconds matter here: they show how fast a restore followed the change.
    val pattern = if (DateUtils.isToday(entry.time)) "HH:mm:ss" else "d MMM HH:mm"
    val time = java.text.SimpleDateFormat(pattern, java.util.Locale.getDefault()).format(entry.time)
    Row(Modifier.padding(horizontal = 4.dp)) {
        Text(
            time,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(92.dp),
        )
        Text(entry.text, style = MaterialTheme.typography.bodySmall)
    }
}

private fun openShizuku(context: Context) {
    context.packageManager.getLaunchIntentForPackage(Privileged.SHIZUKU_PACKAGE)?.let(context::startActivity)
}
