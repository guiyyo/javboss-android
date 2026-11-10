package com.javboss.android.ui.tv

import android.content.Context
import com.javboss.android.core.net.ApiResult
import com.javboss.android.data.ServerCapabilities
import com.javboss.android.di.AppGraph
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 电视「手机扫码配置」网页用到的服务器/目录工具桥接（上游 2.1.4 / 2.1.5）。
 *
 * 全部转换成 JSON 字符串交给网页；老服务器缺接口时返回 {"err": "..."} 让网页提示升级。
 */

private const val NEED_UPGRADE = "服务端版本过低，请升级到 v2.1.5 后再试"

private fun err(msg: String): String =
    buildJsonObject { put("err", msg) }.toString()

suspend fun lanServerInfoJson(@Suppress("UNUSED_PARAMETER") ctx: Context): String {
    return when (val r = AppGraph.serverTools.updateStatus()) {
        is ApiResult.Success -> buildJsonObject {
            put("current_version", r.data.currentVersion)
            put("latest_version", r.data.latestVersion)
            put("available", r.data.available)
            put("can_install", r.data.canInstall)
            put("disabled_reason", r.data.disabledReason)
            put("phase", r.data.phase)
            put("release_url", r.data.releaseUrl)
            put("notes", r.data.notes.take(600))
            put("server_ok", true)
        }.toString()
        is ApiResult.Failure -> buildJsonObject {
            put("server_ok", false)
            put("err", "读取服务端版本失败（" + r.message + "）")
            put("hint", NEED_UPGRADE)
        }.toString()
    }
}

suspend fun lanServerCheckJson(@Suppress("UNUSED_PARAMETER") ctx: Context): String {
    return when (val r = AppGraph.serverTools.updateCheck()) {
        is ApiResult.Success -> buildJsonObject {
            put("ok", true)
            put("current_version", r.data.currentVersion)
            put("latest_version", r.data.latestVersion)
            put("available", r.data.available)
            put("phase", r.data.phase)
            put("notes", r.data.notes.take(600))
        }.toString()
        is ApiResult.Failure -> err("检查更新失败：" + r.message)
    }
}

suspend fun lanDirsJson(@Suppress("UNUSED_PARAMETER") ctx: Context): String {
    val dirsResult = AppGraph.config.directories()
    if (dirsResult is ApiResult.Failure) return err("读取目录失败：" + dirsResult.message)
    val dirs = (dirsResult as ApiResult.Success).data.filter { !it.isDelete && !it.missing }
    return buildJsonArray {
        dirs.forEach { d ->
            add(
                buildJsonObject {
                    put("id", d.id)
                    put("path", d.path)
                },
            )
        }
    }.toString()
}

suspend fun lanCleanupPreviewJson(dirId: Long, cats: List<String>): String {
    if (dirId <= 0L) return err("缺少目录")
    val opts = com.javboss.android.data.model.CleanupOptions(
        includeSystem = cats.contains("system"),
        includeMisc = cats.contains("misc"),
        includeTorrents = cats.contains("torrents"),
        includeShortcuts = cats.contains("shortcuts"),
        includeAdImages = cats.contains("ads"),
        includeDownloads = cats.contains("downloads"),
    )
    return when (val r = AppGraph.serverTools.cleanupPreview(dirId, opts)) {
        is ApiResult.Success -> buildJsonObject {
            put("ok", true)
            put("root_path", r.data.rootPath)
            put("truncated", r.data.truncated)
            put(
                "files",
                buildJsonArray {
                    r.data.files.take(300).forEach { f ->
                        add(
                            buildJsonObject {
                                put("path", f.path)
                                put("size", f.size)
                                put("reason", f.reason)
                            },
                        )
                    }
                },
            )
            put("total", r.data.files.size)
            put("bytes", r.data.totalBytes)
        }.toString()
        is ApiResult.Failure -> err("扫描失败：" + r.message + "（" + NEED_UPGRADE + "）")
    }
}

suspend fun lanCleanupRunJson(dirId: Long, filesJson: String): String {
    if (dirId <= 0L) return err("缺少目录")
    if (filesJson.isBlank()) return err("没有勾选文件")
    val files = runCatching {
        Json.parseToJsonElement(filesJson).let { el ->
            (el as? kotlinx.serialization.json.JsonArray)?.mapNotNull { item ->
                val obj = item as? JsonObject ?: return@mapNotNull null
                com.javboss.android.data.model.CleanupFile(
                    path = (obj["path"] as? JsonPrimitive)?.content.orEmpty(),
                    size = (obj["size"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
                    modified = (obj["modified"] as? JsonPrimitive)?.content.orEmpty(),
                    reason = (obj["reason"] as? JsonPrimitive)?.content.orEmpty(),
                )
            } ?: emptyList()
        }
    }.getOrElse { emptyList() }
    if (files.isEmpty()) return err("文件列表无效")
    // 需要 root_path：先用一次 preview 拿不到；改为按目录路径取
    val dirs = when (val d = AppGraph.config.directories()) {
        is ApiResult.Success -> d.data
        is ApiResult.Failure -> return err("读取目录失败：" + d.message)
    }
    val root = dirs.firstOrNull { it.id == dirId }?.path ?: return err("目录不存在")
    return when (val r = AppGraph.serverTools.cleanupRun(dirId, root, files)) {
        is ApiResult.Success -> buildJsonObject {
            put("ok", true)
            put("deleted", r.data.deleted.size)
            put("bytes", r.data.deletedBytes)
            put("issues", r.data.issues.size)
        }.toString()
        is ApiResult.Failure -> err("清理失败：" + r.message)
    }
}

suspend fun lanProcessJson(dirId: Long, form: Map<String, String>): String {
    if (dirId <= 0L) return err("缺少目录")
    val req = com.javboss.android.data.model.ProcessDirectoryRequest(
        mode = form["mode"]?.takeIf { it.isNotBlank() } ?: "sidecar",
        layout = form["layout"]?.takeIf { it.isNotBlank() } ?: "prefix",
        overwriteNfo = form["overwrite_nfo"] == "true",
        targetFolder = form["target_folder"].orEmpty().trim(),
        exportFanart = form["export_fanart"] == "true",
    )
    return when (val r = AppGraph.serverTools.processDirectory(dirId, req)) {
        is ApiResult.Success -> buildJsonObject { put("ok", true); put("msg", "已提交，服务端开始处理") }.toString()
        is ApiResult.Failure -> err("提交失败：" + r.message)
    }
}

/** 供网页显示的版本提示（老服务器时给出升级提示）。 */
suspend fun lanCapabilitiesJson(): String {
    ServerCapabilities.refresh()
    val c = ServerCapabilities.caps.value
    return buildJsonObject {
        put("version", c.version)
        put("supports214", c.supports214)
        put("supports215", c.supports215)
        put("hint", c.upgradeHint)
    }.toString()
}


/**
 * 网页里的「动作」类条目：诊断日志 / 导出备份 / 导出字幕索引 / 批量补齐 / 打开发布页 / 检查 App 更新。
 * 返回 JSON：{text} 或 {download:{filename,mime,content}} 或 {url} 或 {msg} / {err}
 */
suspend fun lanActionJson(
    context: android.content.Context,
    name: String,
    params: Map<String, String> = emptyMap(),
): String {
    return try {
        when (name) {
            "actionLog" -> {
                val text = com.javboss.android.core.log.Diagnostics.buildReport(context)
                buildJsonObject {
                    put("ok", true)
                    put("title", "诊断日志（已脱敏）")
                    put("text", text.take(20000))
                }.toString()
            }
            "actionBackup" -> {
                val text = com.javboss.android.di.AppGraph.backup.exportJson()
                buildJsonObject {
                    put("ok", true)
                    put(
                        "download",
                        buildJsonObject {
                            put("filename", "javboss-backup.json")
                            put("mime", "application/json")
                            put("content", text)
                        },
                    )
                }.toString()
            }
            "actionSubtitleIndex" -> {
                val text = com.javboss.android.data.subtitle.SubtitleIndex.exportJson()
                buildJsonObject {
                    put("ok", true)
                    put(
                        "download",
                        buildJsonObject {
                            put("filename", "subtitles-index.json")
                            put("mime", "application/json")
                            put("content", text)
                        },
                    )
                }.toString()
            }
            "actionSaveConnect" -> {
                val server = params["serverUrl"].orEmpty().trim()
                val key = params["accessKey"].orEmpty().trim()
                if (server.isBlank()) return err("服务器地址不能为空")
                com.javboss.android.di.AppGraph.settings.setServerUrl(server)
                if (key.isBlank()) {
                    buildJsonObject { put("ok", true); put("msg", "服务器地址已保存") }.toString()
                } else {
                    when (val r = com.javboss.android.di.AppGraph.auth.login(server, key)) {
                        is ApiResult.Success -> buildJsonObject { put("ok", true); put("msg", "已切换服务器并登录成功") }.toString()
                        is ApiResult.Failure -> err("登录失败：" + r.message)
                    }
                }
            }
            "actionBatchFill" -> {
                val limit = params["fillLimit"]?.toIntOrNull() ?: 0
                val interval = params["fillInterval"]?.toLongOrNull() ?: 2000L
                com.javboss.android.data.subtitle.SubtitleFill.start(context, limit = limit, intervalMs = interval)
                buildJsonObject { put("ok", true); put("msg", "已开始后台补齐（范围=" + (if (limit > 0) limit.toString() + " 部" else "全部") + "）") }.toString()
            }
            "actionOldBatchFill" -> {
                com.javboss.android.data.subtitle.SubtitleFill.start(context, limit = 0, intervalMs = 2000L)
                buildJsonObject { put("ok", true); put("msg", "已开始后台补齐，进度看电视通知栏") }.toString()
            }
            "actionExportSubs" -> {
                val r = com.javboss.android.data.subtitle.SubtitleExporter.exportZip(context)
                val bytes = r.zip.readBytes()
                buildJsonObject {
                    put("ok", true)
                    put(
                        "download",
                        buildJsonObject {
                            put("filename", "javboss-subtitles.zip")
                            put("mime", "application/zip")
                            put("encoding", "base64")
                            put("content", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
                        },
                    )
                    put("msg", "共 " + r.count + " 条")
                }.toString()
            }
            "actionImportSubs" -> {
                val f = java.io.File(
                    java.io.File(context.getExternalFilesDir(null), "subtitles"),
                    "javboss-subtitles.zip",
                )
                if (!f.exists()) return err("电视上没有找到 javboss-subtitles.zip（请先在电视上放好这个文件）")
                val r = com.javboss.android.data.subtitle.SubtitleExporter.importZipDetailed(context, f)
                buildJsonObject {
                    put("ok", true)
                    put("msg", "已导入 " + r.imported + " 条，跳过 " + r.skipped + " 条")
                }.toString()
            }
            "actionExportIndex" -> {
                val text = com.javboss.android.data.subtitle.SubtitleIndex.exportJson()
                buildJsonObject {
                    put("ok", true)
                    put(
                        "download",
                        buildJsonObject {
                            put("filename", "subtitles-index.json")
                            put("mime", "application/json")
                            put("content", text)
                        },
                    )
                }.toString()
            }
            "actionImportIndex" -> {
                val f = java.io.File(
                    java.io.File(context.getExternalFilesDir(null), "subtitles"),
                    "subtitles-index.json",
                )
                if (!f.exists()) return err("电视上没有找到 subtitles-index.json")
                val n = com.javboss.android.data.subtitle.SubtitleIndex.importJson(f.readText())
                buildJsonObject { put("ok", true); put("msg", "已导入字幕索引：" + n + " 条") }.toString()
            }
            "actionExportBackup" -> {
                val text = com.javboss.android.di.AppGraph.backup.exportJson()
                buildJsonObject {
                    put("ok", true)
                    put(
                        "download",
                        buildJsonObject {
                            put("filename", "javboss-backup.json")
                            put("mime", "application/json")
                            put("content", text)
                        },
                    )
                }.toString()
            }
            "actionImportBackupData", "actionImportBackupAll" -> {
                val f = java.io.File(
                    java.io.File(context.getExternalFilesDir(null), "backup"),
                    "javboss-backup.json",
                )
                if (!f.exists()) return err("电视上没有找到 javboss-backup.json")
                val r = com.javboss.android.di.AppGraph.backup.importJson(
                    f.readText(), applySettings = name == "actionImportBackupAll",
                )
                buildJsonObject {
                    put("ok", true)
                    put("msg", r.summary() + if (name == "actionImportBackupAll") "" else "（设置未改动）")
                }.toString()
            }
            "actionMirrorSpeed" -> {
                val apkUrl = "https://github.com/guiyyo/javboss-android/releases/latest"
                val res = com.javboss.android.data.update.UpdateMirrorTester.test("", apkUrl)
                buildJsonObject { put("ok", true); put("msg", "直连测速：" + res.toString().take(200)) }.toString()
            }
            "actionLogout" -> {
                com.javboss.android.di.AppGraph.auth.logoutLocally()
                buildJsonObject { put("ok", true); put("msg", "已退出登录，请在电视上重新输入访问密钥") }.toString()
            }
            "actionCheckUpdate" -> {
                val r = com.javboss.android.data.update.UpdateChecker.check(
                    com.javboss.android.BuildConfig.VERSION_NAME,
                )
                when {
                    r.isSuccess -> {
                        val info = r.getOrThrow()
                        buildJsonObject {
                            put("ok", true)
                            put("msg", if (info.hasUpdate) "发现新版本 v" + info.latestVersion else "已是最新版本")
                        }.toString()
                    }
                    else -> err("检查失败：" + (r.exceptionOrNull()?.message ?: "未知错误"))
                }
            }
            "actionOpenRelease" -> buildJsonObject {
                put("ok", true)
                put("url", com.javboss.android.data.update.UpdateChecker.RELEASES_PAGE)
            }.toString()
            "actionRelease" -> buildJsonObject {
                put("ok", true)
                put("url", com.javboss.android.data.update.UpdateChecker.RELEASES_PAGE)
            }.toString()
            "actionCheckAppUpdate" -> {
                val r = com.javboss.android.data.update.UpdateChecker.check(
                    com.javboss.android.BuildConfig.VERSION_NAME,
                )
                when {
                    r.isSuccess -> {
                        val info = r.getOrThrow()
                        buildJsonObject {
                            put("ok", true)
                            put(
                                "msg",
                                if (info.hasUpdate) "发现新版本 v" + info.latestVersion else "已是最新版本",
                            )
                        }.toString()
                    }
                    else -> err("检查失败：" + (r.exceptionOrNull()?.message ?: "未知错误"))
                }
            }
            else -> err("未知动作：" + name)
        }
    } catch (e: Throwable) {
        "{\"err\":\"" + (e.message ?: "执行失败").replace("\"", "") + "\"}"
    }
}
