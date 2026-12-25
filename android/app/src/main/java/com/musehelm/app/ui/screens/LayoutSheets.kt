package com.musehelm.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musehelm.app.PendingNewPcSync
import com.musehelm.app.model.*
import com.musehelm.app.ui.canvas.GridMath
import com.musehelm.app.ui.components.CompactCircleIconButton
import com.musehelm.app.ui.components.TactileToggleChip
import com.musehelm.app.ui.theme.LocalExpressivePalette
import org.json.JSONArray

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WidgetPickerSheet(
    canvas: PageCanvas,
    isLandscape: Boolean,
    onPick: (WidgetType) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = p.deckElevated,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "添加功能组件（${if (isLandscape) "横屏 12×6" else "竖屏 4×10"}）",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = p.inkPrimary,
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(WidgetType.entries) { type ->
                    val canFit = GridMath.findFirstOpenSlot(canvas, type, isLandscape) != null
                    val (defW, defH) = GridMath.defaultSize(type, isLandscape)
                    val (minW, minH) = GridMath.minSize(type, isLandscape)
                    Surface(
                        onClick = { onPick(type) },
                        enabled = canFit,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = if (canFit) p.deckRecessed else p.deckRecessed.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, p.deckBorder),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = GridMath.widgetLabel(type),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (canFit) p.inkPrimary else p.inkMuted,
                                )
                                Text(
                                    text = GridMath.widgetDescription(type),
                                    fontSize = 11.5.sp,
                                    color = p.inkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (canFit) "${defW}×${defH} (≥${minW}×${minH})" else "空间不足",
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                color = if (canFit) p.accentPrimary else p.accentDanger,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WidgetConfigSheet(
    widget: WidgetInstance,
    macroGroups: List<MacroGroup>,
    pages: List<WorkspacePage>,
    onApply: (WidgetInstance) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    var draft by remember(widget.id, widget.configJson) { mutableStateOf(widget) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = p.deckElevated,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "配置「${GridMath.widgetLabel(widget.type)}」",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = p.inkPrimary,
                )
                Button(
                    onClick = { onApply(draft) },
                    shape = CircleShape,
                ) {
                    Text("应用")
                }
            }

            when (draft.type) {
                WidgetType.MACRO_GRID -> {
                    val curGroup = draft.cfgString("groupId", macroGroups.firstOrNull()?.id.orEmpty())
                    val curCols = draft.cfgIntOrNull("columns")
                    val showHeader = draft.cfgBool("showHeader", false)
                    Text("选择绑定的共享按键组", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.inkSecondary)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        macroGroups.forEach { grp ->
                            val selected = grp.id == curGroup
                            SelectableOptionRow(
                                title = grp.name,
                                subtitle = "${grp.buttons.size} 个按键",
                                selected = selected,
                                onClick = {
                                    draft = draft.withPatchedConfig { put("groupId", grp.id) }
                                },
                            )
                        }
                    }
                    Text("按键列数", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.inkSecondary)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(null to "自动", 1 to "1 列", 2 to "2 列", 3 to "3 列", 4 to "4 列").forEach { (col, lbl) ->
                            TactileToggleChip(
                                label = lbl,
                                active = curCols == col,
                                onClick = {
                                    draft = draft.withPatchedConfig {
                                        if (col == null) put("columns", "auto") else put("columns", col)
                                    }
                                },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("显示按键组标题栏", fontSize = 13.5.sp, color = p.inkPrimary)
                        Switch(
                            checked = showHeader,
                            onCheckedChange = { v -> draft = draft.withPatchedConfig { put("showHeader", v) } },
                        )
                    }
                }

                WidgetType.SINGLE_MACRO -> {
                    val curGroupId = draft.cfgString("groupId", macroGroups.firstOrNull()?.id.orEmpty())
                    val curBtnId = draft.cfgString("buttonId")
                    val activeGrp = macroGroups.find { it.id == curGroupId } ?: macroGroups.firstOrNull()
                    Text("选择所属按键组", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.inkSecondary)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        macroGroups.forEach { grp ->
                            TactileToggleChip(
                                label = grp.name,
                                active = grp.id == activeGrp?.id,
                                onClick = {
                                    draft = draft.withPatchedConfig {
                                        put("source", "ref")
                                        put("groupId", grp.id)
                                        put("buttonId", grp.buttons.firstOrNull()?.id.orEmpty())
                                    }
                                },
                            )
                        }
                    }
                    Text("选择目标按键", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.inkSecondary)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        activeGrp?.buttons.orEmpty().forEach { btn ->
                            SelectableOptionRow(
                                title = btn.label,
                                subtitle = btn.subtitle.ifBlank { btn.target },
                                selected = btn.id == curBtnId,
                                onClick = {
                                    draft = draft.withPatchedConfig {
                                        put("source", "ref")
                                        put("groupId", activeGrp?.id.orEmpty())
                                        put("buttonId", btn.id)
                                    }
                                },
                            )
                        }
                    }
                }

                WidgetType.PAGE_JUMP -> {
                    val curTarget = draft.cfgString("targetPageId")
                    Text("选择跳转目标页面", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.inkSecondary)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        pages.forEach { pg ->
                            SelectableOptionRow(
                                title = pg.name,
                                subtitle = if (pg.immersive) "沉浸大屏" else "标准页面",
                                selected = pg.id == curTarget,
                                onClick = {
                                    draft = draft.withPatchedConfig {
                                        put("targetPageId", pg.id)
                                        put("label", pg.name)
                                    }
                                },
                            )
                        }
                    }
                }

                WidgetType.VOICE_PAD -> {
                    val showHist = draft.cfgBool("showHistory", false)
                    val showCtrls = draft.cfgBool("showControls", true)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("强制展示最近 15 条识别历史", fontSize = 13.5.sp, color = p.inkPrimary)
                        Switch(
                            checked = showHist,
                            onCheckedChange = { v ->
                                draft = draft.withPatchedConfig { put("showHistory", v) }
                            },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("显示回车 / 草稿 / 输入法开关", fontSize = 13.5.sp, color = p.inkPrimary)
                        Switch(
                            checked = showCtrls,
                            onCheckedChange = { v ->
                                draft = draft.withPatchedConfig { put("showControls", v) }
                            },
                        )
                    }
                }

                WidgetType.TRACKPAD -> {
                    val isMouse = draft.cfgString("defaultMode", "cursor") == "mouse"
                    val showBottomKeys = draft.cfgBool("showBottomKeys", true)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TactileToggleChip(
                            label = "默认文字光标",
                            active = !isMouse,
                            onClick = { draft = draft.withPatchedConfig { put("defaultMode", "cursor") } },
                        )
                        TactileToggleChip(
                            label = "默认顺滑鼠标",
                            active = isMouse,
                            onClick = { draft = draft.withPatchedConfig { put("defaultMode", "mouse") } },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("显示底部实体左/右键条", fontSize = 13.5.sp, color = p.inkPrimary)
                        Switch(
                            checked = showBottomKeys,
                            onCheckedChange = { v ->
                                draft = draft.withPatchedConfig { put("showBottomKeys", v) }
                            },
                        )
                    }
                }

                WidgetType.MEDIA_PLAYER -> {
                    val showPills = draft.cfgBool("showSourcePills", true)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("显示多源媒体切换胶囊", fontSize = 13.5.sp, color = p.inkPrimary)
                        Switch(
                            checked = showPills,
                            onCheckedChange = { v ->
                                draft = draft.withPatchedConfig { put("showSourcePills", v) }
                            },
                        )
                    }
                }

                WidgetType.CURSOR_BAR -> {
                    val allKeys = listOf(
                        "backspace" to "退格",
                        "delete_word" to "删词",
                        "enter" to "回车",
                        "undo" to "撤销",
                        "redo" to "重做",
                        "select_all" to "全选",
                        "copy" to "复制",
                        "paste" to "粘贴",
                        "home" to "行首",
                        "end" to "行尾",
                        "tab" to "Tab",
                        "escape" to "Esc",
                    )
                    val selectedKeys = draft.cfgStringList("keys").ifEmpty {
                        listOf("backspace", "delete_word", "enter", "undo", "select_all")
                    }
                    Text("勾选启用的编辑键", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.inkSecondary)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        allKeys.chunked(4).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                row.forEach { (id, label) ->
                                    val active = selectedKeys.contains(id)
                                    TactileToggleChip(
                                        label = label,
                                        active = active,
                                        onClick = {
                                            val next = if (active) {
                                                if (selectedKeys.size > 1) selectedKeys.filterNot { it == id } else selectedKeys
                                            } else {
                                                selectedKeys + id
                                            }
                                            draft = draft.withPatchedConfig { put("keys", JSONArray(next)) }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                WidgetType.MASTER_VOLUME -> {
                    val orient = draft.cfgString("orientation", "auto")
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("auto" to "自动方向", "horizontal" to "横向条", "vertical" to "竖向推子").forEach { (k, lbl) ->
                            TactileToggleChip(
                                label = lbl,
                                active = orient == k,
                                onClick = { draft = draft.withPatchedConfig { put("orientation", k) } },
                            )
                        }
                    }
                }

                else -> {
                    Text(
                        text = "该组件已自动适配格子尺寸；更精细的设置可在 Windows 端「页面与布局」工作台调整。",
                        fontSize = 12.5.sp,
                        color = p.inkMuted,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageManagerAndSyncSheet(
    snap: ConsoleSnapshot,
    connected: Boolean,
    onSelectPage: (String) -> Unit,
    onCommitPages: (List<WorkspacePage>, String?) -> Unit,
    onPushBundleToPc: (setAsDefaultTemplate: Boolean) -> Unit,
    onPullFromPc: () -> Unit,
    onCloneFromDevice: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    var showTemplates by remember { mutableStateOf(false) }
    var setAsDefaultOnPush by remember { mutableStateOf(false) }
    val factoryTemplates = remember { GridMath.builtinDefaultPages() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = p.deckElevated,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("页面与多设备布局同步", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = p.inkPrimary)
                FilledTonalButton(
                    onClick = { showTemplates = !showTemplates },
                    shape = CircleShape,
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建页面")
                }
            }

            if (showTemplates) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = p.deckRecessed,
                    border = BorderStroke(1.dp, p.deckBorder),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("选择页面模板", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = p.inkSecondary)
                        SelectableOptionRow(
                            title = "空白画布",
                            subtitle = "从零自由摆放组件",
                            selected = false,
                            onClick = {
                                val blank = GridMath.createBlankPage("页面 ${snap.pages.size + 1}")
                                onCommitPages(snap.pages + blank, blank.id)
                                showTemplates = false
                            },
                        )
                        factoryTemplates.forEach { tpl ->
                            SelectableOptionRow(
                                title = tpl.name,
                                subtitle = "竖屏 ${tpl.portrait.widgets.size} 组件 · 横屏 ${tpl.landscape.widgets.size} 组件",
                                selected = false,
                                onClick = {
                                    val cloned = GridMath.cloneTemplatePage(tpl)
                                    onCommitPages(snap.pages + cloned, cloned.id)
                                    showTemplates = false
                                },
                            )
                        }
                    }
                }
            }

            // Current Device Pages List (reorder / flags / delete)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                snap.pages.forEachIndexed { idx, page ->
                    val isCurrent = page.id == snap.activePageId
                    Surface(
                        onClick = {
                            onSelectPage(page.id)
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = if (isCurrent) p.accentPrimary.copy(alpha = 0.14f) else p.deckRecessed,
                        border = BorderStroke(
                            1.dp,
                            if (isCurrent) p.accentPrimary.copy(alpha = 0.55f) else p.deckBorder,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = page.name,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = p.inkPrimary,
                                )
                                Text(
                                    text = buildString {
                                        append("竖 ${page.portrait.widgets.size} · 横 ${page.landscape.widgets.size}")
                                        if (page.immersive) append(" · 沉浸")
                                        if (page.lockAutoLeave) append(" · 防切走")
                                    },
                                    fontSize = 10.5.sp,
                                    color = p.inkMuted,
                                )
                            }
                            CompactCircleIconButton(
                                icon = Icons.Rounded.KeyboardArrowUp,
                                contentDescription = "上移",
                                enabled = idx > 0,
                                size = 32.dp,
                                iconSize = 18.dp,
                                contentColor = p.inkSecondary,
                                onClick = {
                                    val next = snap.pages.toMutableList()
                                    val moved = next.removeAt(idx)
                                    next.add(idx - 1, moved)
                                    onCommitPages(next, snap.activePageId)
                                },
                            )
                            CompactCircleIconButton(
                                icon = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "下移",
                                enabled = idx < snap.pages.lastIndex,
                                size = 32.dp,
                                iconSize = 18.dp,
                                contentColor = p.inkSecondary,
                                onClick = {
                                    val next = snap.pages.toMutableList()
                                    val moved = next.removeAt(idx)
                                    next.add(idx + 1, moved)
                                    onCommitPages(next, snap.activePageId)
                                },
                            )
                            if (snap.pages.size > 1) {
                                CompactCircleIconButton(
                                    icon = Icons.Rounded.DeleteOutline,
                                    contentDescription = "删除",
                                    size = 32.dp,
                                    iconSize = 18.dp,
                                    contentColor = p.accentDanger,
                                    onClick = {
                                        val next = snap.pages.filterNot { it.id == page.id }
                                        onCommitPages(next, if (isCurrent) next.first().id else snap.activePageId)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // Multi-Phone Clone & Cross-PC One-Click Sync Section
            HorizontalDivider(color = p.deckBorder)
            Text("跨电脑同步与多手机布局复制", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = p.inkPrimary)

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = p.deckRecessed,
                border = BorderStroke(1.dp, p.deckBorder),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("同步时同时设为该电脑新设备默认模板", fontSize = 12.sp, color = p.inkSecondary)
                        Switch(checked = setAsDefaultOnPush, onCheckedChange = { setAsDefaultOnPush = it })
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            enabled = connected,
                            onClick = {
                                onPushBundleToPc(setAsDefaultOnPush)
                                onDismiss()
                            },
                            shape = CircleShape,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("推送本机到此电脑", fontSize = 12.sp, maxLines = 1)
                        }
                        OutlinedButton(
                            enabled = connected,
                            onClick = {
                                onPullFromPc()
                                onDismiss()
                            },
                            shape = CircleShape,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("从电脑拉取", fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }

            if (connected) {
                Text("复制此电脑上其他手机的布局", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = p.inkSecondary)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    snap.availableDeviceLayouts.forEach { dev ->
                        SelectableOptionRow(
                            title = dev.deviceName,
                            subtitle = "${dev.pageCount} 个页面${if (dev.online) " · 在线" else ""}",
                            selected = false,
                            onClick = {
                                onCloneFromDevice(dev.deviceKey)
                                onDismiss()
                            },
                        )
                    }
                    SelectableOptionRow(
                        title = "此电脑的新设备默认模板",
                        subtitle = "深拷贝默认模板到本机",
                        selected = false,
                        onClick = {
                            onCloneFromDevice(DEFAULT_TEMPLATE_KEY)
                            onDismiss()
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun SyncNewPcDialog(
    pending: PendingNewPcSync,
    onPushToNewPc: (setAsDefaultTemplate: Boolean) -> Unit,
    onUsePcDefault: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    var setAsDefault by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.deckElevated,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Sync,
                contentDescription = null,
                tint = p.accentPrimary,
                modifier = Modifier.size(28.dp),
            )
        },
        title = {
            Text(
                text = "检测到新电脑「${pending.serverName}」",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = p.inkPrimary,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "这台电脑尚未保存当前手机的布局。本机已记住 ${pending.localBundle.pages.size} 个页面与 ${pending.localBundle.macroGroups.size} 组按键，是否一键同步过去？（不会覆盖电脑的语音密钥与代理设置）",
                    fontSize = 13.sp,
                    color = p.inkSecondary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("同时设为这台电脑的新设备默认模板", fontSize = 12.sp, color = p.inkPrimary)
                    Switch(checked = setAsDefault, onCheckedChange = { setAsDefault = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onPushToNewPc(setAsDefault) },
                shape = CircleShape,
            ) {
                Text("一键同步本机布局")
            }
        },
        dismissButton = {
            TextButton(onClick = onUsePcDefault) {
                Text("使用此电脑默认布局")
            }
        },
    )
}

@Composable
private fun SelectableOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val p = LocalExpressivePalette.current
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) p.accentPrimary.copy(alpha = 0.16f) else p.deckSurface,
        border = BorderStroke(1.dp, if (selected) p.accentPrimary else p.deckBorder),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = p.inkPrimary)
                if (subtitle.isNotBlank()) {
                    Text(subtitle, fontSize = 11.sp, color = p.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (selected) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = p.accentPrimary, modifier = Modifier.size(18.dp))
            }
        }
    }
}
