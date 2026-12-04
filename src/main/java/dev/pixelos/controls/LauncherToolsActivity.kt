package dev.pixelos.controls

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pixelos.controls.ui.ComplementsTheme
import dev.pixelos.controls.ui.DockSearchOptions
import dev.pixelos.controls.ui.SettingsGroup
import dev.pixelos.controls.ui.TaskbarOptions
import dev.pixelos.controls.ui.ToggleRow
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class LauncherToolsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ComplementsTheme { LauncherSettings(this) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LauncherSettings(activity: LauncherToolsActivity) {
    val launcherVersion = remember(activity) {
        try {
            activity.packageManager.getPackageInfo(LauncherOptions.PIXEL_LAUNCHER, 0).longVersionCode
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }
    val compatible = Build.VERSION.SDK_INT == LauncherOptions.SUPPORTED_ANDROID_API &&
        launcherVersion == LauncherOptions.SUPPORTED_LAUNCHER_VERSION.toLong()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val paneState = rememberSaveableStateHolder()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var pendingChanges by rememberSaveable { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(StandaloneLauncherOptions.taskbarEnabled(activity)) }
    var reloading by remember { mutableStateOf(false) }
    var showScope by rememberSaveable { mutableStateOf(false) }
    val changed = { pendingChanges = true }
    val subtitle = when {
        launcherVersion == null -> "未安装 Pixel 启动器"
        compatible -> "Pixel Launcher $launcherVersion"
        else -> "当前为 $launcherVersion，仅支持 907"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.app_name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                actions = {
                    FilledTonalButton(
                        modifier = Modifier.padding(end = 12.dp),
                        enabled = compatible && !reloading,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        onClick = {
                            reloading = true
                            scope.launch {
                                try {
                                    if (restartLauncher(activity.applicationContext)) {
                                        pendingChanges = false
                                        delay(150)
                                        val opened = runCatching {
                                            activity.startActivity(Intent(Intent.ACTION_MAIN)
                                                .addCategory(Intent.CATEGORY_HOME)
                                                .setPackage(LauncherOptions.PIXEL_LAUNCHER))
                                        }.isSuccess
                                        if (!opened) snackbar.showSnackbar("桌面已重载，请按 Home 返回")
                                    } else {
                                        snackbar.showSnackbar("无法重载桌面。请启用 LSPosed 作用域或授予 Root 权限。")
                                    }
                                } finally {
                                    reloading = false
                                }
                            }
                        }
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (reloading) "重载中" else "重载桌面")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Row(
                        modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text(subtitle, style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (pendingChanges) "设置已保存，重载桌面后生效" else "LSPosed 作用域 · Pixel 启动器",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { showScope = true }) {
                            Icon(Icons.Default.Info, contentDescription = "查看作用域")
                        }
                    }
                }
                PrimaryTabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.surface) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("最近任务栏") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Dock 搜索框") })
                }
                paneState.SaveableStateProvider(tab) {
                    Column(
                        Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp)
                    ) {
                        if (tab == 0) {
                            SettingsGroup {
                                ToggleRow("启用最近任务栏", "在竖屏手势导航下使用 Pixel 启动器自带的任务栏。",
                                    enabled, onChange = {
                                        StandaloneLauncherOptions.setTaskbarEnabled(activity, it)
                                        enabled = it
                                        changed()
                                    })
                            }
                            if (enabled) TaskbarOptions(enabled = true, onChanged = changed)
                        } else {
                            DockSearchOptions(onChanged = changed)
                        }
                    }
                }
            }
        }
    }

    if (showScope) {
        AlertDialog(
            onDismissRequest = { showScope = false },
            title = { Text("LSPosed 作用域") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("启用本模块并勾选 Pixel 启动器。")
                    Text(LauncherOptions.PIXEL_LAUNCHER, style = MaterialTheme.typography.bodySmall)
                    Text("如果同时使用 PixelOS 优化，请关闭其中的最近任务栏，并将 Dock 搜索框调为「跟随启动器」。")
                }
            },
            confirmButton = { TextButton(onClick = { showScope = false }) { Text("完成") } }
        )
    }
}

private suspend fun restartLauncher(context: Context): Boolean = withContext(Dispatchers.IO) {
    val generation = runCatching { StandaloneLauncherOptions.requestReload(context) }.getOrNull()
    if (generation != null) {
        val acknowledged = withTimeoutOrNull(1_500) {
            while (!StandaloneLauncherOptions.acknowledged(context, generation)) delay(50)
            true
        } == true
        if (acknowledged) return@withContext true
    }

    // During first setup the running Launcher may not have loaded the module yet.
    val userId = Process.myUid() / 100_000
    runCatching {
        val command = "am force-stop --user $userId ${LauncherOptions.PIXEL_LAUNCHER}"
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true)
            .redirectOutput(File("/dev/null")).start()
        try {
            process.waitFor(8, TimeUnit.SECONDS) && process.exitValue() == 0
        } finally {
            if (process.isAlive) process.destroy()
        }
    }.getOrDefault(false)
}
