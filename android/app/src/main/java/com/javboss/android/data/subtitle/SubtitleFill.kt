package com.javboss.android.data.subtitle

import android.content.Context
import com.javboss.android.core.net.ApiResult
import com.javboss.android.di.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * 批量补齐（S7 + S8）。
 *
 * 硬性规则（用户要求）：
 * 1. **已有字幕一律跳过**：在线外挂（ONLINE）、内嵌（EMBEDDED）、已标记「无需字幕」都跳过；
 * 2. **番号必须完全对上才下载**：候选标题/文件名里的「字母+数字」必须与番号完全一致
 *    （`JUR-897` 不会匹配到 `JUR-8970`），否则不下载，进入「待复核」；
 * 3. **限速**：每条之间可配置间隔（默认 2 秒），避免字幕源风控/封 IP；
 * 4. 未找到的条目进入「待复核」列表，可批量标记「无需字幕」或重试。
 */
object SubtitleFill {

    data class State(
        val running: Boolean = false,
        val total: Int = 0,
        val done: Int = 0,
        val filled: Int = 0,
        val skipped: Int = 0,
        val noMatch: Int = 0,
        val failed: Int = 0,
        val currentCode: String = "",
        val startedAt: Long = 0L,
        val finishedAt: Long = 0L,
        val message: String = "尚未开始",
        val intervalMs: Long = 2000L,
    ) {
        val elapsedMs: Long
            get() = if (startedAt == 0L) 0 else (if (finishedAt > 0) finishedAt else System.currentTimeMillis()) - startedAt
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** 待复核条目：番号 + 失败原因 + 时间（持久化，旧格式是纯字符串数组，读取时兼容） */
    data class ManualEntry(val code: String, val reason: String = "", val at: Long = 0L)

    private val _manual = MutableStateFlow<List<ManualEntry>>(emptyList())
    val manual: StateFlow<List<ManualEntry>> = _manual.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private lateinit var appContext: Context
    private var manualFile: File? = null
    private var stateFile: File? = null

    private fun saveState() {
        val f = stateFile ?: return
        val st = _state.value
        scope.launch {
            runCatching {
                f.parentFile?.mkdirs()
                val obj = kotlinx.serialization.json.buildJsonObject {
                    put("running", kotlinx.serialization.json.JsonPrimitive(st.running))
                    put("total", kotlinx.serialization.json.JsonPrimitive(st.total))
                    put("done", kotlinx.serialization.json.JsonPrimitive(st.done))
                    put("filled", kotlinx.serialization.json.JsonPrimitive(st.filled))
                    put("noMatch", kotlinx.serialization.json.JsonPrimitive(st.noMatch))
                    put("failed", kotlinx.serialization.json.JsonPrimitive(st.failed))
                    put("intervalMs", kotlinx.serialization.json.JsonPrimitive(st.intervalMs))
                }
                f.writeText(obj.toString())
            }
        }
    }

    /** 进程被杀后自动续跑（上次 running=true） */
    fun autoResume(context: Context) {
        val f = java.io.File(java.io.File(context.filesDir, "subtitles"), "fill.json")
        stateFile = f
        if (!f.exists()) return
        val wasRunning = runCatching {
            val o = kotlinx.serialization.json.Json.parseToJsonElement(f.readText())
                as kotlinx.serialization.json.JsonObject
            (o["running"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toBoolean() ?: false
        }.getOrDefault(false)
        if (wasRunning && !_state.value.running) {
            com.javboss.android.core.log.AppLog.i("JavBossFill", "auto-resume fill after process restart")
            start(context.applicationContext, limit = 0, intervalMs = 2000L)
        }
    }

    @Volatile private var cancelRequested = false

    // ---------------- 番号严格匹配 ----------------

    /** 全角→半角 + 只保留字母/数字，其余当分隔符 */
    /**
     * 番号白名单（安全审计：服务端返回的 code 不可信）。
     * recordHistory / lastInstalledMachine 直接用 File(dir, code) 拼路径，
     * 若 code 含 ../ 就能在 app 私有目录写别的文件。统一收紧到 [A-Za-z0-9_-]{2,32}。
     */
    private val SAFE_CODE = Regex("^[A-Za-z0-9_-]{2,32}$")

    private fun safeCode(code: String): String? {
        val c = code.trim()
        return if (SAFE_CODE.matches(c)) c else null
    }

    private fun tokens(s: String): List<String> {
        val sb = StringBuilder(s.length + 8)
        for (ch in s) {
            val half = when {
                ch.code in 0xFF01..0xFF5E -> (ch.code - 0xFEE0).toChar() // 全角 ASCII
                ch.code == 0x3000 -> ' '
                else -> ch
            }
            sb.append(if (half.isLetterOrDigit()) half.uppercaseChar() else ' ')
        }
        return sb.split(' ').filter { it.isNotBlank() }
    }

    /** 去掉分隔符后的番号（`JUR-897` → `JUR897`） */
    private fun compactCode(code: String): String = tokens(code).joinToString("")

    /** 语言/噪声词：这些 token 不参与番号拼接，避免 `CEMD-908.zh-cn` 因紧邻字母被误拒 */
    private val NOISE_TOKENS = setOf(
        "ZH", "CN", "CHS", "CHT", "CHI", "ZHO", "TW", "HK", "SG",
        "EN", "ENG", "JA", "JPN", "JP", "KO", "KOR",
        "SUB", "SUBS", "SUBTITLE", "SRT", "ASS", "VTT", "SSA",
        "BY", "TRANS", "TRANSBY", "TRANSCODE", "HARDSUB", "SOFTSUB",
        "HD", "FHD", "UHD", "4K", "8K", "1080P", "720P", "2160P",
        "UNCENSORED", "CENSORED", "LEAK", "MIDE", "AI",
    )

    /**
     * 候选名称是否与番号匹配（用户要求的归一化规则）：
     * 1. 全角转半角，**只保留字母/数字**，符号与分隔符作分词；
     * 2. 相邻 token 依次拼接，与「番号压缩串」完全相等才算命中
     *    → `CEMD-908` / `CEMD 908` / `CEMD908` / `CEMD-908.zh-cn(by transub)` 都命中；
     *    → `CEMD-9080`、`2019_Ausser Kontrolle - Halt` 都不命中；
     * 3. 纯语言/噪声 token（ZH、CN、EN、SUB、BY…）在拼接时跳过。
     */
    fun matchesCode(text: String, code: String): Boolean {
        val target = compactCode(code)
        if (target.length < 4) return false
        val ts = tokens(text)
        for (i in ts.indices) {
            val sb = StringBuilder()
            var j = i
            while (j < ts.size) {
                val tk = ts[j]
                if (tk !in NOISE_TOKENS) sb.append(tk)
                val cur = sb.toString()
                if (cur == target) return true
                // 允许番号后面多 1~2 个字母后缀：SONE-448S / IPZZ-725C 也认；
                // 但多出数字（SONE-4480）仍然不算，避免误匹配别的番号。
                if (cur.length > target.length && cur.startsWith(target)) {
                    val rest = cur.substring(target.length)
                    if (rest.length <= 2 && rest.all { it in 'A'..'Z' }) return true
                }
                if (cur.length >= target.length || sb.length > target.length) break
                j++
            }
        }
        return false
    }

    /** 从名称里提取语言（供打分用） */
    fun languageOf(text: String): String? =
        tokens(text).firstNotNullOfOrNull { SubtitleLang.normalize(it) }

    // ---------------- 状态持久化 ----------------

    @Volatile private var manualLoaded = false

    suspend fun init(context: Context) {
        appContext = context.applicationContext
        stateFile = File(File(context.filesDir, "subtitles"), "fill.json")
        val f = File(File(context.filesDir, "subtitles"), "manual.json")
        manualFile = f
        if (manualLoaded) return
        if (f.exists()) {
            runCatching {
                val arr = kotlinx.serialization.json.Json.parseToJsonElement(f.readText())
                    as kotlinx.serialization.json.JsonArray
                _manual.value = arr.mapNotNull { el ->
                    when (el) {
                        is kotlinx.serialization.json.JsonPrimitive ->
                            el.content.takeIf { it.isNotBlank() }?.let { ManualEntry(it) }
                        is kotlinx.serialization.json.JsonObject -> {
                            val code = el["code"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                            val reason = el["reason"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty()
                            val at = el["at"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull() } ?: 0L
                            code?.takeIf { it.isNotBlank() }?.let { ManualEntry(it, reason, at) }
                        }
                        else -> null
                    }
                }
            }
            manualLoaded = true
        }
    }

    /** 串行化 manual.json 写盘（安全审计：以前每次变更都起一个协程写同一文件）。 */
    private val manualWriteMutex = kotlinx.coroutines.sync.Mutex()

    private fun saveManual() {
        val f = manualFile ?: return
        val snapshot = _manual.value
        scope.launch {
            manualWriteMutex.withLock {
            runCatching {
                f.parentFile?.mkdirs()
                val arr = kotlinx.serialization.json.JsonArray(
                    snapshot.map { e ->
                        kotlinx.serialization.json.JsonObject(
                            mapOf(
                                "code" to kotlinx.serialization.json.JsonPrimitive(e.code),
                                "reason" to kotlinx.serialization.json.JsonPrimitive(e.reason),
                                "at" to kotlinx.serialization.json.JsonPrimitive(e.at),
                            ),
                        )
                    },
                )
                f.writeText(arr.toString())
            }
            }
        }
    }

    fun removeManual(code: String) {
        _manual.value = _manual.value.filterNot { it.code == code }
        saveManual()
    }

    fun clearManual() {
        _manual.value = emptyList()
        saveManual()
    }

    /** 手动把某条标记为「本片无需字幕」并从待复核列表移除 */
    /** 标记「本片无需字幕」：保留在待复核列表（只是状态变了），便于回看 */
    suspend fun markNoNeed(code: String) {
        runCatching { SubtitleIndex.setNoNeed(code, true) }
    }

    /** 把「待复核」里的全部条目标记为「本片无需字幕」并清空列表 */
    suspend fun markAllManualNoSubtitle(context: Context): Int {
        init(context)          // 先把 manual.json 读进内存
        SubtitleIndex.init(context)
        val list = _manual.value.toList()
        com.javboss.android.core.log.AppLog.i("JavBossFill", "markAllManualNoNeed: " + list.size + " items")
        var n = 0
        for (entry in list) {
            runCatching {
                SubtitleIndex.setNoSubtitle(entry.code, true)
                n++
            }
        }
        return n
    }

    /** 重试「待复核」里的全部条目（成功的会从列表移除） */
    fun retryManual(context: Context, intervalMs: Long = 2000L) {
        // 与 start() 同一把闸：已有任务在跑就别再起第二个（避免同一条被处理两遍）
        if (job?.isActive == true) return
        if (!runningFlag.compareAndSet(false, true)) return
        acquireLocks(context)
        if (_state.value.running) return
        appContext = context.applicationContext
        cancelRequested = false
        // 通知栏「停止」按钮回调（在通知上点停止 = 调 stop()）
        com.javboss.android.core.task.TaskForegroundService.onStopRequested = { stop() }
        job = scope.launch {
            runCatching {
                SubtitleIndex.init(context)
                init(context)
                val list = _manual.value.toList()
                _state.value = State(
                    running = true,
                    total = list.size,
                    startedAt = System.currentTimeMillis(),
                    intervalMs = intervalMs,
                    message = "重试待复核 ${list.size} 条…",
                )
                com.javboss.android.core.task.TaskForegroundService.start(
                    appContext, "重试失败字幕", "正在重新搜索…",
                )
                for (entry in list) {
                    if (cancelRequested) break
                    _state.value = _state.value.copy(currentCode = entry.code)
                    val before = _state.value.filled
                    fillOne(entry.code)
                    if (_state.value.filled > before) {
                        _manual.value = _manual.value.filterNot { it.code == entry.code }
                        saveManual()
                    }
                    saveState()
                    delay(intervalMs)
                }
                _state.value = _state.value.copy(
                    running = false,
                    finishedAt = System.currentTimeMillis(),
                    message = "重试完成",
                )
                saveState()
                finishWithSummary("重试失败字幕", cancelled = cancelRequested)
            }.onFailure { e ->
                val msg = if (e is kotlinx.coroutines.CancellationException) "已取消"
                else "重试失败：" + (e.message ?: "未知错误")
                _state.value = _state.value.copy(running = false, message = msg)
            }
        }
        job?.invokeOnCompletion { runningFlag.set(false); releaseLocks() }
    }

    /**
     * 检查并升级机翻字幕：已安装的字幕若为机翻，且能匹配到人工翻译且番号一致 → 替换（旧文件备份为 active.srt.machine.bak）。
     */
    fun upgradeMachine(context: Context, intervalMs: Long = 2000L) {
        // 与 start() 同一把闸：已有任务在跑就别再起第二个（避免同一条被处理两遍）
        if (job?.isActive == true) return
        if (!runningFlag.compareAndSet(false, true)) return
        acquireLocks(context)
        if (_state.value.running) return
        appContext = context.applicationContext
        cancelRequested = false
        job = scope.launch {
            runCatching {
                SubtitleIndex.init(context)
                init(context)
                val codes = _statesInstalled()
                _state.value = State(
                    running = true,
                    total = codes.size,
                    startedAt = System.currentTimeMillis(),
                    intervalMs = intervalMs,
                    message = "检查机翻字幕 ${codes.size} 条…",
                )
                com.javboss.android.core.task.TaskForegroundService.start(
                    appContext, "升级机翻字幕", "正在寻找更好的人工翻译…",
                )
                for (code in codes) {
                    if (cancelRequested) break
                    _state.value = _state.value.copy(currentCode = code)
                    if (lastInstalledMachine(code) == true) {
                        val res = AppGraph.subtitle.searchOnline(code)
                        val human = res.getOrNull()
                            ?.filter { matchesCode(it.title, code) && isHumanTranslated(it.title) }
                            ?.maxByOrNull { score(it, code) }
                        if (human != null) {
                            val dir = java.io.File(java.io.File(appContext.filesDir, "subtitles"), code)
                            runCatching {
                                val cur = java.io.File(dir, "active.srt")
                                if (cur.exists()) cur.copyTo(java.io.File(dir, "active.srt.machine.bak"), overwrite = true)
                            }
                            val r = AppGraph.subtitle.install(code, human)
                            if (r.isSuccess) {
                                recordHistory(code, human.title, false)
                                _state.value = _state.value.copy(filled = _state.value.filled + 1)
                            }
        job?.invokeOnCompletion { runningFlag.set(false); releaseLocks() }
                        }
                    }
                    _state.value = _state.value.copy(done = _state.value.done + 1)
                    saveState()
                    delay(intervalMs)
                }
                _state.value = _state.value.copy(
                    running = false,
                    finishedAt = System.currentTimeMillis(),
                    message = "升级检查完成",
                )
                saveState()
                finishWithSummary("升级机翻字幕", cancelled = cancelRequested)
            }.onFailure { e ->
                _state.value = _state.value.copy(running = false, message = "升级失败：${e.message}")
            }
        }
    }

    /** 已安装字幕的番号列表（按目录里是否有 active.srt） */
    private suspend fun _statesInstalled(): List<String> {
        val root = java.io.File(appContext.filesDir, "subtitles")
        return runCatching {
            root.listFiles()?.filter { it.isDirectory && java.io.File(it, "active.srt").exists() }
                ?.map { it.name } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun stop() {
        cancelRequested = true
        job?.cancel()
        _state.value = _state.value.copy(running = false, finishedAt = System.currentTimeMillis(), message = "已取消")
        saveState()
        com.javboss.android.core.task.TaskForegroundService.stop(appContext)
    }

    // ---------------- 主流程 ----------------

    /**
     * @param limit 0=全部；>0 仅处理前 N 部
     * @param intervalMs 每条之间的间隔（限速）
     */
    /** 匹配规则自检（debug 输出，方便回归） */
    private fun selfTest() {
        val cases = listOf(
            "CEMD-908" to "CEMD-908.zh-cn(by transub)",
            "CEMD-908" to "CEMD 908 chs",
            "CEMD-908" to "CEMD908.srt",
            "CEMD-908" to "CEMD-9080.zh.srt",
            "HALT-072" to "2019_Ausser Kontrolle - Halt",
            "SNOS-079" to "ＳＮＯＳ－０７９ 简体中文",
        )
        for ((code, name) in cases) {
            com.javboss.android.core.log.AppLog.i(
                "JavBossMatch",
                code + " vs [" + name + "] → " + matchesCode(name, code),
            )
        }
    }

    /** R9：running 的检查与置位必须原子（原来 check-then-set 之间有竞态，可能同时起两个任务）。 */
    private val runningFlag = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 应用级保活（不依赖前台服务，服务被系统回收也还能撑一段时间） */
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null

    fun isRunning(): Boolean = runningFlag.get()

    /** 任务收尾：留一条"已完成/已停止"的结果通知（不自动消失） */
    private fun finishWithSummary(title: String, cancelled: Boolean) {
        val st = _state.value
        val text = buildString {
            append(if (cancelled) "已停止" else "已完成")
            append("：成功 ").append(st.filled)
            if (st.noMatch > 0) append("（无匹配 ").append(st.noMatch).append("）")
            if (st.failed > 0) append("（失败 ").append(st.failed).append("）")
            if (st.skipped > 0) append("（跳过 ").append(st.skipped).append("）")
            append(" · 共 ").append(st.total).append(" 部")
        }
        com.javboss.android.core.task.TaskForegroundService.finish(appContext, title, text)
    }

    private fun acquireLocks(ctx: android.content.Context) {
        if (wakeLock == null) {
            wakeLock = runCatching {
                (ctx.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager)
                    .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "JavBoss:fill")
                    .apply { setReferenceCounted(false); acquire(4 * 60 * 60 * 1000L) }
            }.getOrNull()
        }
        if (wifiLock == null) {
            wifiLock = runCatching {
                @Suppress("DEPRECATION")
                (ctx.applicationContext.getSystemService(android.content.Context.WIFI_SERVICE) as android.net.wifi.WifiManager)
                    .createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "JavBoss:fill")
                    .apply { setReferenceCounted(false); acquire() }
            }.getOrNull()
        }
    }

    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wifiLock = null
    }

    /** 电池优化是否已忽略（false = 系统可能挂起我们）；MIUI/HyperOS 上尤其需要关掉限制 */
    fun batteryRestricted(ctx: android.content.Context): Boolean {
        val pm = ctx.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
            ?: return false
        return !pm.isIgnoringBatteryOptimizations(ctx.packageName)
    }

    fun isMiuiLike(): Boolean =
        runCatching { android.os.Build.MANUFACTURER.lowercase().let { it.contains("xiaomi") || it.contains("redmi") } }
            .getOrDefault(false)

    fun start(context: Context, limit: Int = 0, intervalMs: Long = 2000L) {
        com.javboss.android.core.log.AppLog.i("JavBossFill", "start() entered, running=" + _state.value.running)
        // 双保险：flag 与 job 状态任一表示在跑，都直接忽略（修"停止后立刻开始导致同一条跑两遍"）
        if (job?.isActive == true) {
            com.javboss.android.core.log.AppLog.w("JavBossFill", "start() ignored: job still active")
            return
        }
        if (!runningFlag.compareAndSet(false, true)) {
            com.javboss.android.core.log.AppLog.w("JavBossFill", "start() ignored: already running")
            return
        }
        acquireLocks(context)
        // 限速参数夹在 1s~15s，避免 0/负数把字幕源打爆
        val safeInterval = intervalMs.coerceIn(1_000L, 15_000L)
        appContext = context.applicationContext
        cancelRequested = false
        job = scope.launch {
            _state.value = State(
                running = true,
                startedAt = System.currentTimeMillis(),
                intervalMs = intervalMs,
                message = "正在收集待补条目…",
            )
            com.javboss.android.core.log.AppLog.i("JavBossFill", "coroutine started")
            saveState()
            if (com.javboss.android.BuildConfig.DEBUG) selfTest()
            runCatching {
                com.javboss.android.core.task.TaskForegroundService.start(
                    appContext, "批量补齐字幕", "正在搜索并下载字幕…",
                )
                com.javboss.android.core.log.AppLog.i("JavBossFill", "foreground service requested")
                SubtitleIndex.init(context)
                init(context)

                // 1) 收集：只留「没有字幕且未标记无需」的番号
                val targets = mutableListOf<String>()
                val seen = mutableSetOf<String>()
                var offset = 0
                val pageSize = 100
                var page = 1
                var collectTruncated = false
                while (!cancelRequested) {
                    val res = AppGraph.jav.list(
                        com.javboss.android.data.repo.JavQuery(pageSize = pageSize), offset,
                    )
                    if (res is ApiResult.Failure) break
                    val items = (res as? ApiResult.Success)?.data?.items ?: emptyList()
                    if (items.isEmpty()) break
                    for (item in items) {
                        val code = item.code.trim()
                        if (code.isBlank()) continue
                        if (safeCode(code) == null) {
                            com.javboss.android.core.log.AppLog.w("JavBossFill", "skip unsafe code: " + code.take(40))
                            continue
                        }
                        if (!seen.add(code)) continue
                        val st = SubtitleIndex.get(code)
                        // 唯一跳过条件：本机确实已安装过字幕文件，或用户标记了「无需字幕」
                        val installed = runCatching { AppGraph.subtitle.current(code) != null }
                            .getOrDefault(false)
                        val localHit = runCatching {
                            com.javboss.android.di.AppGraph.subtitle.findLocal(code).isNotEmpty()
                        }.getOrDefault(false)
                        // 注意：这里**不再**把「无字幕」条目重新 addManual。
                        // 以前每次开始补齐都会把 manual.json 里所有无字幕番号重加一遍，
                        // 导致用户在待复核里点过的「忽略」下次补齐又冒出来（manual.json 本身已持久化，
                        // 真正的待复核条目由 fillOne 匹配失败时写入）。
                        if (installed || localHit || st?.noNeedSubtitle == true || st?.noSubtitle == true) continue
                        targets.add(code)
                    }
                    if (limit > 0 && targets.size >= limit) break
                    if (items.size < pageSize) break
                    offset += pageSize
                    page++
                    if (page > 60) {
                        collectTruncated = true
                        break
                    }
                }

                val work = if (limit > 0) targets.take(limit) else targets
                com.javboss.android.core.log.AppLog.i("JavBossFill", "targets=${targets.size} work=${work.size}")
                _state.value = _state.value.copy(
                    total = work.size,
                    message = when {
                        work.isEmpty() -> "没有需要补齐的条目"
                        collectTruncated -> "开始补齐 " + work.size + " 部（库里超过单次收集上限 6000 部，跑完可再运行继续）"
                        else -> "开始补齐 " + work.size + " 部（间隔 " + (safeInterval / 1000) + "s）"
                    },
                )

                // 通知栏带进度条：总数 / 已完成 / 当前番号（真机反馈：以前后台看不出进度）
                fun pushProgress() {
                    val st = _state.value
                    com.javboss.android.core.task.TaskForegroundService.updateProgress(
                        appContext,
                        "批量补齐字幕",
                        "已完成 " + st.done + " / " + st.total + (if (st.currentCode.isNotBlank()) " · " + st.currentCode else ""),
                        st.total,
                        st.done,
                    )
                }

                for (code in work) {
                    if (cancelRequested) break
                    _state.value = _state.value.copy(currentCode = code)
                    pushProgress()
                    com.javboss.android.core.log.AppLog.i("JavBossFill", "processing $code")
                    fillOne(code)
                    pushProgress()
                    saveState()
                    // 限速：避免字幕源风控
                    delay(safeInterval)
                }

                _state.value = _state.value.copy(
                    running = false,
                    finishedAt = System.currentTimeMillis(),
                    message = if (cancelRequested) "已停止" else "补齐完成",
                )
                saveState()
                finishWithSummary("批量补齐字幕", cancelled = cancelRequested)
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) {
                    _state.value = _state.value.copy(
                        running = false,
                        finishedAt = System.currentTimeMillis(),
                        message = "已取消",
                    )
                } else {
                    com.javboss.android.core.log.AppLog.e("JavBossFill", "fill exception: " + e.message, e)
                    _state.value = _state.value.copy(
                        running = false,
                        finishedAt = System.currentTimeMillis(),
                        message = "补齐失败：" + (e.message ?: "未知错误"),
                    )
                }
            }
        }
        // 只有"这个 job 真正结束"时才清标志与锁，避免旧任务收尾误清新任务的标志
        job?.invokeOnCompletion {
            runningFlag.set(false)
            releaseLocks()
            com.javboss.android.core.log.AppLog.i("JavBossFill", "job completed, flag released")
        }
    }

    private suspend fun fillOne(code: String) {
        val search = AppGraph.subtitle.searchOnline(code)
        val found = search.getOrNull()
        if (found == null) {
            com.javboss.android.core.log.AppLog.w(
                "JavBossFill",
                "search failed for " + code + ": " + (search.exceptionOrNull()?.message ?: "unknown"),
            )
            _state.value = _state.value.copy(done = _state.value.done + 1, failed = _state.value.failed + 1)
            addManual(code, "搜索失败（站点不可达/超时）")
            return
        }
        // 严格匹配：番号的字母+数字必须完全一致
        val matched = found.filter { c -> matchesCode(c.title, code) }
        com.javboss.android.core.log.AppLog.i(
            "JavBossFill",
            code + " candidates=" + found.size + " matched=" + matched.size +
                " titles=" + found.take(3).map { it.title.take(28) },
        )
        if (matched.isEmpty()) {
            addManual(code, "无匹配（站点没有该番号）")
            runCatching { SubtitleIndex.setNoSubtitle(code, true) }
            _state.value = _state.value.copy(done = _state.value.done + 1, noMatch = _state.value.noMatch + 1)
            return
        }
        // 打分排序：优先中文、行数/时长比合理的；**逐个尝试**，某个候选详情页被限流就换下一个
        val ranked = matched.sortedByDescending { score(it, code) }
        var lastError: String? = null
        for (candidate in ranked.take(3)) {
            val install = AppGraph.subtitle.install(code, candidate)
            if (install.isSuccess) {
                recordHistory(code, candidate.title, isMachineTranslated(candidate.title))
                runCatching { SubtitleIndex.markOnline(code) }
                _state.value = _state.value.copy(done = _state.value.done + 1, filled = _state.value.filled + 1)
                return
            }
            val msg = install.exceptionOrNull()?.message ?: "unknown"
            lastError = msg
            com.javboss.android.core.log.AppLog.w(
                "JavBossFill",
                "install failed for " + code + " [" + candidate.title.take(28) + "]: " + msg,
            )
            if (cancelRequested) return
        }
        val reason = when {
            lastError == null -> "下载/写入失败"
            lastError!!.contains("解析下载地址") -> "下载地址解析失败（源站限流，稍后重试）"
            lastError!!.contains("写入") || lastError!!.contains("No space", true) -> "写入失败（存储空间/权限）"
            else -> "下载失败：" + lastError!!.take(30)
        }
        addManual(code, reason)
        runCatching { SubtitleIndex.setNoSubtitle(code, true) }
        _state.value = _state.value.copy(done = _state.value.done + 1, failed = _state.value.failed + 1)
    }

    /** 机翻/AI 字幕特征词（命中则视为机翻） */
    private val MACHINE_HINTS = listOf(
        "机翻", "机器翻译", "ai翻译", "ai 翻译", "by transub", "transub",
        "whisper", "whisperjav", "gpt", "deepseek", "auto-translate", "autotranslate",
        " mt ", "mt)", "machine",
    )

    /** 人工翻译特征词（命中则视为人工，优先） */
    private val HUMAN_HINTS = listOf(
        "精翻", "人工", "手翻", "官中", "官方", "字幕组", "简日", "繁日", "特效",
    )

    fun isMachineTranslated(title: String): Boolean {
        val t = title.lowercase()
        return MACHINE_HINTS.any { t.contains(it) }
    }

    private fun isHumanTranslated(title: String): Boolean {
        val t = title.lowercase()
        return HUMAN_HINTS.any { t.contains(it) } && !isMachineTranslated(title)
    }

    /** 记录字幕历史（来源/是否机翻/时间），用于「升级替换」判断 */
    private fun recordHistory(rawCode: String, title: String, machine: Boolean) {
        val code = safeCode(rawCode) ?: return
        scope.launch {
            runCatching {
                val dir = java.io.File(java.io.File(appContext.filesDir, "subtitles"), code)
                dir.mkdirs()
                val f = java.io.File(dir, "history.json")
                val arr = if (f.exists()) {
                    (kotlinx.serialization.json.Json.parseToJsonElement(f.readText())
                        as? kotlinx.serialization.json.JsonArray)?.toMutableList() ?: mutableListOf()
                } else mutableListOf()
                arr.add(
                    kotlinx.serialization.json.buildJsonObject {
                        put("title", kotlinx.serialization.json.JsonPrimitive(title))
                        put("machine", kotlinx.serialization.json.JsonPrimitive(machine))
                        put("at", kotlinx.serialization.json.JsonPrimitive(System.currentTimeMillis()))
                    },
                )
                f.writeText(kotlinx.serialization.json.JsonArray(arr).toString())
            }
        }
    }

    /** 最近一次安装的字幕是否机翻 */
    private fun lastInstalledMachine(rawCode: String): Boolean? {
        val code = safeCode(rawCode) ?: return null
        return runCatching {
            val f = java.io.File(java.io.File(appContext.filesDir, "subtitles"), "$code/history.json")
            if (!f.exists()) return null
            val arr = kotlinx.serialization.json.Json.parseToJsonElement(f.readText())
                as? kotlinx.serialization.json.JsonArray ?: return null
            val last = arr.lastOrNull() as? kotlinx.serialization.json.JsonObject ?: return null
            (last["machine"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toBoolean()
        }.getOrNull()
    }

    private fun score(c: SubtitleCandidate, code: String): Int {
        var s = 0
        val lang = languageOf(c.title) ?: c.language
        if (SubtitleLang.isPreferred(lang)) s += 40
        if (matchesCode(c.title, code)) s += 30
        // 人工翻译优先（+40），机翻降级（-30）
        if (isHumanTranslated(c.title)) s += 40 else if (isMachineTranslated(c.title)) s -= 30
        if (c.title.contains("HD") || c.title.contains("4K")) s -= 15
        return s
    }

    private fun addManual(code: String, reason: String) {
        val existing = _manual.value.firstOrNull { it.code == code }
        _manual.value = if (existing == null) {
            _manual.value + ManualEntry(code, reason, System.currentTimeMillis())
        } else {
            // 已有则更新原因（重试后又失败 → 换成最新原因）
            _manual.value.map { if (it.code == code) ManualEntry(code, reason, System.currentTimeMillis()) else it }
        }
        saveManual()
    }
}
