package dev.pixelos.controls.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import dev.pixelos.controls.LauncherOptions

@Composable
internal fun TaskbarOptions(enabled: Boolean, onChanged: () -> Unit = {}) {
    val context = LocalContext.current
    var options by remember(context) { mutableStateOf(LauncherOptions.taskbar(context)) }
    var choosingAllAppsSide by rememberSaveable { mutableStateOf(false) }
    fun save(iconScale: Int = options.iconScale(), scale: Int = options.scale(), pinnedLimit: Int = options.pinnedLimit(),
             drawerMotion: Boolean = options.drawerMotion(), drawerSwipe: Boolean = options.drawerSwipe(),
             background: Boolean = options.background(), nativePreview: Boolean = options.nativePreview(),
             hideOverviewButtons: Boolean = options.hideOverviewButtons(),
             allAppsRight: Boolean = options.allAppsRight(), hideNavHandle: Boolean = options.hideNavHandle(),
             removeNavInset: Boolean = options.removeNavInset()) {
        options = LauncherOptions.Taskbar(iconScale, scale, pinnedLimit, drawerMotion, drawerSwipe,
            background, nativePreview, hideOverviewButtons, allAppsRight, hideNavHandle, removeNavInset)
        LauncherOptions.saveTaskbar(context, options)
        onChanged()
    }

    GroupTitle("任务栏布局")
    SettingsGroup {
        SettingRow("「所有应用」按钮位置",
            if (options.allAppsRight()) "右侧" else "左侧（默认）",
            onClick = if (enabled) ({ choosingAllAppsSide = true }) else null,
            trailing = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) })
        ToggleRow("显示任务栏背景", value = options.background(), enabled = enabled) {
            save(background = it)
        }
        ToggleRow("隐藏底部平板导航条", value = options.hideNavHandle() || options.removeNavInset(),
            enabled = enabled && !options.removeNavInset()) {
            save(hideNavHandle = it)
        }
        ToggleRow("彻底关闭平板导航条", "取消底部预留空间，保留系统手势。", options.removeNavInset(), enabled) {
            save(removeNavInset = it)
        }
        if (options.background()) {
            SliderRow("任务栏大小", value = options.scale(),
                range = LauncherOptions.MIN_TASKBAR_SCALE..LauncherOptions.MAX_TASKBAR_SCALE,
                unit = "%", steps = 9, enabled = enabled) { save(scale = it) }
        } else {
            SliderRow("图标大小", value = options.iconScale(),
                range = LauncherOptions.MIN_TASKBAR_ICON_SCALE..LauncherOptions.MAX_TASKBAR_ICON_SCALE,
                unit = "%", steps = 6, enabled = enabled) { save(iconScale = it) }
        }
        SliderRow("固定应用上限", value = options.pinnedLimit(),
            range = 0..LauncherOptions.MAX_TASKBAR_PINNED_LIMIT, unit = " 个", steps = 4,
            enabled = enabled, valueLabel = { if (it == 0) "跟随桌面" else "$it 个" }) {
            save(pinnedLimit = it)
        }
    }
    if (choosingAllAppsSide) {
        AlertDialog(onDismissRequest = { choosingAllAppsSide = false },
            title = { Text("「所有应用」按钮位置") },
            text = {
                Column {
                    for (right in listOf(false, true)) {
                        SettingRow(if (right) "右侧" else "左侧（默认）", onClick = {
                            save(allAppsRight = right)
                            choosingAllAppsSide = false
                        }, trailing = { RadioButton(selected = options.allAppsRight() == right, onClick = null) })
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosingAllAppsSide = false }) { Text("取消") } })
    }
    GroupTitle("应用抽屉")
    SettingsGroup {
        ToggleRow("抽屉跟随按钮展开", value = options.drawerMotion(), enabled = enabled) {
            save(drawerMotion = it)
        }
        ToggleRow("上滑任务栏打开抽屉", value = options.drawerSwipe(), enabled = enabled) {
            save(drawerSwipe = it)
        }
    }
    GroupTitle("最近任务与手势")
    SettingsGroup {
        ToggleRow("隐藏任务卡片下方按钮", "隐藏后下移任务卡片。", options.hideOverviewButtons(), enabled) {
            save(hideOverviewButtons = it)
        }
        var smoothActions by remember(context) { mutableStateOf(LauncherOptions.smoothOverviewActions(context)) }
        ToggleRow("最近任务按钮淡入", value = smoothActions, enabled = enabled && !options.hideOverviewButtons()) {
            LauncherOptions.saveSmoothOverviewActions(context, it)
            smoothActions = it
            onChanged()
        }
        ToggleRow("全屏应用轻滑显示任务栏", "沿用 Pixel Launcher 的原生短滑预览。",
            options.nativePreview(), enabled) {
            save(nativePreview = it)
        }
    }
}

@Composable
internal fun DockSearchOptions(onChanged: () -> Unit = {}) {
    val context = LocalContext.current
    var selected by remember(context) { mutableStateOf(LauncherOptions.read(context)) }
    SettingsGroup {
        LauncherOptions.Mode.entries.forEach { mode ->
            val (title, subtitle) = when (mode) {
                LauncherOptions.Mode.DEFAULT -> "跟随启动器" to "保留当前布局，不接管搜索框。"
                LauncherOptions.Mode.ABOVE -> "搜索框上移" to "将搜索框放在 Dock 图标上方。"
                LauncherOptions.Mode.HIDDEN -> "隐藏搜索框" to "收起搜索框和它占用的空间，保留 Dock 图标。"
            }
            SettingRow(title, subtitle, onClick = {
                LauncherOptions.save(context, mode)
                selected = mode
                onChanged()
            }, trailing = { RadioButton(selected = selected == mode, onClick = null) })
        }
    }
}
