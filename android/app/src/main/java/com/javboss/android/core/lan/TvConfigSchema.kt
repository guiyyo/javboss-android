package com.javboss.android.core.lan

import com.javboss.android.data.settings.UiPrefs

/**
 * 手机网页能操作的电视设置项。
 *
 * **必须与电视设置页逐项一致**（分组、顺序、标签都照抄 TvSettingsScreen），
 * 否则用户会看到"网页里有、电视上没有"或者"手机上改了电视没反应"。
 * 电视设置页新增一行，这里就加一条；反之亦然。
 */
enum class TvConfigType { BOOL, ENUM, INT, TEXT, ACTION, READONLY }

data class TvConfigField(
    val key: String,
    val group: String,
    val label: String,
    val type: TvConfigType,
    /** ENUM：value -> 显示名 */
    val options: List<Pair<String, String>> = emptyList(),
    val min: Int = 0,
    val max: Int = 0,
    val hint: String = "",
)

object TvConfigSchema {

    val fields: List<TvConfigField> = listOf(
        // ---------------- 字幕（电视「字幕」分组） ----------------
        TvConfigField(
            "subFontScale", "字幕", "字幕样式 · 字号", TvConfigType.ENUM,
            options = listOf("0.85" to "小", "1.0" to "标准", "1.25" to "大", "1.5" to "特大"),
        ),
        TvConfigField(
            "subBgAlpha", "字幕", "字幕样式 · 背景", TvConfigType.ENUM,
            options = listOf("0.0" to "无", "0.3" to "淡", "0.45" to "中", "0.7" to "浓"),
        ),
        TvConfigField("subtitleProxyHost", "字幕", "字幕代理 · 主机", TvConfigType.TEXT, hint = "留空=直连"),
        TvConfigField("subtitleProxyPort", "字幕", "字幕代理 · 端口", TvConfigType.INT, min = 0, max = 65535),
        TvConfigField("subtitleProxyHttps", "字幕", "字幕代理 · 协议 HTTPS", TvConfigType.BOOL),
        TvConfigField("subtitleChineseOnly", "字幕", "仅中文字幕", TvConfigType.BOOL),
        TvConfigField("actionExportSubs", "字幕", "导出已匹配字幕（ZIP）", TvConfigType.ACTION,
            hint = "打包下载 番号.语言.srt"),
        TvConfigField("actionImportSubs", "字幕", "导入已匹配字幕（ZIP）", TvConfigType.ACTION,
            hint = "读电视上的 javboss-subtitles.zip"),
        TvConfigField("actionExportIndex", "字幕", "导出字幕索引（JSON）", TvConfigType.ACTION),
        TvConfigField("actionImportIndex", "字幕", "导入字幕索引（JSON）", TvConfigType.ACTION,
            hint = "读电视上的 subtitles-index.json"),
        TvConfigField("actionBatchFill", "字幕", "批量补齐字幕", TvConfigType.ACTION,
            hint = "在电视后台跑，进度看通知栏"),

        // ---------------- 显示与外观 ----------------
        TvConfigField(
            "uiMode", "显示与外观", "界面模式", TvConfigType.ENUM,
            options = listOf("auto" to "自动（按设备）", "tv" to "电视", "tablet" to "平板", "phone" to "手机"),
            hint = "改成手机/平板会离开遥控器界面",
        ),
        TvConfigField("preferDirect", "显示与外观", "优先直连播放", TvConfigType.BOOL),
        TvConfigField("playerSurfaceView", "显示与外观", "播放器渲染（SurfaceView）", TvConfigType.BOOL),

        // ---------------- 安全 ----------------
        TvConfigField("tvPinEnabled", "安全", "电视密码锁", TvConfigType.BOOL),
        TvConfigField("tvPinNew", "安全", "修改电视密码", TvConfigType.TEXT,
            hint = "4–6 位数字；留空=不修改"),

        // ---------------- 更新 ----------------
        TvConfigField("actionCheckUpdate", "更新", "检查更新（App）", TvConfigType.ACTION),
        TvConfigField("updateMirror", "更新", "下载镜像", TvConfigType.TEXT, hint = "留空=GitHub 直连"),
        TvConfigField("actionMirrorSpeed", "更新", "镜像测速", TvConfigType.ACTION),
        TvConfigField("actionOpenRelease", "更新", "打开 Releases 页面", TvConfigType.ACTION),
        TvConfigField("actionExportBackup", "更新", "导出备份（TV）", TvConfigType.ACTION,
            hint = "设置+进度+字幕索引，下载 JSON"),
        TvConfigField("actionImportBackupData", "更新", "导入备份（TV·仅数据）", TvConfigType.ACTION,
            hint = "读电视上的 javboss-backup.json"),
        TvConfigField("actionImportBackupAll", "更新", "导入备份（TV·含设置）", TvConfigType.ACTION),

        // ---------------- 其他 ----------------
        TvConfigField("actionLog", "其他", "诊断日志", TvConfigType.ACTION, hint = "已脱敏，可复制"),
        TvConfigField("actionLogout", "其他", "退出登录", TvConfigType.ACTION, hint = "会清会话，需重新输访问密钥"),
        TvConfigField("appVersion", "其他", "版本", TvConfigType.READONLY),
        TvConfigField(
            "netProxyType", "其他", "网络代理 · 类型", TvConfigType.ENUM,
            options = listOf("http" to "HTTP", "socks" to "SOCKS5"),
        ),
        TvConfigField("netProxyHost", "其他", "网络代理 · 主机", TvConfigType.TEXT, hint = "留空=不用"),
        TvConfigField("netProxyPort", "其他", "网络代理 · 端口", TvConfigType.INT, min = 0, max = 65535),
    )

    fun field(key: String): TvConfigField? = fields.firstOrNull { it.key == key }
}

/** 从当前 UiPrefs 读某项的值（网页展示用）。 */
object TvConfigValues {

    fun read(prefs: UiPrefs, key: String): String = when (key) {
        "subFontScale" -> prefs.subtitleFontScale.toString()
        "subBgAlpha" -> prefs.subtitleBgAlpha.toString()
        "subtitleProxyHost" -> prefs.subtitleProxyHost
        "subtitleProxyPort" -> prefs.subtitleProxyPort.toString()
        "subtitleProxyHttps" -> prefs.subtitleProxyHttps.toString()
        "subtitleChineseOnly" -> prefs.subtitleChineseOnly.toString()
        "uiMode" -> prefs.uiMode
        "preferDirect" -> prefs.preferDirect.toString()
        "playerSurfaceView" -> prefs.playerSurfaceView.toString()
        "tvPinEnabled" -> prefs.tvPinEnabled.toString()
        "tvPinNew" -> ""   // 密码不回显
        "updateMirror" -> prefs.updateMirror
        "netProxyType" -> prefs.netProxyType
        "netProxyHost" -> prefs.netProxyHost
        "netProxyPort" -> prefs.netProxyPort.toString()
        "appVersion" -> com.javboss.android.BuildConfig.VERSION_NAME + "（" + com.javboss.android.BuildConfig.VERSION_CODE + "）"
        else -> ""
    }

    fun toJson(prefs: UiPrefs): String = buildString {
        append('{')
        TvConfigSchema.fields.forEachIndexed { index, f ->
            if (index > 0) append(',')
            append('"').append(f.key).append('"').append(':')
            val raw = read(prefs, f.key)
            when (f.type) {
                TvConfigType.BOOL -> append(if (raw == "true") "true" else "false")
                TvConfigType.INT -> append(raw.ifBlank { "0" })
                else -> append('"').append(escapeJson(raw)).append('"')
            }
        }
        append('}')
    }

    /** 只做最小转义：值都是 URL / 数字 / 短文本，引号和反斜杠一律替换掉最省事。 */
    private fun escapeJson(s: String): String = buildString {
        for (c in s) {
            when {
                c == '"' -> append('/')
                c == '\\' -> append('/')
                c.code < 32 -> append(' ')
                else -> append(c)
            }
        }
    }
}
