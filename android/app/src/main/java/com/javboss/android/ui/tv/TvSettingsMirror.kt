package com.javboss.android.ui.tv

import com.javboss.android.data.subtitle.SubtitleFill
import com.javboss.android.data.settings.UiPrefs
import com.javboss.android.di.AppGraph
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 把**电视设置页**逐行镜像成 JSON 交给网页渲染。
 *
 * 行类型：
 *  - toggle   点一下切开关（和电视一样）
 *  - cycle    点一下循环取值（如字号/背景）
 *  - submenu  电视上点开是弹窗的，网页也弹层（字幕代理 / 界面模式 / 下载镜像 / 批量补齐 / 设密码 / 服务器地址 / 诊断日志）
 *  - action   动作（导出/导入/检查更新/测速/Releases/退出登录）
 *  - readonly 只读（版本）
 *
 * 顺序与分组**必须与 TvSettingsScreen 完全一致**。
 */
object TvSettingsMirror {

    private fun row(
        key: String,
        label: String,
        value: String,
        kind: String,
        hint: String = "",
        submenu: kotlinx.serialization.json.JsonArray? = null,
        action: Boolean = false,
        cycle: List<String> = emptyList(),
        raw: String = "",
    ) = buildJsonObject {
        put("key", key)
        put("label", label)
        put("value", value)
        put("kind", kind)
        if (hint.isNotBlank()) put("hint", hint)
        if (submenu != null) put("sub", submenu)
        if (action) put("isAction", true)
        if (raw.isNotBlank()) put("raw", raw)
        if (cycle.isNotEmpty()) {
            put(
                "cycle",
                buildJsonArray { cycle.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } },
            )
        }
    }

    private fun field(
        key: String,
        label: String,
        type: String,
        value: String,
        hint: String = "",
        options: List<Pair<String, String>> = emptyList(),
    ) = buildJsonObject {
        put("key", key)
        put("label", label)
        put("type", type)   // bool / text / int / enum
        put("value", value)
        if (hint.isNotBlank()) put("hint", hint)
        if (options.isNotEmpty()) {
            put(
                "options",
                buildJsonArray {
                    options.forEach { o ->
                        add(buildJsonObject { put("v", o.first); put("n", o.second) })
                    }
                },
            )
        }
    }

    suspend fun json(prefs: UiPrefs): String {
        val fill = SubtitleFill.state.value
        val proxy = buildString {
            val rev = prefs.subtitleProxyHost
            val net = prefs.netProxyHost
            if (rev.isBlank() && net.isBlank()) append("未设置（直连）")
            if (rev.isNotBlank()) {
                append(if (prefs.subtitleProxyHttps) "https" else "http")
                append("://").append(rev).append(":").append(prefs.subtitleProxyPort)
            }
            if (net.isNotBlank()) {
                if (isNotEmpty()) append(" · ")
                append(prefs.netProxyType.uppercase()).append("://").append(net).append(":").append(prefs.netProxyPort)
            }
        }
        val fontLabel = when {
            prefs.subtitleFontScale < 0.95f -> "小（0.85×）"
            prefs.subtitleFontScale < 1.15f -> "标准（1.0×）"
            prefs.subtitleFontScale < 1.4f -> "大（1.25×）"
            else -> "特大（1.5×）"
        }
        val bgLabel = when {
            prefs.subtitleBgAlpha < 0.1f -> "无背景"
            prefs.subtitleBgAlpha < 0.4f -> "淡（30%）"
            prefs.subtitleBgAlpha < 0.6f -> "中（45%）"
            else -> "浓（70%）"
        }
        val fillLabel = when {
            fill.running -> "补齐中 " + fill.done + "/" + fill.total
            fill.total > 0 -> "上次：成功 " + fill.filled + " · 无匹配 " + fill.noMatch
            else -> "点开后可选择范围并开始"
        }

        return buildJsonObject {
            put(
                "groups",
                buildJsonArray {
                    // ---------------- 连接 ----------------
                    add(
                        buildJsonObject {
                            put("name", "连接")
                            put(
                                "rows",
                                buildJsonArray {
                                    add(
                                        row(
                                            "serverConnect", "服务器地址 / 访问密钥",
                                            AppGraph.settings.currentServerUrlCached().orEmpty(),
                                            "submenu", hint = "点开可改地址并用访问密钥重新登录",
                                            submenu = buildJsonArray {
                                                add(field("serverUrl", "服务器地址", "text", AppGraph.settings.currentServerUrlCached().orEmpty(), "http://192.168.1.1:8655"))
                                                add(field("accessKey", "访问密钥", "text", "", "改服务器时填；留空=只保存地址"))
                                            },
                                        ),
                                    )
                                },
                            )
                        },
                    )
                    // ---------------- 字幕 ----------------
                    add(
                        buildJsonObject {
                            put("name", "字幕")
                            put(
                                "rows",
                                buildJsonArray {
                                    add(
                                        row(
                                            "subFontScale", "字幕样式 · 字号", fontLabel, "cycle",
                                            cycle = listOf("0.85", "1.0", "1.25", "1.5"),
                                            raw = prefs.subtitleFontScale.toString(),
                                        ),
                                    )
                                    add(
                                        row(
                                            "subBgAlpha", "字幕样式 · 背景", bgLabel, "cycle",
                                            cycle = listOf("0.0", "0.3", "0.45", "0.7"),
                                            raw = prefs.subtitleBgAlpha.toString(),
                                        ),
                                    )
                                    add(
                                        row(
                                            "subtitleProxy", "字幕代理", proxy, "submenu",
                                            submenu = buildJsonArray {
                                                add(field("netProxyHost", "网络代理 · 主机", "text", prefs.netProxyHost, "留空=不用"))
                                                add(field("netProxyPort", "网络代理 · 端口", "int", prefs.netProxyPort.toString()))
                                                add(field("netProxyType", "网络代理 · 类型", "enum", prefs.netProxyType, "", options = listOf("http" to "HTTP", "socks" to "SOCKS5")))
                                                add(field("subtitleProxyHost", "字幕源反代 · 主机", "text", prefs.subtitleProxyHost, "留空=不用"))
                                                add(field("subtitleProxyPort", "字幕源反代 · 端口", "int", prefs.subtitleProxyPort.toString()))
                                                add(field("subtitleProxyHttps", "字幕源反代 · 协议 HTTPS", "bool", prefs.subtitleProxyHttps.toString()))
                                            },
                                        ),
                                    )
                                    add(row("actionExportSubs", "导出已匹配字幕（TV）", "打包 ZIP 到 Android/data/…/files/subtitles/", "action"))
                                    add(row("actionImportSubs", "导入已匹配字幕（TV）", "从同目录的 javboss-subtitles.zip 恢复", "action"))
                                    add(row("actionExportIndex", "导出字幕索引（TV）", "写到 Android/data/…/subtitles/index-export.json", "action"))
                                    add(row("actionImportIndex", "导入字幕索引（TV）", "从同一路径的 index-export.json 导入", "action"))
                                    add(
                                        row(
                                            "actionBatchFill", "批量补齐字幕", fillLabel, "submenu",
                                            submenu = buildJsonArray {
                                                add(field("fillLimit", "处理范围（0=全部）", "int", "0", "例如 20 = 只补前 20 部"))
                                                add(field("fillInterval", "请求间隔（毫秒）", "int", "2000", "1000–15000"))
                                            },
                                        ),
                                    )
                                    add(row("subtitleChineseOnly", "仅中文字幕", if (prefs.subtitleChineseOnly) "开" else "关", "toggle", raw = prefs.subtitleChineseOnly.toString()))
                                },
                            )
                        },
                    )
                    // ---------------- 显示与外观 ----------------
                    add(
                        buildJsonObject {
                            put("name", "显示与外观")
                            put(
                                "rows",
                                buildJsonArray {
                                    add(
                                        row(
                                            "uiMode",
                                            "界面模式",
                                            when (prefs.uiMode) {
                                                "tv" -> "电视"; "tablet" -> "平板"; "phone" -> "手机"
                                                else -> "自动（按设备）"
                                            },
                                            "submenu",
                                            submenu = buildJsonArray {
                                                add(field("uiMode", "界面模式", "enum", prefs.uiMode, "", options = listOf("auto" to "自动（按设备）", "tv" to "电视", "tablet" to "平板", "phone" to "手机")))
                                            },
                                        ),
                                    )
                                    add(
                                        row(
                                            "preferDirect", "优先直连播放",
                                            if (prefs.preferDirect) "开：先试原文件直连，失败自动切 HLS"
                                            else "关：走 HLS 转码，失败自动切直连",
                                            "toggle", raw = prefs.preferDirect.toString(),
                                        ),
                                    )
                                    add(
                                        row(
                                            "playerSurfaceView", "播放器渲染",
                                            if (prefs.playerSurfaceView) "SurfaceView" else "TextureView（默认）",
                                            "toggle", raw = prefs.playerSurfaceView.toString(),
                                        ),
                                    )
                                },
                            )
                        },
                    )
                    // ---------------- 安全 ----------------
                    add(
                        buildJsonObject {
                            put("name", "安全")
                            put(
                                "rows",
                                buildJsonArray {
                                    add(
                                        row(
                                            "tvPinEnabled", "电视密码锁",
                                            if (prefs.tvPinEnabled) "已开启" else "未开启",
                                            "submenu", hint = "开启需设置 4–6 位数字密码；关闭会清掉密码",
                                            submenu = buildJsonArray {
                                                add(field("tvPinNew", "新密码（4–6 位数字）", "text", "", "留空=只关闭锁"))
                                            },
                                        ),
                                    )
                                    if (prefs.tvPinEnabled) {
                                        add(
                                            row(
                                                "tvPinChange", "修改电视密码", "建议换一个只有你知道的",
                                                "submenu",
                                                submenu = buildJsonArray {
                                                    add(field("tvPinNew", "新密码（4–6 位数字）", "text", ""))
                                                },
                                            ),
                                        )
                                    }
                                },
                            )
                        },
                    )
                    // ---------------- 更新 ----------------
                    add(
                        buildJsonObject {
                            put("name", "更新")
                            put(
                                "rows",
                                buildJsonArray {
                                    add(
                                        row(
                                            "actionCheckUpdate", "检查更新",
                                            "当前 v" + com.javboss.android.BuildConfig.VERSION_NAME, "action",
                                        ),
                                    )
                                    add(
                                        row(
                                            "updateMirror", "下载镜像",
                                            com.javboss.android.data.update.UpdateMirror.label(prefs.updateMirror),
                                            "submenu",
                                            submenu = buildJsonArray {
                                                add(
                                                    buildJsonObject {
                                                        put("key", "mirrorPresets")
                                                        put("label", "预设镜像（点一个即选中）")
                                                        put("type", "presets")
                                                        put("value", prefs.updateMirror)
                                                        put(
                                                            "options",
                                                            buildJsonArray {
                                                                add(buildJsonObject { put("v", ""); put("n", "GitHub 直连") })
                                                                com.javboss.android.data.update.UpdateMirror.PRESETS.forEach { pair ->
                                                                    add(buildJsonObject { put("v", pair.first); put("n", pair.second) })
                                                                }
                                                            },
                                                        )
                                                    },
                                                )
                                                add(field("updateMirror", "自定义前缀（留空=直连）", "text", prefs.updateMirror, "https://ghfast.top/"))
                                            },
                                        ),
                                    )
                                    add(row("actionOpenRelease", "打开 Releases 页面", "浏览器打开 GitHub Releases", "action"))
                                    add(row("actionExportBackup", "导出备份（TV）", "设置+进度+字幕索引 → javboss-backup.json", "action"))
                                    add(row("actionImportBackupData", "导入备份（TV·仅数据）", "设置按备份覆盖；只读数据部分", "action"))
                                    add(row("actionImportBackupAll", "导入备份（TV·含设置）", "设置也会被覆盖", "action"))
                                },
                            )
                        },
                    )
                    // ---------------- 其他 ----------------
                    add(
                        buildJsonObject {
                            put("name", "其他")
                            put(
                                "rows",
                                buildJsonArray {
                                    add(
                                        row(
                                            "actionLog", "诊断日志", "查看已脱敏日志（可在网页复制）", "submenu",
                                            submenu = buildJsonArray {
                                                add(field("logView", "日志内容", "log", ""))
                                            },
                                        ),
                                    )
                                    add(row("actionLogout", "退出登录", "清会话，需要重新输入访问密钥", "action"))
                                    add(
                                        row(
                                            "appVersion", "版本",
                                            com.javboss.android.BuildConfig.VERSION_NAME + "（" + com.javboss.android.BuildConfig.VERSION_CODE + "）",
                                            "readonly",
                                        ),
                                    )
                                },
                            )
                        },
                    )
                },
            )
        }.toString()
    }
}
