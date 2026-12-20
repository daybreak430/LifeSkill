package com.lifeskill.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lifeskill.app.BuildConfig
import com.lifeskill.app.ai.Provider
import com.lifeskill.app.data.AppearanceMode

private const val RELEASES_URL = "https://github.com/daybreak430/LifeSkill/releases"

@Composable
internal fun SettingsScreen(app: AppViewModel, model: SettingsViewModel, active: Boolean) {
    val state by model.status.collectAsStateWithLifecycle()
    val appearance by app.appearance.collectAsStateWithLifecycle()
    val config = state.config
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    var confirmLeave by rememberSaveable { mutableStateOf(false) }
    var switchTo by rememberSaveable { mutableStateOf<Provider?>(null) }
    val leave = { model.leave(); app.back() }
    val close: () -> Unit = {
        keyboard?.hide()
        // 本地写入期间不能再承诺放弃修改，等保存结果返回后再允许退出。
        if (!state.saving) {
            if (state.unsaved) confirmLeave = true else leave()
        }
    }
    LaunchedEffect(model) { if (model.status.value.config == null) model.load() }
    BackHandler(enabled = active, onBack = close)
    if (active && (confirmLeave || switchTo != null)) {
        val cancel = { confirmLeave = false; switchTo = null }
        AlertDialog(
            onDismissRequest = cancel,
            title = { Text("放弃未保存的模型设置？") },
            text = { Text("本次修改将丢失，当前使用的模型保持不变。") },
            confirmButton = {
                TextButton(onClick = {
                    val provider = switchTo
                    cancel()
                    if (provider == null) leave() else model.load(provider)
                }) { Text("放弃修改") }
            },
            dismissButton = { TextButton(onClick = cancel) { Text("继续编辑") } },
        )
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        PageHeader("设置", close)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsCard("外观") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppearanceMode.entries.forEach { mode ->
                        SelectionChip(mode.label, appearance == mode, { app.setAppearance(mode) })
                    }
                }
            }
            SettingsCard("模型设置") {
                if (config == null) {
                    if (state.working) Loading(Modifier.fillMaxWidth().padding(20.dp))
                    else if (state.error) TextButton(onClick = { model.load() }) { Text("重新加载模型设置") }
                } else {
                    Text("当前使用 · ${state.activeProvider?.label} · ${state.activeModel}",
                        style = MaterialTheme.typography.labelLarge, color = Gold)
                    if (state.unsaved) Text("未保存", style = MaterialTheme.typography.labelMedium, color = Muted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Provider.entries.forEach { provider ->
                            SelectionChip(
                                provider.label, provider == config.provider,
                                onClick = {
                                    if (provider != config.provider) {
                                        keyboard?.hide()
                                        if (state.edited) switchTo = provider else model.load(provider)
                                    }
                                },
                                enabled = !state.working,
                            )
                        }
                    }
                    // 切换服务商时，只读卡片与自定义输入框互换内容；高度由卡片统一过渡，
                    // 这里只做淡入淡出，避免两层尺寸动画互相追赶。
                    AnimatedContent(
                        targetState = config.provider,
                        transitionSpec = { contentSwap(sizeAnimation = false) },
                        label = "服务商详情",
                    ) { provider ->
                        if (provider == Provider.CUSTOM) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlinedTextField(
                                    config.baseUrl, { model.edit(config.copy(baseUrl = it)) }, Modifier.fillMaxWidth(),
                                    label = { Text("Base URL") }, placeholder = { Text("https://example.com/v1") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                    singleLine = true, enabled = !state.working, shape = ControlShape, colors = fieldColors(),
                                )
                                OutlinedTextField(
                                    config.model, { model.edit(config.copy(model = it)) }, Modifier.fillMaxWidth(),
                                    label = { Text("模型名") }, singleLine = true, enabled = !state.working,
                                    shape = ControlShape, colors = fieldColors(),
                                )
                            }
                        } else {
                            Surface(shape = ControlShape, color = Ground) {
                                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(config.model, style = MaterialTheme.typography.titleMedium)
                                    Text(config.baseUrl, style = MaterialTheme.typography.bodyMedium, color = Muted)
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        config.apiKey, { model.edit(config.copy(apiKey = it)) }, Modifier.fillMaxWidth(),
                        label = { Text("API Key") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        enabled = !state.working, shape = ControlShape, colors = fieldColors(),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Action("测试连接", Glyph.TARGET, {
                            keyboard?.hide()
                            model.test()
                        }, Modifier.weight(1f), enabled = !state.working)
                        Action("保存", Glyph.CHECK, {
                            keyboard?.hide()
                            model.save()
                        }, Modifier.weight(1f), primary = true, enabled = !state.working)
                    }
                    Text("使用 AI 时，选定的模型服务会收到本次任务所需的内容，可能包括对话、课程资料和你添加的附件。", color = Muted, style = MaterialTheme.typography.bodySmall)
                }
                if (state.working && config != null) Loading(Modifier.fillMaxWidth().padding(8.dp))
                // 保存/测试的反馈只在需要时出现：高度由外层卡片统一过渡，这里只负责淡入淡出。
                AnimatedVisibility(visible = state.message != null, enter = appearFade(), exit = disappearFade()) {
                    val message = state.message
                    if (message != null) Text(
                        message, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = if (state.error) MaterialTheme.colorScheme.error else Gold,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (config?.provider == Provider.DEEPSEEK) {
                    DeepSeekBalanceRow(state) {
                        focus.clearFocus()
                        keyboard?.hide()
                        model.refreshBalance()
                    }
                }
            }
            AppVersionCard()
        }
    }
}

@Composable
private fun AppVersionCard() {
    val uriHandler = LocalUriHandler.current
    var openFailed by remember { mutableStateOf(false) }
    SettingsCard("关于 LifeSkill") {
        Text("当前版本 ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = Muted)
        Surface(
            onClick = {
                openFailed = try {
                    uriHandler.openUri(RELEASES_URL)
                    false
                } catch (_: IllegalArgumentException) {
                    true
                }
            },
            modifier = Modifier.fillMaxWidth(),
            shape = ControlShape,
            color = Ground,
        ) {
            Row(
                Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("查看发布版本", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = Gold)
                Mark(Glyph.NEXT, Gold, Modifier.size(16.dp))
            }
        }
        // 打不开链接是意外状态，出现时由卡片高度过渡带出，文字本身只淡入。
        AnimatedVisibility(visible = openFailed, enter = appearFade(), exit = disappearFade()) {
            Text(
                "无法打开发布页面，请确认设备上有可用的浏览器。",
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun DeepSeekBalanceRow(state: SettingsStatus, refresh: () -> Unit) {
    val hasKey = !state.config?.apiKey.isNullOrBlank()
    val queried = state.balance != null || state.balanceMessage != null
    Surface(Modifier.fillMaxWidth(), shape = ControlShape, color = Ground) {
        Row(
            Modifier.padding(start = 14.dp, end = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.weight(1f).padding(vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text("DeepSeek 账户余额", style = MaterialTheme.typography.labelLarge, color = Muted)
                // 查询中 → 金额 → 出错是一条状态链，换挡时淡入淡出，金额本身再轻推一次。
                val slot = when {
                    state.balanceWorking -> 0
                    state.balanceMessage != null -> 1
                    state.balance != null -> 2
                    else -> 3
                }
                AnimatedContent(
                    targetState = slot,
                    transitionSpec = { contentSwap(sizeAnimation = false) },
                    label = "账户余额状态",
                ) { shown ->
                    when (shown) {
                        0 -> Text("查询中…", color = Muted, style = MaterialTheme.typography.bodyMedium)
                        1 -> Text(
                            state.balanceMessage.orEmpty(), color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        2 -> Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            state.balance?.balances?.forEach { balance ->
                                ChangingText(
                                    "${currencySymbol(balance.currency)}${balance.totalBalance}",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                            if (state.balance?.isAvailable == false) {
                                Text("余额不足，暂时无法调用 DeepSeek API", color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        else -> Text("填写 API Key 后可查询", color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            TextButton(
                onClick = refresh,
                modifier = Modifier.semantics { contentDescription = if (queried) "刷新账户余额" else "查询账户余额" },
                enabled = !state.working && !state.balanceWorking && hasKey,
            ) {
                Text(if (queried) "刷新" else "查询")
            }
        }
    }
}

private fun currencySymbol(currency: String): String = when (currency.uppercase()) {
    "CNY" -> "¥"
    "USD" -> "$"
    else -> "$currency "
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth().animateContentSize(motion(Motion.Base)).panelShadow(), shape = PanelShape, color = Panel) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
