package io.github.hyperisland.compose.service

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import io.github.hyperisland.R
import io.github.hyperisland.utils.getAppIcon
import io.github.hyperisland.xposed.islanddispatch.IslandDispatcher
import io.github.hyperisland.xposed.islanddispatch.definition.IslandRequest

internal object TestNotificationService {
    private val progressHandler = Handler(Looper.getMainLooper())
    private var progressRunnable: Runnable? = null

    private fun cancelPendingProgress() {
        progressRunnable?.let(progressHandler::removeCallbacks)
        progressRunnable = null
    }

    fun sendWelcome(context: Context) {
        cancelPendingProgress()
        sendWithReset(
            context,
            IslandRequest(
                title = context.getString(R.string.island_welcome_title),
                content = "HyperIsland",
                icon = context.packageManager.getAppIcon(context.packageName),
                firstFloat = false,
                enableFloat = false,
                highlightColor = "#E040FB",
                showNotification = false,
                islandOuterGlow = true,
            ),
        )
    }

    fun sendDefault(context: Context) {
        cancelPendingProgress()
        val request = IslandRequest(
            title = context.getString(R.string.island_welcome_title),
            content = "HyperIsland",
            icon = context.packageManager.getAppIcon(context.packageName),
            firstFloat = false,
            highlightColor = "#E040FB",
            showNotification = true,
            islandOuterGlow = true,
            outerGlow = true,
        )
        sendWithReset(context, request)
    }

    fun sendCustom(
        context: Context,
        title: String,
        content: String,
        clearPrevious: Boolean,
        enableFloat: Boolean,
        expandFirst: Boolean = false,
    ) {
        cancelPendingProgress()
        IslandDispatcher.sendBroadcast(
            context,
            IslandRequest(
                title = title.ifEmpty { context.getString(R.string.island_welcome_title) },
                content = content.ifEmpty { "HyperIsland" },
                icon = context.packageManager.getAppIcon(context.packageName),
                firstFloat = expandFirst,
                enableFloat = enableFloat,
                clearBeforePost = clearPrevious,
                highlightColor = "#E040FB",
                showNotification = true,
            ),
        )
    }

    /**
     * 进度测试岛：代发管线（IslandRequest）没有进度条字段，真正的进度条渲染
     * 走通知模板的 circularProgress，这里不改 Hook/代发协议。改为同一岛
     * 原地更新百分比（updatable），验证岛的更新路径与文字排版；
     * 百分比是文字，不是进度条组件，界面文案已明说。
     */
    fun sendProgress(context: Context) {
        val appContext = context.applicationContext
        cancelPendingProgress()
        val steps = listOf(0, 25, 50, 75, 100)
        var index = 0
        val runnable = object : Runnable {
            override fun run() {
                if (index >= steps.size) {
                    progressRunnable = null
                    return
                }
                val percent = steps[index++]
                IslandDispatcher.sendBroadcast(
                    appContext,
                    IslandRequest(
                        title = appContext.getString(R.string.diagnostics_test_progress_title),
                        content = "$percent%",
                        icon = appContext.packageManager.getAppIcon(appContext.packageName),
                        firstFloat = percent == 0,
                        enableFloat = true,
                        clearBeforePost = percent == 0,
                        updatable = true,
                        timeoutSecs = 10,
                        highlightColor = "#E040FB",
                        showNotification = true,
                    ),
                )
                if (index < steps.size) {
                    progressHandler.postDelayed(this, PROGRESS_STEP_MILLIS)
                } else {
                    progressRunnable = null
                }
            }
        }
        progressRunnable = runnable
        progressHandler.post(runnable)
    }

    /** 长文本测试岛：验证标题/正文截断、展开态排版与副标题可读性。 */
    fun sendLongText(context: Context) {
        cancelPendingProgress()
        IslandDispatcher.sendBroadcast(
            context,
            IslandRequest(
                title = context.getString(R.string.diagnostics_test_long_text_title),
                content = context.getString(R.string.diagnostics_test_long_text_body),
                icon = context.packageManager.getAppIcon(context.packageName),
                firstFloat = true,
                enableFloat = true,
                clearBeforePost = true,
                timeoutSecs = 10,
                highlightColor = "#E040FB",
                showNotification = true,
            ),
        )
    }

    private const val PROGRESS_STEP_MILLIS = 900L

    private fun sendWithReset(context: Context, request: IslandRequest) {
        val appContext = context.applicationContext
        // 必须先算出这次代发实际落到的通知槽位再取消：可见代发与「仅上岛」的代发槽位不同，
        // 用 request.notifId 会清错槽位（见 IslandDispatcher.resolveNotificationId）。
        val cancelIntent = Intent(IslandDispatcher.ACTION_CANCEL).apply {
            setPackage("com.android.systemui")
            putExtra(IslandDispatcher.EXTRA_NOTIF_ID, IslandDispatcher.resolveNotificationId(request))
        }
        val postAfterCancel = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                IslandDispatcher.sendBroadcast(appContext, request)
            }
        }
        if (Build.VERSION.SDK_INT >= 34) {
            val options = BroadcastOptions.makeBasic()
                .setShareIdentityEnabled(true)
                .toBundle()
            appContext.sendOrderedBroadcast(
                cancelIntent,
                null,
                options,
                postAfterCancel,
                null,
                0,
                null,
                null,
            )
        } else {
            appContext.sendOrderedBroadcast(
                cancelIntent,
                IslandDispatcher.PERM,
                postAfterCancel,
                null,
                0,
                null,
                null,
            )
        }
    }
}
