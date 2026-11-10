package com.javboss.android.core.lan

import android.content.Context
import com.javboss.android.core.log.AppLog

/** 把 assets/lan-config.html 注入 token 与字段表后返回给浏览器。 */
object LanConfigPage {

    fun build(context: Context, token: String): String {
        val template = runCatching {
            context.assets.open("lan-config.html").bufferedReader().use { it.readText() }
        }.getOrElse {
            AppLog.w("LanConfig", "read page asset failed: " + it.message)
            "<html><body>页面资源缺失</body></html>"
        }
        return template
            .replace("__TOKEN__", token)
            .replace("__SCHEMA__", schemaJson())
    }

    /** 字段表转成 JS 数组字面量。 */
    private fun schemaJson(): String = buildString {
        append('[')
        TvConfigSchema.fields.forEachIndexed { index, f ->
            if (index > 0) append(',')
            append("{\"k\":\"").append(f.key).append('\"')
            append(",\"g\":\"").append(f.group).append('\"')
            append(",\"l\":\"").append(f.label).append('\"')
            append(",\"t\":\"").append(f.type.name).append('\"')
            if (f.options.isNotEmpty()) {
                append(",\"o\":[")
                f.options.forEachIndexed { j, o ->
                    if (j > 0) append(',')
                    append("{\"v\":\"").append(o.first).append("\",\"n\":\"").append(o.second).append("\"}")
                }
                append(']')
            }
            if (f.type == TvConfigType.INT) {
                append(",\"min\":").append(f.min).append(",\"max\":").append(f.max)
            }
            if (f.hint.isNotBlank()) append(",\"h\":\"").append(f.hint).append('\"')
            append('}')
        }
        append(']')
    }
}
