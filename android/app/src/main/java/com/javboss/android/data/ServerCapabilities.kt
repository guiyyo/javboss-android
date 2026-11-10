package com.javboss.android.data

import com.javboss.android.core.net.ApiResult
import com.javboss.android.di.AppGraph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 服务端能力探测（上游 2.1.4 / 2.1.5 的新接口是否可用）。
 *
 * 目的：低版本服务端上**隐藏**用不了的入口，并明确提示「请升级服务端」，
 * 而不是给用户一个点了报错的按钮。
 */
object ServerCapabilities {

    data class Caps(
        val checked: Boolean = false,
        val version: String = "",
        val latestVersion: String = "",
        val supportsUpdateApi: Boolean = false,
        val supportsVideoDirs: Boolean = false,
        val loading: Boolean = false,
    ) {
        /** >= 2.1.4：视频子目录 + 服务器更新 */
        val supports214: Boolean get() = compareVersion(version, "2.1.4") >= 0
        /** >= 2.1.5：目录垃圾清理 + 整理增强参数 */
        val supports215: Boolean get() = compareVersion(version, "2.1.5") >= 0
        /** 版本过低时的提示文案（空 = 无需提示） */
        val upgradeHint: String
            get() = when {
                !checked -> ""
                version.isBlank() -> "服务端版本未知（连接异常？）"
                supports215 -> ""
                else -> "服务端 v$version 版本较低，目录清理/整理与视频子目录需要 v2.1.5+，请升级服务端后再用"
            }
    }

    private val _caps = MutableStateFlow(Caps())
    val caps: StateFlow<Caps> = _caps.asStateFlow()

    /** 比较 a/b 版本（"2.1.5" vs "2.1.4"，允许前导 v）。 */
    fun compareVersion(a: String, b: String): Int {
        fun parts(s: String) = s.trim().removePrefix("v").split('.', '-', '+')
            .map { it.toIntOrNull() ?: 0 }
        val x = parts(a)
        val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val l = x.getOrElse(i) { 0 }
            val r = y.getOrElse(i) { 0 }
            if (l != r) return if (l > r) 1 else -1
        }
        return 0
    }

    /** 探测一次（进设置页 / 服务器管理页时调用；失败不报错，只是标记不可用）。 */
    suspend fun refresh(force: Boolean = false) {
        if (_caps.value.loading) return
        if (_caps.value.checked && !force) return
        _caps.value = _caps.value.copy(loading = true)
        var version = ""
        var latest = ""
        var updateApi = false
        when (val r = AppGraph.serverTools.updateStatus()) {
            is ApiResult.Success -> {
                version = r.data.currentVersion
                latest = r.data.latestVersion
                updateApi = true
            }
            is ApiResult.Failure -> updateApi = false
        }
        var dirs = false
        when (val r = AppGraph.video.directories()) {
            is ApiResult.Success -> dirs = true
            is ApiResult.Failure -> dirs = false
        }
        _caps.value = Caps(
            checked = true,
            version = version,
            latestVersion = latest,
            supportsUpdateApi = updateApi,
            supportsVideoDirs = dirs,
            loading = false,
        )
    }
}
