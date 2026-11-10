package com.javboss.android.data.settings

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey

/**
 * App 本地界面偏好（**只影响 App，不写入服务器 config**）。
 *
 * 加了 @Serializable 是为了 A3 备份：整份设置可直接进 JSON（导入时用默认值补齐新字段）。
 */
@kotlinx.serialization.Serializable
data class UiPrefs(
    val initialTab: String = "jav",
    val javSort: String = "recent",
    val videoSort: String = "recent",
    val titleRows: Int = 2,
    val tagRows: Int = 2,
    val hideTags: Boolean = false,
    val hideIdols: Boolean = false,
    val hideStudio: Boolean = false,
    val hideSeries: Boolean = false,
    val tagSimplified: Boolean = true,
    val idolPreferChinese: Boolean = true,
    val preferDirect: Boolean = true,
    val resumePlayback: Boolean = true,
    val autoUploadScreenshots: Boolean = false,
    /** 播放倍速（本机记忆） */
    val playbackSpeed: Float = 1.0f,
    /** 返回桌面自动进入画中画 */
    val autoPictureInPicture: Boolean = false,
    /** 冷启动 / 设备锁屏后需要指纹解锁 */
    val appLockEnabled: Boolean = false,
    /** 隐私模式：禁止截屏与任务预览（FLAG_SECURE） */
    val privacyMode: Boolean = true,
    /** 界面模式：auto / phone / tablet / tv */
    val uiMode: String = "auto",
    /** 封面样式：landscape 横版（完整显示）/ portrait 竖版（裁切） */
    val coverStyle: String = "",   // ""=跟随网页 jav_card_portrait；landscape/portrait=本机覆盖
    /** TV 每行卡片数：0 = 按屏幕自动，其它为固定列数（默认 3） */
    val tvColumns: Int = 0,   // 0 = 按封面样式给默认（竖版 4 / 横版 3）
    /** TV 密码锁开关 */
    val tvPinEnabled: Boolean = false,
    /** TV 密码（SHA-256 十六进制），空表示未设置 */
    val tvPinHash: String = "",
    /** 已设置密码的位数（用于输满即自动解锁） */
    val tvPinLength: Int = 0,
    /** TV 无操作自动锁屏时间（分钟，0 = 关闭） */
    val tvIdleLockMinutes: Int = 0,
    /** TV 密码错误后锁定到的时间戳（毫秒，0 = 未锁定）；失败次数与锁定时间落盘，重启不清零 */
    val tvPinLockUntil: Long = 0L,
    /** 本地字幕文件夹（SAF tree uri，空 = 未选择） */
    val subtitleFolder: String = "",
    /** 在线字幕源地址（SubtitleCat 镜像可换） */
    val subtitleCatBase: String = "https://subtitlecat.com",
    /** 字幕源反向代理前缀（高级用法：完整前缀或 {url} 模板） */
    val subtitleProxy: String = "",
    /** 字幕源代理主机（只填 IP/域名，App 自动拼 http://host:port/?u={url}） */
    val subtitleProxyHost: String = "",
    /** 字幕源代理端口 */
    val subtitleProxyPort: Int = 8899,
    /** 字幕源代理是否用 https（默认 http，局域网反代一般用 http） */
    val subtitleProxyHttps: Boolean = false,
    /** 网络代理（给字幕/更新等外网请求用）：主机 */
    val netProxyHost: String = "",
    /** 网络代理端口 */
    val netProxyPort: Int = 7890,
    /** 网络代理类型：http / socks */
    val netProxyType: String = "http",
    /** 只显示/只选中文字幕 */
    val subtitleChineseOnly: Boolean = true,
    /** 字幕字号倍数（0.8~1.6） */
    val subtitleFontScale: Float = 1.0f,
    /** 字幕背景不透明度（0~1） */
    val subtitleBgAlpha: Float = 0.45f,
    /** 字幕语言偏好顺序（逗号分隔，靠前优先），默认 简中 > 繁中 > 其它中文 */
    val subtitleLangOrder: String = "zh-Hans,zh-Hant,zh",
    /** 启动时自动检查 GitHub 更新 */
    val autoCheckUpdate: Boolean = true,
    /** 更新下载镜像（空 = GitHub 直连），如 https://ghfast.top/ */
    val updateMirror: String = "",
    /** 上次镜像测速时间（毫秒），用于节流 */
    val updateMirrorLastTest: Long = 0L,
    /** 播放器渲染用 SurfaceView（默认 TextureView：模拟器/部分设备上 SurfaceView 会每秒掉帧） */
    val playerSurfaceView: Boolean = false,
)

val LocalUiPrefs = staticCompositionLocalOf { UiPrefs() }

object UiPrefsKeys {
    val INITIAL_TAB = stringPreferencesKey("ui_initial_tab")
    val JAV_SORT = stringPreferencesKey("ui_jav_sort")
    val VIDEO_SORT = stringPreferencesKey("ui_video_sort")
    val TITLE_ROWS = intPreferencesKey("ui_title_rows")
    val TAG_ROWS = intPreferencesKey("ui_tag_rows")
    val HIDE_TAGS = booleanPreferencesKey("ui_hide_tags")
    val HIDE_IDOLS = booleanPreferencesKey("ui_hide_idols")
    val HIDE_STUDIO = booleanPreferencesKey("ui_hide_studio")
    val HIDE_SERIES = booleanPreferencesKey("ui_hide_series")
    val TAG_SIMPLIFIED = booleanPreferencesKey("ui_tag_simplified")
    val IDOL_PREFER_CHINESE = booleanPreferencesKey("ui_idol_prefer_chinese")
    val PLAYBACK_SPEED = stringPreferencesKey("ui_playback_speed")
    val AUTO_PIP = booleanPreferencesKey("ui_auto_pip")
    val APP_LOCK = booleanPreferencesKey("ui_app_lock")
    val PRIVACY_MODE = booleanPreferencesKey("ui_privacy_mode")
    val UI_MODE = stringPreferencesKey("ui_mode")
    val JAV_QUERY_SNAPSHOT = stringPreferencesKey("ui_jav_query_snapshot")
    val WATCH_HISTORY = stringPreferencesKey("ui_watch_history")
    val COVER_STYLE = stringPreferencesKey("ui_cover_style")
    val TV_COLUMNS = stringPreferencesKey("ui_tv_columns")
    val TV_PIN_ENABLED = booleanPreferencesKey("ui_tv_pin_enabled")
    val TV_PIN_HASH = stringPreferencesKey("ui_tv_pin_hash")
    val TV_PIN_LENGTH = intPreferencesKey("ui_tv_pin_length")
    val TV_IDLE_LOCK_MIN = intPreferencesKey("ui_tv_idle_lock_min")
    val TV_PIN_SALT = stringPreferencesKey("ui_tv_pin_salt")
    val TV_PIN_ITER = intPreferencesKey("ui_tv_pin_iter")
    val TV_PIN_FAIL = intPreferencesKey("ui_tv_pin_fail")
    val TV_PIN_LOCK_UNTIL = androidx.datastore.preferences.core.longPreferencesKey("ui_tv_pin_lock_until")
    val SEARCH_HISTORY = stringPreferencesKey("ui_search_history")
    val SUBTITLE_FOLDER = stringPreferencesKey("ui_subtitle_folder")
    val SUBTITLE_CAT_BASE = stringPreferencesKey("ui_subtitle_cat_base")
    val SUBTITLE_PROXY = stringPreferencesKey("ui_subtitle_proxy")
    val SUBTITLE_PROXY_HOST = stringPreferencesKey("ui_subtitle_proxy_host")
    val SUBTITLE_PROXY_PORT = intPreferencesKey("ui_subtitle_proxy_port")
    val SUBTITLE_PROXY_HTTPS = booleanPreferencesKey("ui_subtitle_proxy_https")
    val NET_PROXY_HOST = stringPreferencesKey("ui_net_proxy_host")
    val NET_PROXY_PORT = intPreferencesKey("ui_net_proxy_port")
    val NET_PROXY_TYPE = stringPreferencesKey("ui_net_proxy_type")
    val SUBTITLE_LANG_ORDER = stringPreferencesKey("ui_subtitle_lang_order")
    val SUBTITLE_CHINESE_ONLY = booleanPreferencesKey("ui_subtitle_chinese_only")
    val SUBTITLE_FONT_SCALE = androidx.datastore.preferences.core.floatPreferencesKey("ui_subtitle_font_scale")
    val SUBTITLE_BG_ALPHA = androidx.datastore.preferences.core.floatPreferencesKey("ui_subtitle_bg_alpha")
    val AUTO_CHECK_UPDATE = booleanPreferencesKey("ui_auto_check_update")
    val UPDATE_SKIPPED_VERSION = stringPreferencesKey("ui_update_skipped_version")
    val UPDATE_MIRROR = stringPreferencesKey("ui_update_mirror")
    val UPDATE_MIRROR_LAST_TEST = androidx.datastore.preferences.core.longPreferencesKey("ui_update_mirror_last_test")
    val PLAYER_SURFACE_VIEW = booleanPreferencesKey("ui_player_surface_view")
}
