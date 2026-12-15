package com.tideengine.mobile.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.theme.ThemeController

/** 连接、更新、登录和业务页共用同一主题，跟随系统深浅色。 */
@Composable
fun TideTheme(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    COUITheme(controller = remember { ThemeController() }) {
        Box(modifier = modifier) { content() }
    }
}
