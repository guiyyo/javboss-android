package com.javboss.android.core.task

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.javboss.android.core.log.AppLog

/**
 * 后台任务的前台服务（缺字幕补齐 / 升级机翻等）。
 *
 * 历史坑：
 *  - v0.36.0 用前台服务但没在超时前 startForeground，Android 16 抛
 *    ForegroundServiceDidNotStartInTimeException 直接杀进程 → 回退成「普通通知」；
 *  - 于是 v0.36.1–0.37.0 只发普通通知：**通知栏没有进度、点不进应用，锁屏/切后台会被系统冻结**
 *    （真机反馈：挂后台进度不动，切前台才更新）。
 *
 * 本版修正：
 *  1. 真正的前台服务，onStartCommand 第一行就 startForeground（不再超时崩）；
 *  2. 通知带进度条（已处理 / 总数）+ 当前番号，随任务更新；
 *  3. 通知可点击回到应用（手机进 MainActivity，电视进 TvMainActivity），并带「停止」按钮；
 *  4. 任务运行期间持有 PARTIAL_WAKE_LOCK + Wi-Fi Lock，避免锁屏后 CPU/网络被挂起。
 */
class TaskForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_REQUEST) {
            // 通知栏「停止」按钮：通知任务侧取消，然后收掉自身
            runCatching { onStopRequested?.invoke() }
            runCatching { stopSelf() }
            return START_NOT_STICKY
        }
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "JavBoss 后台任务"
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: ""
        val max = intent?.getIntExtra(EXTRA_MAX, 0) ?: 0
        val cur = intent?.getIntExtra(EXTRA_CUR, 0) ?: 0
        // 必须先 startForeground，再做任何可能耗时/失败的事
        runCatching { startForeground(NOTIFICATION_ID, buildNotification(title, text, max, cur)) }
            .onFailure { AppLog.w("JavBossTask", "startForeground failed: " + it.message) }
        acquireLocks()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseLocks()
        if (instance === this) instance = null
        if (!keepNotificationOnDestroy) {
            runCatching { NotificationManagerCompat.from(applicationContext).cancel(NOTIFICATION_ID) }
        }
        super.onDestroy()
    }

    /** 任务正常结束时保留一条"结果通知"，这里标记后 onDestroy 就不取消它 */
    private var keepNotificationOnDestroy = false

    /** 收尾：把通知改成"已完成"样式（可划掉、点了回 App），并结束前台服务 */
    fun finishNotification(title: String, text: String) {
        keepNotificationOnDestroy = true
        runCatching {
            NotificationManagerCompat.from(applicationContext)
                .notify(NOTIFICATION_ID, buildResultNotification(title, text))
        }
        runCatching { stopForeground(STOP_FOREGROUND_DETACH) }
        runCatching { stopSelf() }
    }

    private fun buildResultNotification(title: String, text: String): Notification {
        ensureChannel(this)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setOngoing(false)          // 可以划掉
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(contentIntent(this))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .build()
    }

    /** 前台服务里更新通知（同一实例，不需要再 startService，绕开后台启动限制）。 */
    fun updateNotification(title: String, text: String, max: Int, cur: Int) {
        runCatching {
            NotificationManagerCompat.from(applicationContext)
                .notify(NOTIFICATION_ID, buildNotification(title, text, max, cur))
        }.onFailure { AppLog.w("JavBossTask", "notify failed: " + it.message) }
    }

    private fun buildNotification(title: String, text: String, max: Int, cur: Int): Notification {
        ensureChannel(this)
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(contentIntent(this))
            .setShowWhen(false)

        if (max > 0) {
            val safeCur = cur.coerceIn(0, max)
            builder.setProgress(max, safeCur, false)
            builder.setSubText(safeCur.toString() + " / " + max)
            builder.setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    text + "（" + (safeCur * 100 / max) + "%）",
                ),
            )
        } else {
            builder.setProgress(0, 0, true)
        }
        stopIntent(this)?.let {
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", it)
        }
        return builder.build()
    }

    private fun contentIntent(ctx: Context): PendingIntent {
        val pkg = ctx.packageName
        val leanback = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        val target = if (leanback) pkg + ".TvMainActivity" else pkg + ".MainActivity"
        val intent = Intent().apply {
            setClassName(pkg, target)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        return PendingIntent.getActivity(ctx, 0x4A42, intent, flags)
    }

    private fun stopIntent(ctx: Context): PendingIntent? {
        val intent = Intent(ctx, TaskForegroundService::class.java).setAction(ACTION_STOP_REQUEST)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        return runCatching { PendingIntent.getService(ctx, 0x4A43, intent, flags) }.getOrNull()
    }

    private fun acquireLocks() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = runCatching {
                pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "JavBoss:task")?.apply {
                    setReferenceCounted(false)
                    acquire(60 * 60 * 1000L)
                }
            }.getOrNull()
        }
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wifiLock = runCatching {
                @Suppress("DEPRECATION")
                wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "JavBoss:task")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()
        }
    }

    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wifiLock = null
    }

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(CHANNEL_ID, "后台任务", NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
    }

    companion object {
        private const val CHANNEL_ID = "javboss_tasks"
        private const val NOTIFICATION_ID = 0x4A42
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_TEXT = "text"
        private const val EXTRA_MAX = "max"
        private const val EXTRA_CUR = "cur"
        private const val ACTION_START = "com.javboss.android.TASK_START"
        private const val ACTION_STOP_REQUEST = "com.javboss.android.TASK_STOP_REQUEST"

        private var instance: TaskForegroundService? = null

        /** 任务侧的「停止」回调（由 SubtitleFill 注册，通知按钮触发）。 */
        var onStopRequested: (() -> Unit)? = null

        private fun intent(ctx: Context, title: String, text: String, max: Int, cur: Int): Intent =
            Intent(ctx, TaskForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_TEXT, text)
                putExtra(EXTRA_MAX, max)
                putExtra(EXTRA_CUR, cur)
            }

        fun start(context: Context, title: String, text: String) {
            runCatching {
                ContextCompat.startForegroundService(context, intent(context, title, text, 0, 0))
            }.onFailure { AppLog.w("JavBossTask", "start failed: " + it.message) }
        }

        fun update(context: Context, title: String, text: String) {
            val svc = instance
            if (svc != null) svc.updateNotification(title, text, 0, 0) else start(context, title, text)
        }

        /** 带进度条的更新：max=总数，cur=已完成。 */
        fun updateProgress(context: Context, title: String, text: String, max: Int, cur: Int) {
            val svc = instance
            if (svc != null) {
                svc.updateNotification(title, text, max, cur)
            } else {
                runCatching {
                    ContextCompat.startForegroundService(context, intent(context, title, text, max, cur))
                }.onFailure { AppLog.w("JavBossTask", "start(progress) failed: " + it.message) }
            }
        }

        /** 任务完成：留一条结果通知（不自动消失，用户点了回 App、也可自行划掉） */
        fun finish(context: Context, title: String, text: String) {
            val svc = instance
            if (svc != null) {
                svc.finishNotification(title, text)
            } else {
                // 服务已经没了：直接发一条普通通知
                runCatching {
                    val ctx = context.applicationContext
                    val nm = NotificationManagerCompat.from(ctx)
                    if (nm.areNotificationsEnabled()) {
                        nm.notify(NOTIFICATION_ID, buildResultNotificationStatic(ctx, title, text))
                    }
                }
            }
            onStopRequested = null
        }

        private fun buildResultNotificationStatic(
            ctx: Context,
            title: String,
            text: String,
        ): Notification {
            val ch = NotificationChannel(CHANNEL_ID, "后台任务", NotificationManager.IMPORTANCE_DEFAULT)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                        .createNotificationChannel(ch)
                }
            }
            val intent = Intent().apply {
                setClassName(ctx.packageName, if (ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) ctx.packageName + ".TvMainActivity" else ctx.packageName + ".MainActivity")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
            val pi = PendingIntent.getActivity(ctx, 0x4A42, intent, flags)
            return NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setOngoing(false)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .build()
        }

        fun stop(context: Context) {
            onStopRequested = null
            runCatching { instance?.stopSelf() }
            runCatching { NotificationManagerCompat.from(context.applicationContext).cancel(NOTIFICATION_ID) }
        }
    }
}
