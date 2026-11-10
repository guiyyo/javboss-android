package com.javboss.android.ui.tv

import com.javboss.android.core.update.UpdateSecurity
import com.javboss.android.di.AppGraph
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * 手机网页改某一项设置 → 写回 SettingsStore（与电视设置页走同一批 setter，所以实时生效）。
 *
 * 返回 null 表示成功；返回字符串表示失败原因。
 */
fun applyTvConfigField(key: String, rawValue: String): String? = runBlocking {
    val settings = AppGraph.settings
    val value = rawValue.trim()
    runCatching {
        when (key) {
            // 字幕
            "subFontScale" -> settings.setSubtitleFontScale(value.toFloatOrNull()?.coerceIn(0.8f, 1.6f) ?: 1.0f)
            "subBgAlpha" -> settings.setSubtitleBgAlpha(value.toFloatOrNull()?.coerceIn(0f, 1f) ?: 0.45f)
            "subtitleProxyHost" -> settings.setSubtitleProxyHost(value)
            "subtitleProxyPort" -> settings.setSubtitleProxyPort(value.toIntOrNull()?.coerceIn(0, 65535) ?: return@runBlocking "端口不合法")
            "subtitleProxyHttps" -> settings.setSubtitleProxyHttps(value.toBoolean())
            "subtitleChineseOnly" -> settings.setSubtitleChineseOnly(value.toBoolean())
            // 显示与外观
            "uiMode" -> settings.setUiMode(when (value) { "tv", "tablet", "phone" -> value; else -> "auto" })
            "preferDirect" -> settings.setPreferDirect(value.toBoolean())
            "playerSurfaceView" -> settings.setPlayerSurfaceView(value.toBoolean())
            // 安全
            "tvPinEnabled" -> {
                val on = value.toBoolean()
                if (on) {
                    val prefs = settings.uiPrefs.first()
                    if (prefs.tvPinHash.isBlank()) return@runBlocking "请先设置电视密码（「修改电视密码」）"
                }
                settings.setTvPinEnabled(on)
            }
            "tvPinNew" -> {
                if (value.isBlank()) return@runBlocking null
                if (!value.matches(Regex("^\\d{4,6}$"))) return@runBlocking "密码必须是 4–6 位数字"
                settings.setTvPin(value)
                settings.setTvPinEnabled(true)
            }
            // 更新
            "updateMirror" -> settings.setUpdateMirror(UpdateSecurity.sanitizeMirror(value))
            // 其他
            "netProxyType" -> settings.setNetProxyType(if (value == "socks") "socks" else "http")
            "netProxyHost" -> settings.setNetProxyHost(value)
            "netProxyPort" -> settings.setNetProxyPort(value.toIntOrNull()?.coerceIn(0, 65535) ?: return@runBlocking "端口不合法")
            else -> return@runBlocking "未知设置项：" + key
        }
    }.onFailure { return@runBlocking it.message ?: "写入失败" }
    null
}

private fun String.toBoolean(): Boolean = this.equals("true", true) || this == "1" || this == "on"
