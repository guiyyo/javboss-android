package com.javboss.android.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.setValue
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.javboss.android.data.settings.UiPrefs
import com.javboss.android.di.AppGraph
import com.javboss.android.ui.common.AppCard
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * 设置页（**只影响 App**）：
 *  - 界面 / 浏览 / 播放器偏好写本地 DataStore，不修改服务器 config，网页端不受影响；
 *  - 「服务器管理」与「账号」属于服务器侧操作，按需保留；
 *  - 列表统一瀑布流（无限滚动），不再提供分页 / 每页数量设置。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onLoggedOut: () -> Unit,
    onBack: () -> Unit,
    onOpenDirectories: () -> Unit = {},
    onOpenServerConfig: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onOpenResources: () -> Unit = {},
    onOpenProviders: () -> Unit = {},
    onOpenTranslation: () -> Unit = {},
    onOpenTags: () -> Unit = {},
    onOpenFavorites: () -> Unit = {},
    onOpenAccount: () -> Unit = {},
    onOpenSubtitleFill: () -> Unit = {},
    onOpenDownloader: () -> Unit = {},
    modifier: Modifier = Modifier,
    vm: SettingsViewModel = viewModel(),
) {
    val prefs by AppGraph.settings.uiPrefs.collectAsState(initial = UiPrefs())
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var serverUpdateOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var crashLogOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var modeDialogOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var subtitleBaseDialog by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var subtitleBaseInput by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    var subtitleProxyDialog by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var subtitleProxyInput by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    var subtitleProxyHostInput by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("192.168.1.1") }
    var subtitleProxyPortInput by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("8899") }
    var subtitleProxyHttps by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var indexMsg by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }

    /* ---------------- 备份与恢复（A3） ---------------- */
    var backupMsg by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var pendingBackup by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var backupConfirmOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val exportBackup = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val text = com.javboss.android.di.AppGraph.backup.exportJson()
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(text.toByteArray())
                    }
                    backupMsg = "已导出备份（" + text.length + " 字节）"
                }.onFailure { backupMsg = "导出失败：" + it.message }
            }
        }
    }
    val importBackup = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: error("无法读取文件")
                    pendingBackup = text
                    backupConfirmOpen = true
                }.onFailure { backupMsg = "读取失败：" + it.message }
            }
        }
    }
    val exportSubtitlesZip = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val r = com.javboss.android.data.subtitle.SubtitleExporter.exportZip(context)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        r.zip.inputStream().use { it.copyTo(out) }
                    }
                    indexMsg = "已导出 ${r.count} 条字幕（文件名：番号.语言.srt）"
                }.onFailure { indexMsg = "导出失败：${it.message}" }
            }
        }
    }
    // 字幕索引导出 / 导入（让多台设备共享扫描结果，避免每台都全库扫描）
    val exportIndex = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(com.javboss.android.data.subtitle.SubtitleIndex.exportJson().toByteArray())
                    }
                    indexMsg = "已导出字幕索引"
                }.onFailure { indexMsg = "导出失败：${it.message}" }
            }
        }
    }
    val importIndex = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: error("无法读取文件")
                    val n = com.javboss.android.data.subtitle.SubtitleIndex.importJson(text)
                    indexMsg = "已导入字幕索引：更新 $n 条"
                }.onFailure { indexMsg = "导入失败：${it.message}" }
            }
        }
    }
    var proxyHelpDialog by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var combinedProxyDialog by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var langOrderDialog by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var langOrderEdit by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(listOf("zh-Hans", "zh-Hant", "zh"))
    }
    var netProxyDialog by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var netProxyHostInput by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    var netProxyPortInput by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("7890") }
    var netProxySocks by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var subtitleSelfTestDialog by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var subtitleSelfTestInput by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    var subtitleSelfTestResult by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    var subtitleSelfTestRunning by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var checkingUpdate by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var updateResult by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var updateInfo by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<com.javboss.android.data.update.UpdateChecker.UpdateInfo?>(null) }
    var mirrorDialog by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var mirrorInput by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    var mirrorNotice by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var testingMirror by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var mirrorEditing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var autoApplied by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var testError by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var speedResults by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<Map<String, com.javboss.android.data.update.MirrorSpeed>>(emptyMap())
    }
    var pendingMode by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("auto") }
    var crashText by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    val biometricAvailable = androidx.compose.runtime.remember {
        com.javboss.android.core.lock.BiometricGate.isAvailable(context)
    }

    LaunchedEffect(Unit) { AppGraph.config.refresh() }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = { Text("设置", style = MaterialTheme.typography.headlineSmall) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "返回") }
                },
            )
        },
    ) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
                .widthIn(max = 760.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SectionCard("连接", "服务端地址与访问密钥；通不了先看这里") {
                OutlinedTextField(
                    value = vm.serverUrl,
                    onValueChange = vm::onServerUrlInput,
                    label = { Text("服务器地址") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = vm::saveServerUrl) { Text("保存地址") }
                    Text(
                        "服务端 ${AppGraph.config.string("app_version", "—")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SectionCard("浏览（仅本机）", "默认页面、排序、每页数量等浏览习惯") {
                Text(
                    "以下设置只影响 App，不会改动网页端配置；列表统一瀑布流加载，不分页。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ChoiceRow(
                    title = "启动页",
                    options = listOf("jav" to "JAV", "video" to "视频"),
                    selected = prefs.initialTab,
                    onSelect = { scope.launch { AppGraph.settings.setInitialTab(it) } },
                )
                ChoiceRow(
                    title = "JAV 默认排序",
                    options = listOf(
                        "recent" to "最近",
                        "release" to "发行",
                        "code" to "番号",
                        "favorite_rating" to "喜爱度",
                    ),
                    selected = prefs.javSort,
                    onSelect = { scope.launch { AppGraph.settings.setJavSort(it) } },
                )
                ChoiceRow(
                    title = "视频默认排序",
                    options = listOf("recent" to "最近", "release" to "发行", "code" to "番号"),
                    selected = prefs.videoSort,
                    onSelect = { scope.launch { AppGraph.settings.setVideoSort(it) } },
                )
            }

            SectionCard("界面模式（仅本机）", "手机 / 平板 / 电视三套布局，只影响本机") {
                NavRow(
                    "当前模式",
                    when (prefs.uiMode) {
                        "phone" -> "手机"
                        "tablet" -> "平板"
                        "tv" -> "电视"
                        else -> "自动（按屏幕）"
                    },
                ) {
                    pendingMode = prefs.uiMode
                    modeDialogOpen = true
                }
                if (modeDialogOpen) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { modeDialogOpen = false },
                        title = { Text("选择界面模式") },
                        text = {
                            Column {
                                listOf(
                                    "auto" to "自动（按屏幕大小）",
                                    "phone" to "手机",
                                    "tablet" to "平板",
                                    "tv" to "电视（遥控器界面）",
                                ).forEach { (value, label) ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { pendingMode = value }
                                            .padding(vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(
                                            selected = pendingMode == value,
                                            onClick = { pendingMode = value },
                                        )
                                        Text(label, modifier = Modifier.padding(start = 8.dp))
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                modeDialogOpen = false
                                scope.launch { AppGraph.settings.setUiMode(pendingMode) }
                            }) { Text("确定") }
                        },
                        dismissButton = {
                            TextButton(onClick = { modeDialogOpen = false }) { Text("取消") }
                        },
                    )
                }
                Text(
                    "电视模式会切换到遥控器/焦点导航界面；手机/平板模式强制对应布局宽度",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (subtitleSelfTestDialog) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { subtitleSelfTestDialog = false },
                    title = { Text("在线字幕源自检") },
                    text = {
                        Column {
                            androidx.compose.material3.OutlinedTextField(
                                value = subtitleSelfTestInput,
                                onValueChange = { subtitleSelfTestInput = it },
                                label = { Text("番号") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (subtitleSelfTestRunning) {
                                androidx.compose.material3.LinearProgressIndicator(
                                    Modifier.fillMaxWidth().padding(top = 10.dp),
                                )
                            }
                            if (subtitleSelfTestResult.isNotBlank()) {
                                Text(
                                    subtitleSelfTestResult,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(top = 10.dp),
                                )
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(
                            enabled = !subtitleSelfTestRunning,
                            onClick = {
                                val code = subtitleSelfTestInput.trim()
                                subtitleSelfTestRunning = true
                                subtitleSelfTestResult = "搜索中…"
                                scope.launch {
                                    AppGraph.subtitle.searchOnline(code)
                                        .onSuccess { list ->
                                            subtitleSelfTestResult =
                                                "搜索到 ${list.size} 条\n" +
                                                    list.take(3).joinToString("\n") { "· ${it.title} (${it.language})" }
                                            val first = list.firstOrNull()
                                            if (first != null) {
                                                subtitleSelfTestResult += "\n下载中…"
                                                AppGraph.subtitle.install(code, first)
                                                    .onSuccess { inst ->
                                                        val kb = java.io.File(inst.filePath).length() / 1024
                                                        subtitleSelfTestResult += "\n✔ ${inst.name} · ${kb}KB"
                                                    }
                                                    .onFailure { subtitleSelfTestResult += "\n✘ 安装失败：${it.message}" }
                                            }
                                        }
                                        .onFailure { subtitleSelfTestResult = "✘ 搜索失败：${it.message}" }
                                    subtitleSelfTestRunning = false
                                }
                            },
                        ) { Text("开始") }
                    },
                    dismissButton = {
                        TextButton(onClick = { subtitleSelfTestDialog = false }) { Text("关闭") }
                    },
                )
            }

            if (subtitleBaseDialog) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { subtitleBaseDialog = false },
                    title = { Text("在线字幕源地址") },
                    text = {
                        Column {
                            androidx.compose.material3.OutlinedTextField(
                                value = subtitleBaseInput,
                                onValueChange = { subtitleBaseInput = it },
                                placeholder = { Text("https://subtitlecat.com") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                "镜像站地址可自行替换；留空则使用默认 SubtitleCat。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            subtitleBaseDialog = false
                            scope.launch { AppGraph.settings.setSubtitleCatBase(subtitleBaseInput.trim()) }
                        }) { Text("保存") }
                    },
                    dismissButton = {
                        TextButton(onClick = { subtitleBaseDialog = false }) { Text("取消") }
                    },
                )
            }

            if (subtitleProxyDialog) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { subtitleProxyDialog = false },
                    title = { Text("字幕源代理") },
                    text = {
                        Column {
                            androidx.compose.material3.OutlinedTextField(
                                value = subtitleProxyHostInput,
                                onValueChange = { subtitleProxyHostInput = it },
                                label = { Text("代理 IP / 主机") },
                                placeholder = { Text("192.168.1.1") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                Modifier.fillMaxWidth().padding(top = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            ) {
                                Text("协议", style = MaterialTheme.typography.labelMedium)
                                androidx.compose.material3.FilterChip(
                                    selected = !subtitleProxyHttps,
                                    onClick = { subtitleProxyHttps = false },
                                    label = { Text("HTTP") },
                                )
                                androidx.compose.material3.FilterChip(
                                    selected = subtitleProxyHttps,
                                    onClick = { subtitleProxyHttps = true },
                                    label = { Text("HTTPS") },
                                )
                            }
                            androidx.compose.material3.OutlinedTextField(
                                value = subtitleProxyPortInput,
                                onValueChange = { v -> subtitleProxyPortInput = v.filter { it.isDigit() }.take(5) },
                                label = { Text("端口") },
                                placeholder = { Text("8899") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            )
                            Text(
                                "只填 主机（IP 或域名，默认 192.168.1.1）+ 端口（默认 8899）+ 协议（HTTP/HTTPS），App 自动拼成 协议://主机:端口/?u={url}；留空主机 = 直连。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            subtitleProxyDialog = false
                            scope.launch {
                                AppGraph.settings.setSubtitleProxyHost(subtitleProxyHostInput.trim())
                                AppGraph.settings.setSubtitleProxyPort(
                                    subtitleProxyPortInput.toIntOrNull() ?: 8899,
                                )
                                AppGraph.settings.setSubtitleProxyHttps(subtitleProxyHttps)
                            }
                        }) { Text("保存") }
                    },
                    dismissButton = {
                        TextButton(onClick = { subtitleProxyDialog = false }) { Text("取消") }
                    },
                )
            }

            if (netProxyDialog) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { netProxyDialog = false },
                    title = { Text("网络代理") },
                    text = {
                        Column {
                            androidx.compose.material3.OutlinedTextField(
                                value = netProxyHostInput,
                                onValueChange = { netProxyHostInput = it },
                                label = { Text("代理 IP / 主机") },
                                placeholder = { Text("127.0.0.1 或 192.168.1.1") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                Modifier.fillMaxWidth().padding(top = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            ) {
                                Text("类型", style = MaterialTheme.typography.labelMedium)
                                androidx.compose.material3.FilterChip(
                                    selected = !netProxySocks,
                                    onClick = { netProxySocks = false },
                                    label = { Text("HTTP") },
                                )
                                androidx.compose.material3.FilterChip(
                                    selected = netProxySocks,
                                    onClick = { netProxySocks = true },
                                    label = { Text("SOCKS5") },
                                )
                            }
                            androidx.compose.material3.OutlinedTextField(
                                value = netProxyPortInput,
                                onValueChange = { v -> netProxyPortInput = v.filter { it.isDigit() }.take(5) },
                                label = { Text("端口") },
                                placeholder = { Text("7890") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            )
                            Text(
                                "只作用于字幕、检查更新等外网请求；访问自家 JavBoss 服务器不受影响。留空主机 = 不使用网络代理。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            netProxyDialog = false
                            scope.launch {
                                AppGraph.settings.setNetProxyHost(netProxyHostInput.trim())
                                AppGraph.settings.setNetProxyPort(netProxyPortInput.toIntOrNull() ?: 7890)
                                AppGraph.settings.setNetProxyType(if (netProxySocks) "socks" else "http")
                            }
                        }) { Text("保存") }
                    },
                    dismissButton = { TextButton(onClick = { netProxyDialog = false }) { Text("取消") } },
                )
            }

            if (combinedProxyDialog) {
                SubtitleProxyDialog(prefs = prefs, onDismiss = { combinedProxyDialog = false })
            }

            if (proxyHelpDialog) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { proxyHelpDialog = false },
                    title = { Text("字幕代理怎么填") },
                    text = {
                        Column {
                            Text("这两个都是「进阶」选项，只在字幕搜索很慢或打不开时才需要设置。两者可以只用一个，也可以都不用。",
                                style = MaterialTheme.typography.bodySmall)
                            androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
                            Text("① 网络代理", style = MaterialTheme.typography.labelLarge)
                            Text("如果你本机跑着 Clash / v2ray 之类的代理软件，把它监听的 IP + 端口（常见 7890）填进去，字幕搜索和检查更新都会走它。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
                            Text("② 字幕源反向代理", style = MaterialTheme.typography.labelLarge)
                            Text("如果你在 NAS/服务器上自己搭了一个把请求转发到字幕站的反向代理，把它填进来（例如 192.168.1.1 + 8899）。没有搭就不要填。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { proxyHelpDialog = false }) { Text("知道了") }
                    },
                )
            }

            if (langOrderDialog) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { langOrderDialog = false },
                    title = { Text("字幕语言偏好") },
                    text = {
                        Column {
                            Text(
                                "靠前的语言优先用于「已配/缺字幕」判定与自动补齐打分；未知语言一律不排除，避免漏补。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            androidx.compose.foundation.layout.Spacer(Modifier.height(10.dp))
                            langOrderEdit.forEachIndexed { idx, key ->
                                androidx.compose.foundation.layout.Row(
                                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "${idx + 1}. " + com.javboss.android.data.subtitle.SubtitleLang.label(key),
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = {
                                            if (idx > 0) {
                                                val l = langOrderEdit.toMutableList()
                                                val tmp = l[idx]; l[idx] = l[idx - 1]; l[idx - 1] = tmp
                                                langOrderEdit = l
                                            }
                                        },
                                        enabled = idx > 0,
                                    ) { Text("↑") }
                                    TextButton(
                                        onClick = {
                                            if (idx < langOrderEdit.lastIndex) {
                                                val l = langOrderEdit.toMutableList()
                                                val tmp = l[idx]; l[idx] = l[idx + 1]; l[idx + 1] = tmp
                                                langOrderEdit = l
                                            }
                                        },
                                        enabled = idx < langOrderEdit.lastIndex,
                                    ) { Text("↓") }
                                    TextButton(onClick = { langOrderEdit = langOrderEdit - key }) { Text("×") }
                                }
                            }
                            androidx.compose.foundation.layout.Spacer(Modifier.height(6.dp))
                            androidx.compose.foundation.layout.Row(
                                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                            ) {
                                listOf("zh-Hans", "zh-Hant", "zh", "en", "ja").forEach { key ->
                                    val present = langOrderEdit.any { it.equals(key, ignoreCase = true) }
                                    if (!present) {
                                        TextButton(onClick = { langOrderEdit = langOrderEdit + key }) {
                                            Text("+ " + com.javboss.android.data.subtitle.SubtitleLang.label(key))
                                        }
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            langOrderDialog = false
                            scope.launch {
                                AppGraph.settings.setSubtitleLangOrder(
                                    langOrderEdit.joinToString(",").ifBlank { "zh-Hans,zh-Hant,zh" },
                                )
                            }
                        }) { Text("保存") }
                    },
                    dismissButton = {
                        TextButton(onClick = { langOrderDialog = false }) { Text("取消") }
                    },
                )
            }

            SectionCard("卡片显示（仅本机）", "封面横竖、标题行数、是否显示标签/女优/片商") {
                val config by com.javboss.android.di.AppGraph.config.config.collectAsState()
                val webPortrait = (config["jav_card_portrait"] ?: "").let { it == "true" || it == "1" }
                NavRow(
                    "封面样式",
                    when (prefs.coverStyle) {
                        "portrait" -> "竖版（取右侧 47% 裁切）"
                        "landscape" -> "横版（完整显示 800:538）"
                        else -> "跟随网页（当前：${if (webPortrait) "竖版" else "横版"}）"
                    },
                ) {
                    scope.launch {
                        val next = when (prefs.coverStyle) {
                            "" -> "portrait"
                            "portrait" -> "landscape"
                            else -> ""
                        }
                        AppGraph.settings.setCoverStyle(next)
                    }
                }
                NavRow(
                    "每行卡片数",
                    if (prefs.tvColumns == 0) "自动（按屏幕）" else "${prefs.tvColumns} 个",
                ) {
                    scope.launch {
                        val order = listOf(0, 1, 2, 3, 4, 5)
                        val next = order[(order.indexOf(prefs.tvColumns).coerceAtLeast(0) + 1) % order.size]
                        AppGraph.settings.setTvColumns(next)
                    }
                }
                StepperRow("标题最多行数", prefs.titleRows, listOf(1, 2, 3)) {
                    scope.launch { AppGraph.settings.setTitleRows(it) }
                }
                SwitchRow(
                "SurfaceView 渲染",
                if (prefs.playerSurfaceView) "已启用（部分模拟器上会每秒掉帧）" else "默认 TextureView（更稳）",
                prefs.playerSurfaceView,
            ) { scope.launch { AppGraph.settings.setPlayerSurfaceView(it) } }
            SwitchRow("隐藏标签", "卡片不显示标签行", prefs.hideTags) {
                    scope.launch { AppGraph.settings.setHideTags(it) }
                }
                SwitchRow("隐藏女优", "卡片不显示女优", prefs.hideIdols) {
                    scope.launch { AppGraph.settings.setHideIdols(it) }
                }
                SwitchRow("隐藏片商", "卡片不显示片商", prefs.hideStudio) {
                    scope.launch { AppGraph.settings.setHideStudio(it) }
                }
                SwitchRow("标签显示简体", "抓取标签用简体显示", prefs.tagSimplified) {
                    scope.launch { AppGraph.settings.setTagSimplified(it) }
                }
                SwitchRow("女优优先中文名", "有中文名时优先显示", prefs.idolPreferChinese) {
                    scope.launch { AppGraph.settings.setIdolPreferChinese(it) }
                }
            }

            // 字幕
            SectionCard("字幕（仅本机）", "搜索源、代理、语言偏好、批量补齐、导出/分享") {
                val folderPicker = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(),
                ) { uri ->
                    if (uri != null) {
                        runCatching {
                            context.contentResolver.takePersistableUriPermission(
                                uri,
                                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                            )
                        }
                        scope.launch { AppGraph.settings.setSubtitleFolder(uri.toString()) }
                    }
                }
                NavRow(
                    "本地字幕文件夹",
                    if (prefs.subtitleFolder.isBlank()) "未选择（选一个放 .srt/.ass 的文件夹）"
                    else "已选择（按番号自动匹配）",
                ) { folderPicker.launch(null) }
                if (prefs.subtitleFolder.isNotBlank()) {
                    NavRow("清除字幕文件夹", "") {
                        scope.launch { AppGraph.settings.setSubtitleFolder("") }
                    }
                }
                NavRow(
                    "在线源自检",
                    subtitleSelfTestResult.ifBlank { "测试搜索 + 下载是否可用" },
                ) {
                    subtitleSelfTestInput = "SNOS-079"
                    subtitleSelfTestResult = ""
                    subtitleSelfTestDialog = true
                }
                NavRow("在线字幕源", prefs.subtitleCatBase) {
                    subtitleBaseInput = prefs.subtitleCatBase
                    subtitleBaseDialog = true
                }
                NavRow(
                    "字幕样式 · 字号",
                    when {
                        prefs.subtitleFontScale < 0.95f -> "小（0.85×）"
                        prefs.subtitleFontScale < 1.15f -> "标准（1.0×）"
                        prefs.subtitleFontScale < 1.4f -> "大（1.25×）"
                        else -> "特大（1.5×）"
                    },
                ) {
                    val next = when {
                        prefs.subtitleFontScale < 0.95f -> 1.0f
                        prefs.subtitleFontScale < 1.15f -> 1.25f
                        prefs.subtitleFontScale < 1.4f -> 1.5f
                        else -> 0.85f
                    }
                    scope.launch { AppGraph.settings.setSubtitleFontScale(next) }
                }
                NavRow(
                    "字幕样式 · 背景",
                    when {
                        prefs.subtitleBgAlpha < 0.1f -> "无背景"
                        prefs.subtitleBgAlpha < 0.4f -> "淡（30%）"
                        prefs.subtitleBgAlpha < 0.6f -> "中（45%）"
                        else -> "浓（70%）"
                    },
                ) {
                    val next = when {
                        prefs.subtitleBgAlpha < 0.1f -> 0.30f
                        prefs.subtitleBgAlpha < 0.4f -> 0.45f
                        prefs.subtitleBgAlpha < 0.6f -> 0.70f
                        else -> 0.0f
                    }
                    scope.launch { AppGraph.settings.setSubtitleBgAlpha(next) }
                }
                NavRow("导出已匹配字幕", "打包为 ZIP，条目名 = 番号.语言.srt") {
                    exportSubtitlesZip.launch("javboss-subtitles.zip")
                }
                NavRow("分享已匹配字幕", "打包 ZIP 后直接调起分享（微信/QQ/邮件等）") {
                    scope.launch {
                        runCatching {
                            val r = com.javboss.android.data.subtitle.SubtitleExporter.exportZip(context)
                            val dst = java.io.File(
                                com.javboss.android.core.share.FileSharing.exportDir(context),
                                "javboss-subtitles.zip",
                            )
                            r.zip.copyTo(dst, overwrite = true)
                            val ok = com.javboss.android.core.share.FileSharing.share(
                                context, dst, "application/zip", "JavBoss 已匹配字幕（" + r.count + " 条）",
                            )
                            indexMsg = if (ok) "已准备 " + r.count + " 条字幕，请选择分享目标" else "分享失败：没有可用的分享应用"
                        }.onFailure { indexMsg = "分享失败：" + it.message }
                    }
                }
                NavRow("导出字幕索引", "把本机扫描结果导出为 JSON，供其它设备导入") {
                    exportIndex.launch("subtitles-index.json")
                }
                NavRow("分享字幕索引", "导出 JSON 后直接调起分享（换设备时最省事）") {
                    val ok = com.javboss.android.core.share.FileSharing.shareText(
                        context,
                        "subtitles-index.json",
                        com.javboss.android.data.subtitle.SubtitleIndex.exportJson(),
                        "application/json",
                        "JavBoss 字幕索引",
                    )
                    indexMsg = if (ok) "已准备字幕索引，请选择分享目标" else "分享失败：没有可用的分享应用"
                }
                NavRow("导入字幕索引", "从其它设备导出的 JSON 合并进来（同番号取较新）") {
                    importIndex.launch(arrayOf("application/json", "text/plain", "*/*"))
                }
                indexMsg?.let { msg ->
                    Text(
                        msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, bottom = 6.dp),
                    )
                }
                NavRow(
                    "字幕代理",
                    buildString {
                        val netOn = prefs.netProxyHost.isNotBlank()
                        val revOn = prefs.subtitleProxyHost.isNotBlank()
                        if (!netOn && !revOn) append("未启用")
                        if (netOn) append("网络代理 ").append(prefs.netProxyHost)
                        if (netOn && revOn) append(" · ")
                        if (revOn) append("反代 ").append(prefs.subtitleProxyHost)
                    },
                ) { combinedProxyDialog = true }

                NavRow(
                    "批量补齐字幕",
                    "自动搜索并下载（番号须完全匹配；已有字幕自动跳过；可设间隔防封）",
                ) { onOpenSubtitleFill() }
                NavRow(
                    "字幕语言偏好",
                    com.javboss.android.data.subtitle.SubtitleLang
                        .parseOrder(prefs.subtitleLangOrder)
                        .joinToString(" > ") { com.javboss.android.data.subtitle.SubtitleLang.label(it) },
                ) {
                    langOrderEdit = com.javboss.android.data.subtitle.SubtitleLang
                        .parseOrder(prefs.subtitleLangOrder)
                    langOrderDialog = true
                }
                SwitchRow(
                    "仅中文字幕",
                    "搜索时只保留中文条目（简中优先），减少无效等待",
                    prefs.subtitleChineseOnly,
                ) { scope.launch { AppGraph.settings.setSubtitleChineseOnly(it) } }
                Text(
                    "播放时点「字幕」按钮即可搜索/加载；加载后按番号记忆，下次自动套用。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionCard("隐私与锁", "禁止截屏、应用锁（指纹/系统密码）") {
                SwitchRow(
                    "指纹锁",
                    if (biometricAvailable) "冷启动与设备锁屏后重新进入需要解锁" else "当前设备未设置指纹/锁屏密码",
                    prefs.appLockEnabled && biometricAvailable,
                ) { enabled ->
                    if (!biometricAvailable) return@SwitchRow
                    scope.launch {
                        AppGraph.settings.setAppLockEnabled(enabled)
                        AppGraph.lock.syncWithPreference(enabled)
                    }
                }
                SwitchRow(
                    "隐私模式",
                    "开启后禁止系统截屏与任务预览（播放器内「截帧」不受影响）",
                    prefs.privacyMode,
                ) { enabled ->
                    scope.launch {
                        AppGraph.settings.setPrivacyMode(enabled)
                        // 立即生效（下次进入 Activity 也会按设置应用）
                        (context as? android.app.Activity)?.let { activity ->
                            if (enabled) {
                                activity.window.setFlags(
                                    android.view.WindowManager.LayoutParams.FLAG_SECURE,
                                    android.view.WindowManager.LayoutParams.FLAG_SECURE,
                                )
                            } else {
                                activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                            }
                        }
                    }
                }
            }

            SectionCard("播放器（仅本机）", "直连优先、续播、渲染方式") {
                SwitchRow("优先直连播放", "先试原文件直连（即使服务端建议 HLS）；失败自动切到另一路", prefs.preferDirect) {
                    scope.launch { AppGraph.settings.setPreferDirect(it) }
                }
                StepperSpeedRow(prefs.playbackSpeed) { speed ->
                    scope.launch { AppGraph.settings.setPlaybackSpeed(speed) }
                }
                SwitchRow("返回桌面自动画中画", "关闭时切后台会直接暂停播放", prefs.autoPictureInPicture) {
                    scope.launch { AppGraph.settings.setAutoPictureInPicture(it) }
                }
                SwitchRow("断点续播", "从上次观看位置继续", prefs.resumePlayback) {
                    scope.launch { AppGraph.settings.setResumePlayback(it) }
                }
                SwitchRow("截帧自动上传", "关闭时只存手机，可在截图页手动上传", prefs.autoUploadScreenshots) {
                    scope.launch { AppGraph.settings.setAutoUploadScreenshots(it) }
                }
            }

            SectionCard("服务器管理（会修改服务器）", "目录 / 下载 / 资源 / 数据源，改动会写到服务端") {
                NavRow("服务器版本 / 更新", "查看服务端版本，检查并安装更新（Docker 版只给指引）") {
                    serverUpdateOpen = true
                }
                NavRow("目录管理", "启用开关、扫描、统计", onOpenDirectories)
                NavRow("服务器配置", "与 /config 对照（只读）", onOpenServerConfig)
                NavRow("下载中心", "任务列表、重试/取消/删除、新建磁力", onOpenDownloads)
                NavRow("下载设置", "并发数、最小体积、CloudDrive2", onOpenDownloader)
                NavRow("服务器状态", "内存/磁盘、FFmpeg、运行信息", onOpenResources)
                NavRow("数据源可用性", "各刮削数据源的连通性与延迟", onOpenProviders)
                NavRow("标签管理", "视频标签与分类的增删", onOpenTags)
                NavRow("收藏夹管理", "四类实体的收藏夹增删与排序", onOpenFavorites)
                NavRow("AI 批量翻译", "批量翻译任务：开始/停止/进度", onOpenTranslation)
            }


            SectionCard("关于 / 更新", "版本、检查更新、下载镜像、诊断日志") {
                NavRow("当前版本", "v${com.javboss.android.BuildConfig.VERSION_NAME}（${com.javboss.android.BuildConfig.VERSION_CODE}）") {}
                NavRow(
                    "检查更新",
                    when {
                        checkingUpdate -> "检查中…"
                        updateResult != null -> updateResult!!
                        else -> "从 GitHub Releases 获取最新版本"
                    },
                ) {
                    if (checkingUpdate) return@NavRow
                    checkingUpdate = true
                    updateResult = null
                    scope.launch {
                        com.javboss.android.data.update.UpdateInstaller.reset()
                    com.javboss.android.data.update.UpdateChecker
                            .check(com.javboss.android.BuildConfig.VERSION_NAME)
                            .onSuccess { info ->
                                if (info.hasUpdate) {
                                    updateInfo = info
                                    updateResult = if (com.javboss.android.data.update.UpdateChecker.isNewer(
                                            info.latestVersion,
                                            com.javboss.android.BuildConfig.VERSION_NAME,
                                        )
                                    ) {
                                        "发现新版本 v${info.latestVersion}"
                                    } else {
                                        "已是最新版本（GitHub 上 v${info.latestVersion} 不高于当前版本）"
                                    }
                                } else {
                                    updateResult = "已是最新版本"
                                }
                            }
                            .onFailure { updateResult = "检查失败：${it.message}" }
                        checkingUpdate = false
                    }
                }
                NavRow("诊断日志", "崩溃与运行日志（已脱敏），可分享或复制为 Issue 模板") {
                    crashText = com.javboss.android.core.log.Diagnostics.buildReport(context)
                    crashLogOpen = true
                }
                NavRow(
                    "下载镜像",
                    com.javboss.android.data.update.UpdateMirror.label(prefs.updateMirror),
                ) {
                    mirrorInput = ""
                    mirrorEditing = false
                    speedResults = emptyMap()
                    autoApplied = null
                    testError = null
                    mirrorDialog = true
                }
                NavRow("打开 Releases 页面", com.javboss.android.data.update.UpdateChecker.RELEASES_PAGE) {
                    runCatching {
                        context.startActivity(
                            android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(com.javboss.android.data.update.UpdateChecker.RELEASES_PAGE),
                            ),
                        )
                    }
                }
            }

            SectionCard("备份与恢复", "把设置/进度/字幕状态打包或分享，换机用") {
                NavRow("导出备份", "设置 + 观看进度 + 字幕索引/选择 + 搜索历史，一个 JSON 文件") {
                    backupMsg = null
                    exportBackup.launch("javboss-backup.json")
                }
                NavRow("分享备份", "生成 JSON 后直接调起分享（比另存为更顺手）") {
                    scope.launch {
                        runCatching {
                            val text = com.javboss.android.di.AppGraph.backup.exportJson()
                            val ok = com.javboss.android.core.share.FileSharing.shareText(
                                context, "javboss-backup.json", text, "application/json", "JavBoss 备份",
                            )
                            backupMsg = if (ok) "已准备备份，请选择分享目标" else "分享失败：没有可用的分享应用"
                        }.onFailure { backupMsg = "生成备份失败：" + it.message }
                    }
                }
                NavRow("从备份恢复", "设置按备份覆盖；观看记录 / 字幕索引取较新") {
                    backupMsg = null
                    importBackup.launch(arrayOf("application/json", "text/plain", "*/*"))
                }
                backupMsg?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SectionCard("账号", "修改访问密码、扩展令牌、退出登录") {
                NavRow("账号与安全", "修改访问密码、查看扩展令牌", onOpenAccount)
            }

            vm.message?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Button(
                onClick = { vm.logout(onLoggedOut) },
                enabled = !vm.loggingOut,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.error,
                ),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            ) { Text(if (vm.loggingOut) "退出中…" else "退出登录") }


            Text(
                "JavBoss Android v${com.javboss.android.BuildConfig.VERSION_NAME} · Client 模式 · App 设置与网页端互不影响",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
        }
    }

    val backupText = pendingBackup
    if (backupConfirmOpen && backupText != null) {
        val bkDesc = androidx.compose.runtime.remember(backupText) {
            runCatching { com.javboss.android.di.AppGraph.backup.describe(backupText) }
                .getOrElse { "无法解析备份文件：" + it.message }
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { backupConfirmOpen = false },
            title = { Text("从备份恢复？") },
            text = { Text(bkDesc, style = MaterialTheme.typography.bodySmall) },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        backupConfirmOpen = false
                        scope.launch {
                            runCatching {
                                val r = com.javboss.android.di.AppGraph.backup.importJson(backupText, applySettings = false)
                                backupMsg = r.summary() + "（设置未改动）"
                            }.onFailure { backupMsg = "恢复失败：" + it.message }
                        }
                    }) { Text("仅恢复数据") }
                    TextButton(onClick = {
                        backupConfirmOpen = false
                        scope.launch {
                            runCatching {
                                val r = com.javboss.android.di.AppGraph.backup.importJson(backupText, applySettings = true)
                                backupMsg = r.summary()
                            }.onFailure { backupMsg = "恢复失败：" + it.message }
                        }
                    }) { Text("全部恢复") }
                }
            },
            dismissButton = {
                TextButton(onClick = { backupConfirmOpen = false }) { Text("取消") }
            },
        )
    }

    updateInfo?.let { info ->
        com.javboss.android.ui.update.UpdateDialog(
            info = info,
            currentVersion = com.javboss.android.BuildConfig.VERSION_NAME,
            mirror = if (prefs.netProxyHost.isNotBlank()) "" else prefs.updateMirror,
            onDismiss = { updateInfo = null },
        )
    }

    if (serverUpdateOpen) {
        com.javboss.android.ui.server.ServerUpdateDialog(onDismiss = { serverUpdateOpen = false })
    }

    if (mirrorDialog) {
        // 测速完成后按速度降序：可用优先、KB/s 高的在前，失败的排最后
        val presetsOrdered = com.javboss.android.data.update.UpdateMirror.PRESETS.sortedWith(
            compareByDescending<Pair<String, String>> { speedResults[it.first]?.ok == true }
                .thenByDescending { speedResults[it.first]?.kbps ?: -1 },
        )
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!testingMirror) mirrorDialog = false },
            title = {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("更新下载镜像", modifier = Modifier.weight(1f))
                    androidx.compose.material3.TextButton(
                        enabled = !testingMirror,
                        onClick = {
                            testingMirror = true
                            testError = null
                            speedResults = emptyMap()
                            scope.launch {
                                val info = com.javboss.android.data.update.UpdateChecker
                                    .check(com.javboss.android.BuildConfig.VERSION_NAME)
                                    .getOrNull()
                                val apk = info?.apkUrl
                                if (apk.isNullOrBlank()) {
                                    testError = "拿不到 APK 地址（GitHub API 不可达？）"
                                    testingMirror = false
                                    return@launch
                                }
                                val targets = com.javboss.android.data.update.UpdateMirror.PRESETS
                                    .map { it.first }
                                    .toMutableList()
                                val custom = mirrorInput.trim()
                                if (custom.isNotBlank() && !targets.contains(custom)) targets.add(custom)
                                // 并发测速（每组 4 个）
                                kotlinx.coroutines.coroutineScope {
                                    targets.chunked(4).forEach { group ->
                                        group.map { m ->
                                            async {
                                                m to com.javboss.android.data.update.UpdateMirrorTester.test(m, apk)
                                            }
                                        }.map { it.await() }.forEach { (m, r) ->
                                            speedResults = speedResults + (m to r)
                                        }
                                    }
                                }
                                // 自动应用最快的可用镜像
                                val best = speedResults.entries
                                    .filter { it.value.ok && it.value.kbps > 0 }
                                    .maxByOrNull { it.value.kbps }
                                if (best != null) {
                                    runCatching { AppGraph.settings.setUpdateMirror(best.key) }
                                    autoApplied = "${best.value.label}（${best.value.kbps} KB/s）"
                                } else {
                                    autoApplied = null
                                }
                                testingMirror = false
                            }
                        },
                    ) { Text(if (testingMirror) "测速中…" else "测速") }
                }
            },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                ) {
                    presetsOrdered.forEach { (value, label) ->
                        val speed = speedResults[value]
                        val s = speed
                        val speedText = when {
                            testingMirror && s == null -> "测速中…"
                            s == null -> ""
                            !s.ok -> "失败"
                            s.kbps <= 0 -> "超时（${s.ttfbMs}ms）"
                            else -> "${s.kbps} KB/s · ${s.ttfbMs}ms"
                        }
                        val speedColor = when {
                            s == null -> MaterialTheme.colorScheme.onSurfaceVariant
                            !s.ok -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.primary
                        }
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                scope.launch { AppGraph.settings.setUpdateMirror(value) }
                                mirrorDialog = false
                            }.padding(vertical = 6.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Text(
                                (if (value == prefs.updateMirror) "✔ " else "") + label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (value == prefs.updateMirror) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Text(speedText, style = MaterialTheme.typography.labelSmall, color = speedColor)
                        }
                    }

                    // 自定义前缀：默认不聚焦、不弹键盘，点一下才编辑
                    val focusRequester = androidx.compose.runtime.remember {
                        androidx.compose.ui.focus.FocusRequester()
                    }
                    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
                    androidx.compose.runtime.LaunchedEffect(mirrorEditing) {
                        if (mirrorEditing) {
                            kotlinx.coroutines.delay(60)
                            runCatching { focusRequester.requestFocus() }
                            keyboard?.show()
                        }
                    }
                    if (!mirrorEditing) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp))
                                .clickable { mirrorEditing = true }
                                .padding(horizontal = 16.dp, vertical = 16.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Text(
                                mirrorInput.ifBlank { "自定义前缀（可选，点这里输入）" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (mirrorInput.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else {
                        androidx.compose.material3.OutlinedTextField(
                            value = mirrorInput,
                            onValueChange = { mirrorInput = it },
                            label = { Text("自定义前缀（可选，留空=直连）") },
                            placeholder = { Text("https://ghfast.top/") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                                .focusRequester(focusRequester),
                        )
                    }
                    mirrorNotice?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    if (testError != null) {
                        Text(
                            testError!!,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    Text(
                        "当前使用：${com.javboss.android.data.update.UpdateMirror.label(prefs.updateMirror)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    autoApplied?.let { best ->
                        Text(
                            "✔ 已自动应用最快镜像：$best",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    Text(
                        "点某项可手动切换；测速后按速度降序排列（KB/s 越高越快）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    // 只有填了自定义前缀才覆盖；否则保留测速自动选中的镜像
                    val custom = mirrorInput.trim()
                    if (custom.isNotBlank()) {
                        val safe = com.javboss.android.core.update.UpdateSecurity.sanitizeMirror(custom)
                        if (safe.isEmpty()) {
                            mirrorNotice = "格式不对：需要 主机[:端口]（如 ghfast.top/ 或 http://192.168.1.1:8899/），已忽略本次输入"
                            return@TextButton
                        }
                        // https 不强制：http 也照存，只提示一句明文风险
                        mirrorNotice = if (safe.startsWith("http://", ignoreCase = true)) {
                            "已保存 http 前缀：更新包将走明文传输，请自行判断是否可接受"
                        } else {
                            null
                        }
                        scope.launch { AppGraph.settings.setUpdateMirror(safe) }
                    }
                    mirrorDialog = false
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(enabled = !testingMirror, onClick = { mirrorDialog = false }) { Text("取消") }
            },
        )
    }
    if (crashLogOpen) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { crashLogOpen = false }) {
            androidx.compose.material3.Card {
                androidx.compose.foundation.layout.Column(Modifier.padding(16.dp)) {
                    Text("诊断日志（已脱敏）", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "IP / 端口 / Cookie / 用户名 / 邮箱已自动替换，错误码与堆栈保留。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = crashText,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        modifier = Modifier
                            .heightIn(max = 460.dp)
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())
                            .padding(top = 8.dp),
                    )
                    // 手机上这一行放不下 4 个按钮（「关闭」会被挤出屏幕），拆成两行
                    androidx.compose.foundation.layout.Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = {
                            scope.launch {
                                runCatching {
                                    com.javboss.android.core.log.Diagnostics.shareFile(context, crashText)
                                }
                            }
                        }) { Text("分享") }
                        TextButton(onClick = {
                            runCatching {
                                val clip = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                    as android.content.ClipboardManager
                                clip.setPrimaryClip(
                                    android.content.ClipData.newPlainText(
                                        "JavBoss 诊断",
                                        com.javboss.android.core.log.Diagnostics.buildIssueTemplate(context),
                                    ),
                                )
                            }
                        }) { Text("复制为 Issue 模板", maxLines = 1, softWrap = false) }
                    }
                    androidx.compose.foundation.layout.Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = {
                            com.javboss.android.core.log.CrashLogger.clear(context)
                            crashLogOpen = false
                        }) { Text("清空", maxLines = 1, softWrap = false) }
                        TextButton(onClick = { crashLogOpen = false }) { Text("关闭", maxLines = 1, softWrap = false) }
                    }
                }
            }
        }
    }
}
/* ------------------------------------------------------------------ 组件 */

@Composable
private fun SectionCard(
    title: String,
    subtitle: String? = null,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.padding(start = 6.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
            }
        }
        AppCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { content() }
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ChoiceRow(title: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            options.forEach { (value, label) ->
                FilterChip(
                    selected = value == selected,
                    onClick = { onSelect(value) },
                    label = { Text(label) },
                )
            }
        }
    }
}

@Composable
private fun StepperRow(title: String, current: Int, options: List<Int>, onSelect: (Int) -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            options.forEach { value ->
                FilterChip(
                    selected = value == current,
                    onClick = { onSelect(value) },
                    label = { Text(value.toString()) },
                )
            }
        }
    }
}

@Composable
private fun NavRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun StepperSpeedRow(current: Float, onSelect: (Float) -> Unit) {
    Column {
        Text("默认倍速", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { value ->
                FilterChip(
                    selected = kotlin.math.abs(current - value) < 0.01f,
                    onClick = { onSelect(value) },
                    label = { Text(if (value == value.toInt().toFloat()) "${value.toInt()}.0x" else "${value}x") },
                )
            }
        }
    }
}
