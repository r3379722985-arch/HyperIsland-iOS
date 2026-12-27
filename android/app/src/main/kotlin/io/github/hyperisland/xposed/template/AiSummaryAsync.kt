package io.github.hyperisland.xposed.template

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * AI 摘要异步协调：原通知先放行，摘要回来再更新。
 *
 * - 同 key 新任务取消旧任务，旧结果即使晚到也会被代次校验丢弃，不串话；
 * - 超时（默认 5 秒）后取消任务，结果不再回调，原通知保持不变；
 * - 任务失败/返回 null 不回调，调用方无需做任何回退处理（通知已经放行）。
 */
internal class AiSummaryCoordinator<T>(
    private val executor: ExecutorService,
    private val scheduler: ScheduledExecutorService,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    private class Entry(
        val generation: Long,
        @Volatile var future: Future<*>? = null,
        @Volatile var timeoutFuture: Future<*>? = null,
    )

    private val entries = ConcurrentHashMap<String, Entry>()
    private val generations = AtomicLong(0)

    fun submit(key: String, task: () -> T?, onResult: (T) -> Unit) {
        val entry = Entry(generations.incrementAndGet())
        entries.put(key, entry)?.let { previous ->
            previous.timeoutFuture?.cancel(false)
            previous.future?.cancel(true)
        }
        val future = try {
            executor.submit {
                val result = runCatching(task).getOrNull()
                // 只有仍是该 key 的最新任务、且没被超时摘除时才回调。
                if (result != null && entries.remove(key, entry)) {
                    entry.timeoutFuture?.cancel(false)
                    runCatching { onResult(result) }
                }
            }
        } catch (_: RejectedExecutionException) {
            entries.remove(key, entry)
            return
        }
        entry.future = future
        // 任务可能在 future 赋值前就已完成并摘除 entry，此时不用再挂超时。
        if (entries[key] !== entry) return
        entry.timeoutFuture = try {
            scheduler.schedule(
                {
                    if (entries.remove(key, entry)) {
                        future.cancel(true)
                    }
                },
                timeoutMs,
                TimeUnit.MILLISECONDS,
            )
        } catch (_: RejectedExecutionException) {
            null
        }
    }

    /** 取消某 key 的在途任务（如通知已被移除时可选调用）。 */
    fun cancel(key: String) {
        entries.remove(key)?.let { entry ->
            entry.timeoutFuture?.cancel(false)
            entry.future?.cancel(true)
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 5_000L

        /** 生产环境实例：有界线程池，队列满时直接丢弃摘要（原通知不受影响）。 */
        fun <T> create(timeoutMs: Long = DEFAULT_TIMEOUT_MS): AiSummaryCoordinator<T> {
            val executor = java.util.concurrent.ThreadPoolExecutor(
                2,
                2,
                0L,
                TimeUnit.MILLISECONDS,
                java.util.concurrent.ArrayBlockingQueue(16),
                { runnable ->
                    Thread(runnable, "HyperIsland-AI-summary").apply { isDaemon = true }
                },
                java.util.concurrent.ThreadPoolExecutor.AbortPolicy(),
            )
            val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "HyperIsland-AI-summary-timeout").apply { isDaemon = true }
            }
            return AiSummaryCoordinator(executor, scheduler, timeoutMs)
        }
    }
}

internal data class AiNotificationRenderFlags(
    val showNotification: Boolean,
    val setFocusProxy: Boolean,
    val preserveStatusBarSmallIcon: Boolean,
    val updatable: Boolean,
    val firstFloat: Boolean,
    val enableFloat: Boolean,
)

/**
 * 计算 AI 通知渲染标志：异步摘要回填（[isUpdate]=true）强制关闭浮窗展开、关闭代理通知卡片
 * 并开启 updatable，确保在 IslandDispatcher 的 notificationExtras 路径下只静默更新岛文本，
 * 不会再弹出第二张焦点通知卡片或重新展开岛。
 */
internal fun resolveAiNotificationRenderFlags(
    focusNotif: String,
    showNotificationPref: String,
    statusBarIconMode: String,
    firstFloatPref: String,
    enableFloatPref: String,
    isOngoing: Boolean,
    isUpdate: Boolean,
): AiNotificationRenderFlags {
    val showNotification = !isUpdate && focusNotif != "off" && showNotificationPref != "off"
    return AiNotificationRenderFlags(
        showNotification = showNotification,
        setFocusProxy = showNotification,
        preserveStatusBarSmallIcon = showNotification && statusBarIconMode == "on",
        updatable = isUpdate || isOngoing,
        firstFloat = !isUpdate && firstFloatPref == "on",
        enableFloat = !isUpdate && enableFloatPref == "on",
    )
}
