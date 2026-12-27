package io.github.hyperisland.compose.page.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.AppCard
import io.github.hyperisland.compose.component.BarBackdropContent
import io.github.hyperisland.compose.component.BarBlurHost
import io.github.hyperisland.compose.component.DetailPage
import io.github.hyperisland.compose.component.SectionTitle
import io.github.hyperisland.compose.component.SettingsAction
import io.github.hyperisland.compose.data.FlutterPrefsRepository
import io.github.hyperisland.compose.service.DiagnosticsReport
import io.github.hyperisland.compose.service.DiagnosticsService
import io.github.hyperisland.compose.service.TestNotificationService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 诊断自检只读页：展示 [DiagnosticsService] 汇总的状态，可一键复制纯文本。
 * 不写配置、不请求权限、不做自动修复；页面上唯一的写动作是发送测试岛。
 */
@Composable
internal fun DiagnosticsPage(
    prefs: FlutterPrefsRepository,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<DiagnosticsReport?>(null) }

    fun refresh() {
        scope.launch {
            report = withContext(Dispatchers.IO) {
                DiagnosticsService.collect(context, prefs)
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    // 在页面作用域读状态，保证报告到达后整页重组（不要只在 LazyListScope 里读）。
    val currentReport = report

    BarBlurHost {
        BarBackdropContent(modifier = Modifier.fillMaxSize(), showWallpaper = false) {
            Box(modifier = Modifier.fillMaxSize()) {
                DetailPage(
                    title = stringResource(R.string.diagnostics_title),
                    onBack = onBack,
                ) {
                    item {
                        AppCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = stringResource(R.string.diagnostics_description),
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                                fontSize = MiuixTheme.textStyles.body2.fontSize,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                            SettingsAction(
                                title = stringResource(R.string.diagnostics_copy),
                                summary = stringResource(R.string.diagnostics_copy_summary),
                                enabled = currentReport != null,
                            ) {
                                val text = currentReport?.toPlainText() ?: return@SettingsAction
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                    as ClipboardManager
                                clipboard.setPrimaryClip(
                                    ClipData.newPlainText("HyperIsland diagnostics", text),
                                )
                                Toast.makeText(
                                    context,
                                    R.string.diagnostics_copied,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            SettingsAction(
                                title = stringResource(R.string.diagnostics_refresh),
                            ) { refresh() }
                        }
                    }
                    item {
                        SectionTitle(stringResource(R.string.diagnostics_test_island_section))
                        AppCard(modifier = Modifier.fillMaxWidth()) {
                            SettingsAction(
                                title = stringResource(R.string.diagnostics_test_normal),
                                summary = stringResource(R.string.diagnostics_test_normal_summary),
                            ) { TestNotificationService.sendDefault(context) }
                            SettingsAction(
                                title = stringResource(R.string.diagnostics_test_progress),
                                summary = stringResource(R.string.diagnostics_test_progress_summary),
                            ) { TestNotificationService.sendProgress(context) }
                            SettingsAction(
                                title = stringResource(R.string.diagnostics_test_long_text),
                                summary = stringResource(R.string.diagnostics_test_long_text_summary),
                            ) { TestNotificationService.sendLongText(context) }
                        }
                    }
                    if (currentReport == null) {
                        item {
                            AppCard(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = stringResource(R.string.diagnostics_loading),
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                                    fontSize = MiuixTheme.textStyles.body2.fontSize,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                        }
                    } else {
                        currentReport.sections.forEach { section ->
                            item(key = section.title) {
                                SectionTitle(section.title)
                                AppCard(modifier = Modifier.fillMaxWidth()) {
                                    SelectionContainer {
                                        Text(
                                            text = section.lines.joinToString("\n"),
                                            modifier = Modifier.padding(
                                                horizontal = 18.dp,
                                                vertical = 16.dp,
                                            ),
                                            fontSize = 13.sp,
                                            color = MiuixTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
