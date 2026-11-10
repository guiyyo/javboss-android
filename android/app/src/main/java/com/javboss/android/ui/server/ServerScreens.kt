package com.javboss.android.ui.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.javboss.android.core.net.ApiResult
import com.javboss.android.data.model.DirectoryRef
import com.javboss.android.data.model.DownloadJobItem
import com.javboss.android.data.model.DownloadsPage
import com.javboss.android.data.model.ResourceSnapshot
import com.javboss.android.data.model.ToolsResponse
import com.javboss.android.di.AppGraph
import com.javboss.android.ui.common.EmptyBox
import com.javboss.android.ui.common.ErrorBox
import com.javboss.android.ui.common.LoadingBox
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

/* ================================================================ 目录 */

class DirectoryViewModel : ViewModel() {
    var items by mutableStateOf<List<DirectoryRef>>(emptyList())
        private set
    var loading by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    /** 正在扫描的秒数（0 = 无扫描任务） */
    var scanElapsed by mutableStateOf(0)
    /** 目录工具弹窗（上游 2.1.4/2.1.5）：清理垃圾 / 整理+生成 NFO */
    /** 「更多」弹窗：清理垃圾 / 整理 / 删除 */
    var moreDir by mutableStateOf<DirectoryRef?>(null)
        private set

    fun openMore(dir: DirectoryRef) { moreDir = dir }
    fun closeMore() { moreDir = null }
    fun currentMore(): DirectoryRef? = moreDir

    var cleanupDir by mutableStateOf<DirectoryRef?>(null)
        private set
    var processDir by mutableStateOf<DirectoryRef?>(null)
        private set

    fun openProcess(dir: DirectoryRef) { processDir = dir }
    fun closeProcess() { processDir = null }
    fun openCleanup(dir: DirectoryRef) { cleanupDir = dir }
    fun closeCleanup() { cleanupDir = null }

    fun load(showLoading: Boolean = true) {
        if (showLoading) loading = true
        viewModelScope.launch {
            when (val result = AppGraph.config.directories()) {
                is ApiResult.Success -> {
                    // 服务端软删除（is_delete=true）的记录仍会返回，必须过滤
                    items = result.data.filter { !it.isDelete }
                    error = null
                }
                is ApiResult.Failure -> error = result.message
            }
            loading = false
        }
    }

    fun toggleEnabled(dir: DirectoryRef, enabled: Boolean) {
        viewModelScope.launch {
            val body = mapOf<String, kotlinx.serialization.json.JsonElement>(
                "enabled" to JsonPrimitive(enabled),
            )
            when (val result = AppGraph.server.updateDirectory(dir.id, body)) {
                is ApiResult.Success -> load(false)
                is ApiResult.Failure -> message = result.message
            }
        }
    }

    /** 软删除目录（PATCH is_delete=true），随后从列表移除 */
    fun delete(dir: DirectoryRef) {
        viewModelScope.launch {
            val body = mapOf<String, kotlinx.serialization.json.JsonElement>(
                "is_delete" to JsonPrimitive(true),
            )
            when (val result = AppGraph.server.updateDirectory(dir.id, body)) {
                is ApiResult.Success -> { message = "已删除目录：${dir.path}"; load(false) }
                is ApiResult.Failure -> message = "删除失败：${result.message}"
            }
        }
    }

    /** 触发扫描，然后轮询 work_status 直到结束（最多 5 分钟） */
    fun scan(dir: DirectoryRef) {
        viewModelScope.launch {
            when (val result = AppGraph.server.scanDirectory(dir.id)) {
                is ApiResult.Success -> {
                    message = "已开始扫描：${dir.path}"
                    scanElapsed = 0
                    pollScan(dir.id)
                }
                is ApiResult.Failure -> message = "触发失败：${result.message}"
            }
        }
    }

    private suspend fun pollScan(dirId: Long) {
        var seconds = 0
        while (seconds < 300) {
            kotlinx.coroutines.delay(1500)
            seconds += 2
            scanElapsed = seconds
            val r = AppGraph.config.directories()
            if (r is ApiResult.Success) {
                items = r.data.filter { !it.isDelete }
                val scanning = items.any { it.isScanning || it.workStatus == "scanning" }
                if (!scanning) {
                    val summary = items.firstOrNull { it.id == dirId }?.lastScanSummary
                    message = summary?.let {
                        "扫描完成：发现 ${it.filesSeen} 个文件，新增 ${it.inserted}，更新 ${it.updated}，移除 ${it.removed}（${it.durationMs / 1000}s）"
                    } ?: "扫描完成"
                    scanElapsed = 0
                    return
                }
            }
        }
        scanElapsed = 0
        message = "扫描超时，请下拉刷新查看结果"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DirectoryScreen(onBack: () -> Unit, vm: DirectoryViewModel = viewModel()) {
    LaunchedEffect(Unit) { vm.load() }
    // 删除前必须确认（服务端会软删除整条目录记录）
    var confirmDelete by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<DirectoryRef?>(null)
    }
    confirmDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("删除目录？") },
            text = { Text("将从服务器移除目录：\n${target.path}\n（记录会软删除，已入库的视频不受影响）") },
            confirmButton = {
                TextButton(onClick = { vm.delete(target); confirmDelete = null }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("取消") } },
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("目录管理") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回") }
                },
            )
        },
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            when {
                vm.loading -> LoadingBox(Modifier.fillMaxSize())
                vm.error != null -> ErrorBox(vm.error!!, onRetry = vm::load, modifier = Modifier.fillMaxSize())
                vm.items.isEmpty() -> EmptyBox("没有配置目录", modifier = Modifier.fillMaxSize())
                else -> LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
                    items(vm.items, key = { it.id }) { dir ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Column(Modifier.padding(12.dp)) {
                                Text(
                                    dir.path,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "已扫描 ${dir.scannedVideoCount} · 已刮削 ${dir.scrapedVideoCount}" +
                                        (if (dir.missing) " · 目录不可达" else "") +
                                        (if (!dir.enabled) " · 已停用" else "") +
                                        (dir.workStatus.takeIf { it.isNotBlank() && it != "idle" }?.let { " · $it" } ?: ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("启用", style = MaterialTheme.typography.labelMedium)
                                        Switch(
                                            checked = dir.enabled,
                                            onCheckedChange = { vm.toggleEnabled(dir, it) },
                                            modifier = Modifier.padding(start = 6.dp),
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (vm.scanElapsed > 0 || dir.isScanning) {
                                            Text(
                                                vm.scanElapsed.takeIf { it > 0 }?.let { "扫描中 ${it}s" } ?: "扫描中…",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.padding(end = 6.dp),
                                            )
                                        }
                                        TextButton(onClick = { vm.scan(dir) }) { Text("扫描") }
                        // 手机上这一排放不下四个按钮（清理/整理会被裁掉），收进「更多」
                        TextButton(onClick = { vm.openMore(dir) }) { Text("更多") }
                                        TextButton(onClick = { confirmDelete = dir }) {
                                            Text("删除", color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            vm.message?.let {
                Text(
                    it,
                    Modifier.padding(12.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }


    // 目录工具弹窗（上游 2.4/2.1.5：垃圾清理 / 整理+生成 NFO）
    vm.currentMore()?.let { d ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { vm.closeMore() },
            title = { Text("目录操作") },
            text = {
                androidx.compose.foundation.layout.Column {
                    Text(d.path, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { vm.closeMore(); vm.openCleanup(d) }, modifier = Modifier.fillMaxWidth()) {
                        Text("清理垃圾文件", modifier = Modifier.fillMaxWidth())
                    }
                    TextButton(onClick = { vm.closeMore(); vm.openProcess(d) }, modifier = Modifier.fillMaxWidth()) {
                        Text("整理目录 / 生成 NFO 与封面", modifier = Modifier.fillMaxWidth())
                    }
                    TextButton(onClick = { vm.closeMore(); confirmDelete = d }, modifier = Modifier.fillMaxWidth()) {
                        Text("删除这个目录", color = MaterialTheme.colorScheme.error, modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.closeMore() }) { Text("关闭") } },
        )
    }

    vm.cleanupDir?.let { d ->
        DirectoryCleanupDialog(dirId = d.id, dirPath = d.path, onDismiss = { vm.closeCleanup() })
    }
    vm.processDir?.let { d ->
        DirectoryProcessDialog(dirId = d.id, dirPath = d.path, onDismiss = { vm.closeProcess() })
    }
}

/* ================================================================ 下载 */

class DownloadViewModel : ViewModel() {
    var page by mutableStateOf(DownloadsPage())
        private set
    var loading by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    fun load() {
        loading = true
        viewModelScope.launch {
            when (val result = AppGraph.server.downloads()) {
                is ApiResult.Success -> { page = result.data; error = null }
                is ApiResult.Failure -> error = result.message
            }
            loading = false
        }
    }

    fun create(magnetUrl: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            when (val result = AppGraph.server.createDownload(magnetUrl)) {
                is ApiResult.Success -> { message = "已提交下载任务"; load(); onDone() }
                is ApiResult.Failure -> message = "提交失败：${result.message}"
            }
        }
    }

    fun retry(job: DownloadJobItem) = action("重试") { AppGraph.server.retryDownload(job.id) }

    fun cancel(job: DownloadJobItem) = action("取消") { AppGraph.server.cancelDownload(job.id) }

    fun delete(job: DownloadJobItem) = action("删除") { AppGraph.server.deleteDownload(job.id) }

    private fun action(label: String, block: suspend () -> ApiResult<Unit>) {
        viewModelScope.launch {
            when (val result = block()) {
                is ApiResult.Success -> { message = "$label 已提交"; load() }
                is ApiResult.Failure -> message = "$label 失败：${result.message}"
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)

@Composable
fun DownloadScreen(onBack: () -> Unit, vm: DownloadViewModel = viewModel()) {
    var createOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var magnet by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    LaunchedEffect(Unit) { vm.load() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("下载中心") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回") }
                },
                actions = { TextButton(onClick = { createOpen = true }) { Text("新建") } },
            )
        },
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            Text(
                "进行中 ${vm.page.counts.active} · 已完成 ${vm.page.counts.completed} · 失败 ${vm.page.counts.failed}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            when {
                vm.loading -> LoadingBox(Modifier.fillMaxSize())
                vm.error != null -> ErrorBox(vm.error!!, onRetry = vm::load, modifier = Modifier.fillMaxSize())
                vm.page.items.isEmpty() -> EmptyBox("暂无下载任务", modifier = Modifier.fillMaxSize())
                else -> LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
                    items(vm.page.items, key = { it.id }) { job ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Column(Modifier.padding(12.dp)) {
                                Text(
                                    job.magnetName.ifBlank { job.infoHash },
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${job.status} · ${"%.1f".format(job.bytesDownloaded / 1024.0 / 1024.0)} / " +
                                        "${"%.1f".format(job.bytesTotal / 1024.0 / 1024.0)} MB",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (job.bytesTotal > 0) {
                                    LinearProgressIndicator(
                                        progress = { job.progress },
                                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                    )
                                }
                                if (job.errorMessage.isNotBlank()) {
                                    Text(
                                        job.errorMessage,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton(onClick = { vm.retry(job) }) { Text("重试") }
                                    TextButton(onClick = { vm.cancel(job) }) { Text("取消") }
                                    TextButton(onClick = { vm.delete(job) }) { Text("删除") }
                                }
                            }
                        }
                    }
                }
            }
            vm.message?.let {
                Text(
                    it,
                    Modifier.padding(12.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (createOpen) {
        AlertDialog(
            onDismissRequest = { createOpen = false },
            title = { Text("新建下载") },
            text = {
                OutlinedTextField(
                    value = magnet,
                    onValueChange = { magnet = it },
                    label = { Text("磁力链接") },
                    minLines = 3,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = magnet.startsWith("magnet:"),
                    onClick = {
                        vm.create(magnet.trim()) { createOpen = false; magnet = "" }
                    },
                ) { Text("提交") }
            },
            dismissButton = { TextButton(onClick = { createOpen = false }) { Text("取消") } },
        )
    }
}

/* ================================================================ 服务器状态 */

class ResourceViewModel : ViewModel() {
    var snapshot by mutableStateOf<ResourceSnapshot?>(null)
        private set
    var tools by mutableStateOf<ToolsResponse?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun load() {
        loading = true
        viewModelScope.launch {
            val snapshotResult = AppGraph.server.resources()
            if (snapshotResult is ApiResult.Success) snapshot = snapshotResult.data
            else if (snapshotResult is ApiResult.Failure) error = snapshotResult.message
            val toolsResult = AppGraph.server.tools()
            if (toolsResult is ApiResult.Success) tools = toolsResult.data
            loading = false
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResourceScreen(onBack: () -> Unit, vm: ResourceViewModel = viewModel()) {
    LaunchedEffect(Unit) { vm.load() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("服务器状态") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回") }
                },
                actions = { TextButton(onClick = vm::load) { Text("刷新") } },
            )
        },
    ) { inner ->
        Column(
            Modifier.fillMaxSize().padding(inner).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                vm.loading -> LoadingBox(Modifier.fillMaxWidth())
                vm.error != null -> ErrorBox(vm.error!!, onRetry = vm::load)
                else -> {
                    val s = vm.snapshot
                    if (s != null) {
                        InfoCard("运行环境", listOf(
                            "系统" to s.os,
                            "CPU 核心" to s.logicalCpus.toString(),
                            "容器模式" to if (s.container) "是" else "否",
                            "进程内存" to "${"%.0f".format((s.process?.rssBytes ?: 0) / 1024.0 / 1024.0)} MB",
                            "运行时长" to "${(s.process?.uptimeSeconds ?: 0) / 60} 分钟",
                        ))
                        s.systemMemory?.let { mem ->
                            InfoCard("内存", listOf(
                                "已用" to "${"%.0f".format(mem.usedBytes / 1024.0 / 1024.0 / 1024.0)} GB / " +
                                    "${"%.0f".format(mem.totalBytes / 1024.0 / 1024.0 / 1024.0)} GB",
                                "占比" to "${"%.1f".format(mem.usedPercent)}%",
                            ))
                        }
                        s.dataDisk?.let { disk ->
                            InfoCard("数据盘", listOf(
                                "路径" to disk.path,
                                "剩余" to "${"%.0f".format(disk.freeBytes / 1024.0 / 1024.0 / 1024.0)} GB",
                                "占比" to "${"%.1f".format(disk.usedPercent)}%",
                            ))
                        }
                    }
                    vm.tools?.ffmpeg?.let { ff ->
                        InfoCard("FFmpeg", listOf(
                            "已安装" to if (ff.installed) "是" else "否",
                            "版本" to ff.version.ifBlank { "—" },
                            "路径" to ff.path.ifBlank { "—" },
                        ))
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoCard(title: String, rows: List<Pair<String, String>>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            rows.forEach { (k, v) ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(k, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(v, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/* ================================================================ 服务器配置（只读对照） */

class ServerConfigViewModel : ViewModel() {
    var values by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var loading by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun load() {
        loading = true
        viewModelScope.launch {
            when (val r = AppGraph.config.refresh()) {
                is ApiResult.Success -> { values = r.data; error = null }
                is ApiResult.Failure -> error = r.message
            }
            loading = false
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerConfigScreen(onBack: () -> Unit, vm: ServerConfigViewModel = viewModel()) {
    LaunchedEffect(Unit) { vm.load() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("服务器配置（${vm.values.size} 项）") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回") }
                },
                actions = { TextButton(onClick = { vm.load() }) { Text("重新同步") } },
            )
        },
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            when {
                vm.loading -> LoadingBox(Modifier.fillMaxSize())
                vm.error != null -> ErrorBox(vm.error!!, onRetry = vm::load, modifier = Modifier.fillMaxSize())
                else -> {
                    val groups = vm.values.keys
                        .groupBy { key ->
                            when {
                                key.startsWith("jav_title_translation") -> "AI 标题翻译"
                                key.startsWith("jav_series_translation") -> "AI 系列翻译"
                                key.startsWith("jav_") -> "JAV 库"
                                key.startsWith("video_") -> "视频库"
                                key.startsWith("idol_") -> "女优"
                                key.startsWith("series_") -> "系列"
                                key.startsWith("studio_") -> "片商"
                                else -> "其它"
                            }
                        }
                        .toSortedMap()
                    LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
                        item {
                            Text(
                                "只读对照：这些值直接来自服务端 GET /config（单位与网页一致），修改请用网页端。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                        }
                        groups.forEach { (group, keys) ->
                            item { Text(group + "（" + keys.size + "）", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)) }
                            items(keys.sorted()) { key ->
                                Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                    Column(Modifier.padding(10.dp)) {
                                        Text(key, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                        Text(
                                            vm.values[key].orEmpty().take(400),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}