package com.javboss.android.data.repo

import com.javboss.android.core.net.ApiClient
import com.javboss.android.core.net.ApiResult
import com.javboss.android.core.net.apiCall
import com.javboss.android.data.model.CleanupOptions
import com.javboss.android.data.model.CleanupPreview
import com.javboss.android.data.model.CleanupResult
import com.javboss.android.data.model.CleanupRunRequest
import com.javboss.android.data.model.ProcessDirectoryRequest
import com.javboss.android.data.model.ServerUpdateStatus
import com.javboss.android.data.remote.JavBossApi
import com.javboss.android.data.settings.SettingsStore

/**
 * 服务器端「目录工具」与「服务器更新」相关接口（上游 2.1.4 / 2.1.5 同步）。
 *
 * 老服务器（< 2.1.4）这些接口会 404，UI 层据此隐藏入口。
 */
class ServerToolsRepository(private val settings: SettingsStore) {

    private fun api(): JavBossApi =
        ApiClient.createApi(settings.currentServerUrlBlocking(), JavBossApi::class.java)

    suspend fun cleanupPreview(dirId: Long, options: CleanupOptions): ApiResult<CleanupPreview> =
        apiCall { api().cleanupPreview(dirId, options) }

    suspend fun cleanupRun(
        dirId: Long,
        rootPath: String,
        files: List<com.javboss.android.data.model.CleanupFile>,
    ): ApiResult<CleanupResult> = apiCall {
        api().cleanupRun(dirId, CleanupRunRequest(rootPath = rootPath, files = files))
    }

    suspend fun processDirectory(dirId: Long, request: ProcessDirectoryRequest): ApiResult<Unit> =
        apiCall { api().processDirectory(dirId, request) }

    suspend fun updateStatus(): ApiResult<ServerUpdateStatus> = apiCall { api().serverUpdateStatus() }

    suspend fun updateCheck(): ApiResult<ServerUpdateStatus> = apiCall { api().serverUpdateCheck() }

    suspend fun updateInstall(): ApiResult<ServerUpdateStatus> = apiCall { api().serverUpdateInstall() }
}
