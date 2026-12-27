@file:OptIn(ExperimentalScrollBarApi::class)

package com.tideengine.mobile.ui.legal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tideengine.mobile.shared.R
import com.tideengine.mobile.ui.components.CouiPage
import com.tideengine.mobile.ui.components.CouiTopBarStyle
import com.tideengine.mobile.ui.components.TideDefaults
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.COUIScrollBehavior
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardListGroup
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.Scaffold
import io.github.suqi8.coui.kmp.basic.SmallTopAppBar
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TextButton
import io.github.suqi8.coui.kmp.basic.VerticalScrollBar
import io.github.suqi8.coui.kmp.basic.rememberScrollBarAdapter
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.Back
import io.github.suqi8.coui.kmp.interfaces.ExperimentalScrollBarApi
import io.github.suqi8.coui.kmp.preference.ArrowPreference
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior

/** 将系统栏和固定顶栏留在滚动视口外，目录定位后标题也不会被顶栏遮挡。 */
@Composable
internal fun AgreementReader(
    document: AgreementDoc,
    listState: LazyListState,
    onBack: () -> Unit,
    onShowContents: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = COUITheme.colorScheme
    val scrollBehavior = COUIScrollBehavior()
    Scaffold(
        modifier = modifier.semantics { paneTitle = document.title },
        containerColor = colors.backgroundElevated,
        topBar = {
            SmallTopAppBar(
                title = document.title,
                centerTitle = true,
                color = colors.backgroundElevated,
                scrollBehavior = scrollBehavior,
                navigationIconPadding = 8.dp,
                actionIconPadding = 8.dp,
                navigationIcon = {
                    IconButton(onClick = onBack, material = false, minWidth = 48.dp, minHeight = 48.dp) {
                        Icon(
                            imageVector = COUIIcons.Back,
                            contentDescription = stringResource(R.string.common_back),
                            tint = colors.labelPrimary,
                        )
                    }
                },
                actions = {
                    TextButton(
                        text = stringResource(R.string.agreement_contents),
                        onClick = onShowContents,
                        minWidth = ButtonDefaults.MinWidthSmall,
                        minHeight = 48.dp,
                        colors = ButtonDefaults.textButtonColorsBorderless(),
                        textStyle = COUITheme.textStyles.bodyL,
                    )
                },
            )
        },
    ) { insets ->
        Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = 720.dp)
                    .fillMaxSize()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
                flingBehavior = rememberCOUIFlingBehavior(),
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(
                            text = stringResource(R.string.agreement_version_date, document.version, document.effectiveDate),
                            style = COUITheme.textStyles.bodyS,
                            color = colors.labelSecondary,
                        )
                        SelectionContainer {
                            // 导语末尾是阅读提示。按分句加重，条款修订时无需在正文中嵌入样式标记。
                            val intro = remember(document.intro) {
                                buildAnnotatedString {
                                    append(document.intro)
                                    val start = document.intro.lastIndexOfAny(charArrayOf('。', '，'), length - 2) + 1
                                    if (start > 0) addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), start, length)
                                }
                            }
                            Text(
                                text = intro,
                                style = COUITheme.textStyles.bodyL,
                                color = colors.labelPrimary,
                                lineHeight = 26.sp,
                            )
                        }
                    }
                }
                items(document.sections) { section -> AgreementSectionText(section) }
            }
            VerticalScrollBar(
                adapter = rememberScrollBarAdapter(listState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            )
        }
    }
}

@Composable
private fun AgreementSectionText(section: AgreementSection) {
    val colors = COUITheme.colorScheme
    val body = COUITheme.textStyles.bodyL.copy(lineHeight = 26.sp)
    SelectionContainer {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = section.title,
                modifier = Modifier.semantics { heading() },
                style = COUITheme.textStyles.headlineS.copy(lineBreak = LineBreak.Heading),
                color = colors.labelPrimary,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 26.sp,
            )
            section.blocks.forEach { block ->
                when (block) {
                    is AgreementBlock.Paragraph -> Text(block.text, style = body, color = colors.labelPrimary)
                    is AgreementBlock.Bullets -> block.items.forEach { item ->
                        val text = remember(item) {
                            buildAnnotatedString {
                                append(item)
                                val colon = item.indexOf('：')
                                if (colon > 0) addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), 0, colon + 1)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "•",
                                modifier = Modifier.clearAndSetSemantics {},
                                style = body,
                                color = colors.labelSecondary,
                            )
                            Text(text, style = body, color = colors.labelPrimary)
                        }
                    }
                }
            }
        }
    }
}

/** 开头与每个章节各占一个列表项，目录顺序与阅读页严格对应。 */
@Composable
internal fun AgreementContents(
    document: AgreementDoc,
    onBack: () -> Unit,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = stringResource(R.string.agreement_contents)
    CouiPage(
        title = title,
        modifier = modifier.semantics { paneTitle = title },
        topBarStyle = CouiTopBarStyle.Small,
        onBack = onBack,
    ) {
        item {
            // 目录沿用正文字号，长标题在窄屏或大字体下均衡折行，避免末尾单字独占一行。
            val styles = COUITheme.textStyles
            COUITheme(textStyles = styles.copy(headlineXS = styles.bodyL.copy(lineBreak = LineBreak.Heading))) {
                Card(Modifier.padding(horizontal = TideDefaults.PageInset).padding(bottom = TideDefaults.CardGap)) {
                    CardListGroup {
                        item {
                            ArrowPreference(
                                title = stringResource(R.string.agreement_start),
                                onClick = { onSelect(0) },
                            )
                        }
                        document.sections.forEachIndexed { index, section ->
                            item { ArrowPreference(title = section.title, onClick = { onSelect(index + 1) }) }
                        }
                    }
                }
            }
        }
    }
}
