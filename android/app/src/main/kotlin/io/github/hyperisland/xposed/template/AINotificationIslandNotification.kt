package io.github.hyperisland.xposed.templates

import android.content.Context
import android.graphics.drawable.Icon
import android.os.Bundle
import io.github.d4viddf.hyperisland_kit.HyperAction
import io.github.d4viddf.hyperisland_kit.HyperIslandNotification
import io.github.d4viddf.hyperisland_kit.HyperPicture
import io.github.d4viddf.hyperisland_kit.models.ImageTextInfoLeft
import io.github.d4viddf.hyperisland_kit.models.ImageTextInfoRight
import io.github.d4viddf.hyperisland_kit.models.PicInfo
import io.github.d4viddf.hyperisland_kit.models.TextInfo
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.islanddispatch.IslandDispatcher
import io.github.hyperisland.xposed.log
import io.github.hyperisland.xposed.logError
import io.github.hyperisland.xposed.logWarn
import io.github.hyperisland.xposed.islanddispatch.IslandRequest
import io.github.hyperisland.xposed.islanddispatch.definition.IslandDispatchContract
import io.github.hyperisland.xposed.template.core.contracts.IslandTemplate
import io.github.hyperisland.xposed.template.core.contracts.TemplatePlaceholder
import io.github.hyperisland.xposed.template.core.customization.FocusCustomizationEngine
import io.github.hyperisland.xposed.template.core.models.NotifData
import io.github.hyperisland.xposed.template.core.models.IslandViewModel
import io.github.hyperisland.xposed.utils.toRounded
import io.github.hyperisland.xposed.hook.FocusNotifStatusBarIconHook
import io.github.hyperisland.xposed.renderer.RendererContext
import io.github.hyperisland.xposed.renderer.resolveRenderer
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * AI 增强版通知超级岛。
 * 将通知信息发送给 AI，由 AI 生成大岛左右文本。
 *
 * 异步化：[inject] 先用原标题/正文渲染并放行通知，不等 AI；
 * 摘要在 5 秒内回来再经代发通道更新岛文本。超时/失败/被同 key 新通知取消时
 * 原通知保持不变，不延迟、不丢失。AI 调用与渲染分离。
 */
object AINotificationIslandNotification : IslandTemplate {

    private const val TAG = "HyperIsland[AINotifIsland]"
    const val TEMPLATE_ID = "ai_notification_island"

    override val id = TEMPLATE_ID
    override val focusExpressionPlaceholders: List<TemplatePlaceholder> = listOf(
        TemplatePlaceholder("ai_left"),
        TemplatePlaceholder("ai_right"),
    )
    override val islandExpressionPlaceholders: List<TemplatePlaceholder> = focusExpressionPlaceholders
    override val defaultFocusTitleExpr: String = "${'$'}{title}"
    override val defaultFocusContentExpr: String = "${'$'}{subtitle_or_title}"
    override val defaultIslandLeftExpr: String = "${'$'}{title}"
    override val defaultIslandRightExpr: String = "${'$'}{subtitle_or_title}"
    private val summaryCoordinator =
        io.github.hyperisland.xposed.template.AiSummaryCoordinator.create<AiIslandText>()

    override fun inject(context: Context, extras: Bundle, data: NotifData) {
        // 先放行：用原标题/正文立即渲染，绝不在通知管线里同步等 AI。
        val leftText = data.title
        val rightText = data.subtitle.ifEmpty { data.title }

        if (data.focusNotif == "off") {
            if (injectViaDispatcher(context, data, leftText, rightText) && data.islandEnabled) {
                extras.putBoolean(
                    IslandDispatchContract.EXTRA_SUPPRESS_SOURCE_HEADS_UP,
                    true,
                )
            }
        } else {
            try {
                val ctx = process(context, data, leftText, rightText)
                resolveRenderer(data.renderer).render(context, extras, ctx)
            } catch (e: Exception) {
                logError("$TAG: injection error: ${e.message}")
            }
        }

        // 再异步要摘要：同 key 新通知会取消旧任务；5 秒超时/失败不回调，
        // 上面已放行的原通知不受任何影响。
        val aiConfig = loadAiConfig(context)
        val contentLength = data.title.length + data.subtitle.length
        val shouldTrigger = aiConfig.triggerCharCount == 0 || contentLength >= aiConfig.triggerCharCount
        if (!aiConfig.enabled || aiConfig.url.isEmpty() || !shouldTrigger) return

        val appContext = context.applicationContext ?: context
        val submittedAt = android.os.SystemClock.elapsedRealtime()
        summaryCoordinator.submit(summaryKey(data), { callAiApi(aiConfig, data) }) { aiText ->
            // 岛已经按超时消失时不要把摘要更新变成一次复活弹出（持续通知除外）。
            val elapsedMs = android.os.SystemClock.elapsedRealtime() - submittedAt
            if (!data.isOngoing && data.islandTimeout > 0 &&
                elapsedMs >= data.islandTimeout * 1000L
            ) {
                log { "$TAG: AI text arrived after island timeout, skipped" }
                return@submit
            }
            log { "$TAG: AI text — left=${aiText.left} | right=${aiText.right}" }
            // 焦点通知本体已经放行且内容就是原标题/正文，只需更新岛左右文本；
            // 代发通道与 focusNotif=off 共用同一个岛载体槽位，原地更新。
            injectViaDispatcher(appContext, data, aiText.left, aiText.right, isUpdate = true)
        }
    }

    /** 同一条通知的更新共用一个 key，旧摘要任务会被新任务取消。 */
    private fun summaryKey(data: NotifData): String =
        data.notificationKey ?: "${data.pkg}/${data.channelId}/${data.notifId}"

    // ── AI 配置 ────────────────────────────────────────────────────────────────

    private data class AiConfig(
        val enabled: Boolean,
        val url: String,
        val apiKey: String,
        val model: String,
        val prompt: String,
        val customFields: String,
        val timeout: Int,
        val promptInUser: Boolean,
        val temperature: Float,
        val maxTokens: Int,
        val triggerCharCount: Int,
    )

    private data class AiIslandText(val left: String, val right: String)

    private fun loadAiConfig(context: Context): AiConfig = AiConfig(
        enabled = ConfigManager.getBoolean("pref_ai_enabled", false),
        url     = ConfigManager.getString("pref_ai_url"),
        apiKey  = ConfigManager.getString("pref_ai_api_key"),
        model   = ConfigManager.getString("pref_ai_model"),
        prompt  = ConfigManager.getString("pref_ai_prompt"),
        customFields = ConfigManager.getString("pref_ai_custom_fields", "{\"enable_thinking\":false}"),
        timeout = ConfigManager.getInt("pref_ai_timeout", 3).coerceIn(3, 15),
        promptInUser = ConfigManager.getBoolean("pref_ai_prompt_in_user", false),
        temperature = ConfigManager.getFloat("pref_ai_temperature", 0.1f).coerceIn(0f, 1f),
        maxTokens = ConfigManager.getInt("pref_ai_max_tokens", 50).coerceIn(10, 500),
        triggerCharCount = ConfigManager.getInt("pref_ai_trigger_char_count", 10).coerceIn(0, 100),
    )

    private val maxCompletionPrefixes = listOf("o1", "o3", "o4", "gpt-5")
    private val reservedRequestFields = setOf(
        "max_tokens",
        "max_completion_tokens",
    )

    private data class LearnedTokenParam(
        val url: String,
        val model: String,
        val name: String,
    )

    @Volatile
    private var learnedTokenParam: LearnedTokenParam? = null

    // ── AI 调用（异步执行，协调器负责 5 秒超时与同 key 取消） ─────────────────

    private fun callAiApi(config: AiConfig, data: NotifData): AiIslandText? {
        val model = config.model.ifEmpty { "gpt-4o-mini" }
        val firstParam = tokenParamFor(config.url, model)
        var response = postAiRequest(config, buildRequestBody(config, data, firstParam))

        if (isUnsupportedTokenParamError(response.first, response.second, firstParam)) {
            val alt = if (firstParam == "max_tokens") "max_completion_tokens" else "max_tokens"
            response = postAiRequest(config, buildRequestBody(config, data, alt))
            if (response.first == HttpURLConnection.HTTP_OK) {
                learnedTokenParam = LearnedTokenParam(config.url.trim(), normalizeModel(model), alt)
            }
        }
        val code = response.first
        val responseBody = response.second
        if (code != HttpURLConnection.HTTP_OK) {
            logError("$TAG: HTTP $code — $responseBody")
            return null
        }
        return parseAiResponse(responseBody)
    }

    private fun postAiRequest(config: AiConfig, requestBody: String): Pair<Int, String> {
        val conn = (URL(config.url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            if (config.apiKey.isNotEmpty()) setRequestProperty("Authorization", "Bearer ${config.apiKey}")
            // 总预算 5 秒：连接/读取超时取用户设置与 5 秒的较小值，
            // 任务被取消后线程也不会长时间挂在 socket 上。
            connectTimeout = minOf(config.timeout, 5) * 1000
            readTimeout    = minOf(config.timeout, 5) * 1000
            doOutput       = true
        }
        //log("$TAG: POST ${config.url}")
        return try {
            conn.outputStream.use { it.write(requestBody.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code == HttpURLConnection.HTTP_OK) conn.inputStream else conn.errorStream
            val body = try { stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "" } catch (_: Exception) { "" }
            code to body
        } finally {
            conn.disconnect()
        }
    }

    private fun tokenParamFor(url: String, model: String): String {
        val normalizedModel = normalizeModel(model)
        val learned = learnedTokenParam
        if (learned?.url == url.trim() && learned.model == normalizedModel) return learned.name
        return if (maxCompletionPrefixes.any { normalizedModel.startsWith(it) }) {
            "max_completion_tokens"
        } else {
            "max_tokens"
        }
    }

    private fun normalizeModel(model: String): String = model.trim().lowercase().substringAfterLast('/')

    private fun isUnsupportedTokenParamError(code: Int, body: String, sentParam: String): Boolean {
        if (code != HttpURLConnection.HTTP_BAD_REQUEST) return false

        val error = try { JSONObject(body).optJSONObject("error") } catch (_: Exception) { null }
        val errorParam = error?.optString("param")?.lowercase().orEmpty()
        val errorCode = error?.optString("code")?.lowercase().orEmpty()
        val message = error?.optString("message", body)?.lowercase() ?: body.lowercase()
        if (errorParam == sentParam && (
                errorCode.contains("unsupported") ||
                    errorCode.contains("unknown") ||
                    hasUnsupportedWording(message)
                )
        ) {
            return true
        }

        return message.contains(sentParam) && hasUnsupportedWording(message)
    }

    private fun hasUnsupportedWording(message: String): Boolean =
        message.contains("unsupported") ||
            message.contains("not supported") ||
            message.contains("unknown parameter") ||
            message.contains("unrecognized") ||
            message.contains("not allowed") ||
            message.contains("use max_")

    private fun buildRequestBody(config: AiConfig, data: NotifData, tokenParam: String): String {
        val defaultPrompt = "根据通知信息，提取关键信息，左右分别不超过6汉字12字符"
        val userPrompt = if (config.prompt.isNotEmpty()) config.prompt else defaultPrompt

        val userContent = buildString {
            append("应用包名：${data.pkg}\n")
            append("标题：${data.title}\n")
            if (data.subtitle.isNotEmpty()) append("正文：${data.subtitle}")
        }

        val messages = org.json.JSONArray()

        if (config.promptInUser) {
            // 提示词放在用户消息中
            val combinedUserContent = buildString {
                append(userPrompt)
                append("\n\n仅返回如下 JSON，不得包含任何其他文字或代码块：\n")
                append("{\"left\":\"左侧文本（谁发的）\",\"right\":\"右侧文本（总结）\"}\n\n")
                append(userContent)
            }
            messages.put(JSONObject().put("role", "user").put("content", combinedUserContent))
        } else {
            // 提示词放在系统消息中（默认）
            val systemPrompt = """
$userPrompt
仅返回如下 JSON，不得包含任何其他文字或代码块：
{"left":"左侧文本(谁发的)","right":"右侧文本（总结）"}
""".trimIndent()
            messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
            messages.put(JSONObject().put("role", "user").put("content", userContent))
        }

        val model = config.model.ifEmpty { "gpt-4o-mini" }
        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put(tokenParam, config.maxTokens)
            .put("temperature", config.temperature)

        try {
            val customFields = JSONObject(config.customFields)
            customFields.keys().forEach { key ->
                if (key !in reservedRequestFields) {
                    body.put(key, customFields.get(key))
                }
            }
        } catch (e: Exception) {
            logWarn("$TAG: ignoring invalid custom fields: ${e.message}")
        }

        return body.toString()
    }

    private fun parseAiResponse(responseText: String): AiIslandText? {
        return try {
            val root    = JSONObject(responseText)
            val content = root.getJSONArray("choices")
                .getJSONObject(0).getJSONObject("message").getString("content").trim()
            val jsonStr = content.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val result  = JSONObject(jsonStr)
            val left    = result.optString("left",  "").trim()
            val right   = result.optString("right", "").trim()
            if (left.isEmpty() && right.isEmpty()) null
            else AiIslandText(left.ifEmpty { "通知" }, right.ifEmpty { "新消息" })
        } catch (e: Exception) {
            logError("$TAG: failed to parse AI response: ${e.message}")
            null
        }
    }

    // ── Dispatcher 路径（focusNotif == "off"）────────────────────────────────

    private fun injectViaDispatcher(
        context: Context,
        data: NotifData,
        leftText: String,
        rightText: String,
        isUpdate: Boolean = false,
    ): Boolean {
        return try {
            val fallbackIcon = Icon.createWithResource(context, android.R.drawable.ic_dialog_info)
            val displayIcon  = resolveIcon(data, data.iconMode, fallbackIcon)
            val islandText = FocusCustomizationEngine.resolveIslandText(
                data = data,
                templateId = TEMPLATE_ID,
                defaultLeft = leftText,
                defaultRight = rightText,
                extraVars = mapOf(
                    "ai_left" to leftText,
                    "ai_right" to rightText,
                ),
            )
            val renderedExtras = Bundle()
            resolveRenderer(data.renderer).render(
                context,
                renderedExtras,
                process(context, data, leftText, rightText, isUpdate = isUpdate),
            )
            IslandDispatcher.post(
                context,
                IslandRequest(
                    title            = islandText.first,
                    content          = islandText.second,
                    icon             = displayIcon,
                    aodIcon          = FocusCustomizationEngine.resolveAodIcon(context, data, round = false),
                    timeoutSecs      = data.islandTimeout,
                    // 摘要更新只换文本，不重新展开打扰用户。
                    firstFloat       = !isUpdate && data.firstFloat == "on",
                    enableFloat      = !isUpdate && data.enableFloatMode == "on",
                    updatable        = isUpdate,
                    showNotification = false,
                    preserveStatusBarSmallIcon = data.statusBarIconMode == "on",
                    contentIntent    = data.contentIntent,
                    isOngoing        = data.isOngoing,
                    showIslandIcon   = data.showIslandIcon == "on",
                    highlightColor   = data.highlightColor,
                    showLeftHighlightColor = data.showLeftHighlightColor,
                    showRightHighlightColor = data.showRightHighlightColor,
                    showLeftNarrowFont = data.showLeftNarrowFont,
                    showRightNarrowFont = data.showRightNarrowFont,
                    outerGlow        = data.outerGlow,
                    islandOuterGlow  = data.islandOuterGlow,
                    islandOuterGlowColor = data.islandOuterGlowColor,
                    outEffectColor   = data.outEffectColor,
                    sourcePackage    = data.pkg,
                    sourceChannelId  = data.channelId,
                    actions          = data.actions.take(2),
                    aodText          = data.aodText,
                    aodTitle         = islandText.second.ifEmpty { islandText.first },
                    aodCustomizationJson = data.aodCustomizationJson,
                    islandEnabled    = data.islandEnabled,
                    renderer         = data.renderer,
                    notificationExtras = renderedExtras,
                ),
            )
        } catch (e: Exception) {
            logError("$TAG: dispatcher error: ${e.message}")
            false
        }
    }

    // ── 消息处理 ──────────────────────────────────────────────────────────────

    fun process(
        context: Context,
        data: NotifData,
        leftText: String  = data.title,
        rightText: String = data.subtitle.ifEmpty { data.title },
        isUpdate: Boolean = false,
    ): RendererContext {
        val fallbackIcon     = Icon.createWithResource(context, android.R.drawable.ic_dialog_info)
        val islandIcon       = resolveIcon(data, data.iconMode,      fallbackIcon).toRounded(context)
        val focusIcon        = (data.largeIcon ?: data.appIconRaw ?: data.notifIcon ?: fallbackIcon).toRounded(context)
        val renderFlags      = io.github.hyperisland.xposed.template.resolveAiNotificationRenderFlags(
            focusNotif = data.focusNotif,
            showNotificationPref = data.showNotification,
            statusBarIconMode = data.statusBarIconMode,
            firstFloatPref = data.firstFloat,
            enableFloatPref = data.enableFloatMode,
            isOngoing = data.isOngoing,
            isUpdate = isUpdate,
        )

        val safeProgress = data.progress.coerceIn(0, 100)
        val baseVm = IslandViewModel(
            templateId        = TEMPLATE_ID,
            leftTitle         = leftText,
            rightTitle        = rightText,
            focusTitle        = data.title,
            focusContent      = data.subtitle.ifEmpty { data.title },
            islandIcon        = islandIcon,
            focusIcon         = focusIcon,
            circularProgress  = if (data.progress in 0..100) safeProgress else null,
            actions           = data.actions,
            updatable         = renderFlags.updatable,
            showNotification  = renderFlags.showNotification,
            setFocusProxy     = renderFlags.setFocusProxy,
            preserveStatusBarSmallIcon = renderFlags.preserveStatusBarSmallIcon,
            firstFloat        = renderFlags.firstFloat,
            enableFloat       = renderFlags.enableFloat,
            timeoutSecs       = data.islandTimeout,
            isOngoing         = data.isOngoing,
            showIslandIcon    = data.showIslandIcon == "on",
            highlightColor    = data.highlightColor,
            showLeftHighlightColor = data.showLeftHighlightColor,
            showRightHighlightColor = data.showRightHighlightColor,
            showLeftNarrowFont = data.showLeftNarrowFont,
            showRightNarrowFont = data.showRightNarrowFont,
            outerGlow = data.outerGlow,
            islandOuterGlow = data.islandOuterGlow,
            islandOuterGlowColor = data.islandOuterGlowColor,
            outEffectColor = data.outEffectColor,
            aodText = data.aodText,
            aodCustomizationJson = data.aodCustomizationJson,
        )
        val applyResult = FocusCustomizationEngine.apply(context, data, baseVm)
        val vm = FocusCustomizationEngine.applyIsland(context, data, applyResult.vm)
        return RendererContext(vm = vm, payload = applyResult.rendererPayload)
    }

    override fun focusExpressionVars(data: NotifData, vm: IslandViewModel): Map<String, String> {
        return mapOf(
            "ai_left" to vm.leftTitle,
            "ai_right" to vm.rightTitle,
        )
    }

    override fun islandExpressionVars(data: NotifData, vm: IslandViewModel): Map<String, String> {
        return mapOf(
            "ai_left" to vm.leftTitle,
            "ai_right" to vm.rightTitle,
        )
    }

    // ── 图标解析 ──────────────────────────────────────────────────────────────

    private fun resolveIcon(data: NotifData, mode: String?, fallback: Icon): Icon =
        when (mode) {
            "notif_small" -> data.notifIcon ?: fallback
            "notif_large" -> data.largeIcon ?: data.notifIcon ?: fallback
            "app_icon"    -> data.appIconRaw ?: fallback
            else          -> data.largeIcon ?: data.notifIcon ?: fallback
        }
}
