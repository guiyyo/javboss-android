package com.javboss.android.ui.tv

import android.content.Context
import com.javboss.android.core.lan.LanConfigServer
import com.javboss.android.data.settings.UiPrefs
import com.javboss.android.di.AppGraph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * 电视扫码配置服务的运行时（进程内单例，端口常开）。
 *
 * 关键点：**每次请求都从 DataStore 读最新设置**（freshPrefs），
 * 不能用界面层的 rememberUpdatedState 快照——退出设置页后快照不再更新，
 * 会导致网页读到旧值、看起来"改了不生效"。
 */
object TvLanRuntime {

    private val _url = MutableStateFlow("")
    val url: StateFlow<String> = _url

    private val _hint = MutableStateFlow<String?>(null)
    val hint: StateFlow<String?> = _hint

    @Volatile
    var server: LanConfigServer? = null
        private set

    /** 当前设置（每次重新读，保证新鲜） */
    fun freshPrefs(): UiPrefs = runBlocking {
        runCatching { AppGraph.settings.uiPrefs.first() }.getOrElse { UiPrefs() }
    }

    /** 启动（幂等）：电视界面一进来就调，之后常开。 */
    fun startOnce(context: Context) {
        if (server != null && (server?.port ?: 0) > 0) {
            if (_url.value.isBlank()) updateUrl()
            return
        }
        val s = LanConfigServer(
            snapshot = { freshPrefs() },
            applyField = { key, value -> applyTvConfigField(key, value) },
            pageHtml = { token -> com.javboss.android.core.lan.LanConfigPage.build(context, token) },
            capsInfo = { lanCapabilitiesJson() },
            actionCall = { name, params -> lanActionJson(context, name, params) },
            mirrorJson = { TvSettingsMirror.json(freshPrefs()) },
            serverInfo = { lanServerInfoJson(context) },
            serverCheck = { lanServerCheckJson(context) },
            dirList = { lanDirsJson(context) },
            cleanupPreview = { id, cats -> lanCleanupPreviewJson(id, cats) },
            cleanupRun = { id, files -> lanCleanupRunJson(id, files) },
            processDir = { id, form -> lanProcessJson(id, form) },
        )
        s.start()
        server = s
        updateUrl()
    }

    private fun updateUrl() {
        val s = server ?: return
        val ip = LanConfigServer.lanIp()
        if (s.port > 0 && ip != null) {
            _url.value = s.url(ip)
            _hint.value = null
        } else {
            _url.value = ""
            _hint.value = if (s.port == 0) "端口启动失败（可能被占用）" else "没拿到本机局域网 IP"
        }
    }
}
