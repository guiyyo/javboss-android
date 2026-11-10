package com.javboss.android.ui.server

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.javboss.android.core.net.ApiResult
import com.javboss.android.data.model.CleanupFile
import com.javboss.android.data.model.CleanupOptions
import com.javboss.android.data.model.CleanupPreview
import com.javboss.android.data.model.ProcessDirectoryRequest
import com.javboss.android.data.model.ServerUpdateStatus
import com.javboss.android.di.AppGraph
import kotlinx.coroutines.launch

private fun fmtSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return String.format(java.util.Locale.US, "%.1f %s", v, units[i])
}

/**
 * 目录垃圾文件清理（上游 2.1.5）。
 *
 * 两步：先 preview（按类别扫描），勾选后 cleanup 执行。
 * 服务端要求「文件大小与修改时间仍与预览一致」才删除，所以目录变了会返回 400，需要重扫。
 */
@Composable
fun DirectoryCleanupDialog(
    dirId: Long,
    dirPath: String,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var includeSystem by remember { mutableStateOf(false) }
    var includeMisc by remember { mutableStateOf(true) }
    var includeTorrents by remember { mutableStateOf(true) }
    var includeShortcuts by remember { mutableStateOf(true) }
    var includeAdImages by remember { mutableStateOf(true) }
    var includeDownloads by remember { mutableStateOf(true) }

    var scanning by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<CleanupPreview?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val selected = remember { mutableStateMapOf<String, Boolean>() }

    fun scan() {
        if (scanning) return
        scanning = true
        message = null
        scope.launch {
            val options = CleanupOptions(
                includeSystem = includeSystem,
                includeMisc = includeMisc,
                includeTorrents = includeTorrents,
                includeShortcuts = includeShortcuts,
                includeAdImages = includeAdImages,
                includeDownloads = includeDownloads,
            )
            when (val r = AppGraph.serverTools.cleanupPreview(dirId, options)) {
                is ApiResult.Success -> {
                    preview = r.data
                    selected.clear()
                    r.data.files.forEach { selected[it.path] = true }
                    message = if (r.data.files.isEmpty()) "没有扫到可清理的文件" else null
                }
                is ApiResult.Failure -> message = "扫描失败：" + r.message
            }
            scanning = false
        }
    }

    fun run() {
        val p = preview ?: return
        if (running) return
        val files: List<CleanupFile> = p.files.filter { selected[it.path] == true }
        if (files.isEmpty()) { message = "先勾选要删除的文件"; return }
        running = true
        scope.launch {
            when (val r = AppGraph.serverTools.cleanupRun(dirId, p.rootPath, files)) {
                is ApiResult.Success -> {
                    message = "已删除 " + r.data.deleted.size + " 个文件，释放 " + fmtSize(r.data.deletedBytes) +
                        if (r.data.issues.isNotEmpty()) "；" + r.data.issues.size + " 个失败" else ""
                    preview = null
                    selected.clear()
                }
                is ApiResult.Failure -> message = "清理失败：" + r.message
            }
            running = false
        }
    }

    AlertDialog(
        onDismissRequest = { if (!running && !scanning) onDismiss() },
        title = { Text("清理垃圾文件") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(
                    dirPath,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                CategoryRow("系统垃圾（含隐藏文件）", includeSystem) { includeSystem = it }
                CategoryRow("杂项文本 / 网页存档", includeMisc) { includeMisc = it }
                CategoryRow("种子文件", includeTorrents) { includeTorrents = it }
                CategoryRow("Windows 快捷方式", includeShortcuts) { includeShortcuts = it }
                CategoryRow("疑似广告图片", includeAdImages) { includeAdImages = it }
                CategoryRow("下载残留", includeDownloads) { includeDownloads = it }

                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { scan() }, enabled = !scanning) {
                        Text(if (scanning) "扫描中…" else "扫描")
                    }
                    val p = preview
                    if (p != null) {
                        TextButton(onClick = {
                            val allOn = p.files.all { selected[it.path] == true }
                            p.files.forEach { selected[it.path] = !allOn }
                        }) { Text("全选/全不选") }
                        TextButton(onClick = { run() }, enabled = !running) {
                            Text(if (running) "删除中…" else "删除选中")
                        }
                    }
                }

                preview?.let { p ->
                    Text(
                        "共 " + p.files.size + " 个文件 · " + fmtSize(p.totalBytes) +
                            if (p.truncated) "（结果过多，已截断）" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    p.files.take(300).forEach { file ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 1.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = selected[file.path] == true,
                                onCheckedChange = { selected[file.path] = it },
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    file.path,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    fmtSize(file.size) + " · " + file.reason,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (p.files.size > 300) {
                        Text("（仅列出前 300 个，删除时会按全部勾选项执行）", style = MaterialTheme.typography.labelSmall)
                    }
                    if (p.issues.isNotEmpty()) {
                        Text(
                            p.issues.size.toString() + " 个路径无法读取（已跳过）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !running) { Text("关闭") } },
    )
}

@Composable
private fun CategoryRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * 目录整理 / 生成 NFO / 导出封面（上游 2.1.5 增强：目标文件夹、NFO 覆盖、fanart）。
 */
@Composable
fun DirectoryProcessDialog(
    dirId: Long,
    dirPath: String,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf("organize") }
    var layout by remember { mutableStateOf("prefix") }
    var targetFolder by remember { mutableStateOf("JAV") }
    var overwriteNfo by remember { mutableStateOf(false) }
    var exportFanart by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text("整理目录 / 生成 NFO") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(
                    dirPath,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text("模式", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                listOf(
                    "organize" to "只整理（移动到目标文件夹）",
                    "sidecar" to "只生成 NFO/封面（不移动）",
                    "organize_with_sidecar" to "整理 + 生成 NFO/封面",
                ).forEach { pair ->
                    ChoiceRow(pair.second, mode == pair.first) { mode = pair.first }
                }
                Text("目录布局", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                listOf("prefix" to "番号前缀", "code" to "按番号", "idol" to "按女优").forEach { pair ->
                    ChoiceRow(pair.second, layout == pair.first) { layout = pair.first }
                }
                OutlinedTextField(
                    value = targetFolder,
                    onValueChange = { targetFolder = it },
                    label = { Text("目标文件夹（留空=JAV）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                CategoryRow("覆盖非 JavBoss 生成的 NFO", overwriteNfo) { overwriteNfo = it }
                CategoryRow("同时导出横版背景图（fanart）", exportFanart) { exportFanart = it }
                message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (running) return@TextButton
                running = true
                scope.launch {
                    when (val r = AppGraph.serverTools.processDirectory(
                        dirId,
                        ProcessDirectoryRequest(
                            mode = mode,
                            layout = layout,
                            overwriteNfo = overwriteNfo,
                            targetFolder = targetFolder.trim(),
                            exportFanart = exportFanart,
                        ),
                    )) {
                        is ApiResult.Success -> message = "已提交，服务端开始处理（可在网页端看进度）"
                        is ApiResult.Failure -> message = "提交失败：" + r.message
                    }
                    running = false
                }
            }, enabled = !running) { Text(if (running) "提交中…" else "开始") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !running) { Text("取消") } },
    )
}

@Composable
private fun ChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onClick) {
            Text(
                label,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** 服务器版本 / 检查更新（上游 2.1.4 的 /system/update）。 */
@Composable
fun ServerUpdateDialog(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<ServerUpdateStatus?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        when (val r = AppGraph.serverTools.updateStatus()) {
            is ApiResult.Success -> status = r.data
            is ApiResult.Failure -> message = "这台服务器的版本较老（" + r.message + "），没有更新接口"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("服务器版本 / 更新") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                val s = status
                if (s == null) {
                    Text(message ?: "读取中…", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text("当前版本：" + s.currentVersion, style = MaterialTheme.typography.bodyMedium)
                    if (s.latestVersion.isNotBlank()) {
                        Text("最新版本：" + s.latestVersion, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(
                        when {
                            s.phase.isNotBlank() -> "状态：" + s.phase
                            s.available -> "有可用更新"
                            else -> "已是最新"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (s.disabledReason.isNotBlank()) {
                        Text(
                            s.disabledReason,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (s.totalBytes > 0 && s.downloadedBytes > 0) {
                        Text(
                            "下载中 " + fmtSize(s.downloadedBytes) + " / " + fmtSize(s.totalBytes),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    if (s.notes.isNotBlank()) {
                        Text(
                            s.notes.take(1200),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    if (s.releaseUrl.isNotBlank()) {
                        Text(
                            "更新页：" + s.releaseUrl,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (s.error.isNotBlank()) {
                        Text(s.error, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
                message?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (busy) return@TextButton
                busy = true
                scope.launch {
                    when (val r = AppGraph.serverTools.updateCheck()) {
                        is ApiResult.Success -> { status = r.data; message = "已检查" }
                        is ApiResult.Failure -> message = "检查失败：" + r.message
                    }
                    busy = false
                }
            }, enabled = !busy) { Text(if (busy) "检查中…" else "检查更新") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
