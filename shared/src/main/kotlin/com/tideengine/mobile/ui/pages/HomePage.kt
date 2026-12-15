package com.tideengine.mobile.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.tideengine.mobile.api.dto.PublicUser
import com.tideengine.mobile.auth.SavedAccount
import com.tideengine.mobile.shared.R
import com.tideengine.mobile.ui.components.*
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.effect.LocalMaterialBackdrop
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.Contacts
import io.github.suqi8.coui.kmp.icon.extended.Notes
import io.github.suqi8.coui.kmp.icon.extended.Settings
import io.github.suqi8.coui.kmp.icon.extended.Tasks
import io.github.suqi8.coui.kmp.theme.COUITheme

private enum class HomeTab(val labelResource: Int, val icon: ImageVector) {
    Tasks(R.string.nav_tasks, COUIIcons.Tasks), Accounts(R.string.nav_accounts, COUIIcons.Contacts),
    Logs(R.string.nav_logs, COUIIcons.Notes), Profile(R.string.nav_profile, COUIIcons.Settings),
}

@Composable
fun HomePage(
    user: PublicUser,
    onSessionExpired: () -> Unit,
    onOpenManager: (String) -> Unit,
    modifier: Modifier = Modifier,
    onUserUpdated: (PublicUser) -> Unit = {},
    otherAccounts: List<SavedAccount> = emptyList(),
    switching: Boolean = false,
    onAddAccount: () -> Unit = {},
    onSwitchAccount: (SavedAccount) -> Unit = {},
) {
    val scheme = COUITheme.colorScheme
    var tab by rememberSaveable { mutableStateOf(HomeTab.Tasks) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var editingProfile by remember { mutableStateOf(false) }
    val stateHolder = rememberSaveableStateHolder()
    val wide = isWideWindow()
    val backdrop = rememberPageBackdrop()

    // 保留暗色导航实底修正，避免下方日志文字与导航标签叠在一起。
    val navMaterial = rememberMaterialBackdropProvider(if (scheme.isDark) null else backdrop)
    Scaffold(modifier = modifier) {
        Row(Modifier.fillMaxSize().background(scheme.backgroundWithCard)) {
            if (wide && !editingProfile) {
                NavigationRail {
                    HomeTab.entries.forEach { item ->
                        NavigationRailItem(selected = tab == item, onClick = { tab = item }, icon = item.icon, label = stringResource(item.labelResource))
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier).imePadding()) {
                    stateHolder.SaveableStateProvider(tab.name) {
                        val bottom = if (wide) 0.dp else 104.dp
                        when (tab) {
                            HomeTab.Tasks -> TasksTab(refreshKey, { refreshKey += 1 }, onSessionExpired, bottomPadding = bottom)
                            HomeTab.Accounts -> AccountsTab(refreshKey, { refreshKey += 1 }, onSessionExpired, onOpenManager, bottomPadding = bottom)
                            HomeTab.Logs -> LogsTab(refreshKey, { refreshKey += 1 }, onSessionExpired, bottomPadding = bottom)
                            HomeTab.Profile -> ProfileTab(
                                user, onUserUpdated, onSessionExpired, onSessionExpired,
                                otherAccounts = otherAccounts, switching = switching, onAddAccount = onAddAccount,
                                onSwitchAccount = onSwitchAccount, bottomPadding = bottom,
                                onEditingProfileChange = { editingProfile = it },
                            )
                        }
                    }
                }
                if (!wide) {
                    CompositionLocalProvider(LocalMaterialBackdrop provides navMaterial) {
                        FloatingNavigationBar(
                            visible = !(tab == HomeTab.Profile && editingProfile),
                            modifier = Modifier.align(Alignment.BottomCenter),
                            color = if (scheme.isDark) scheme.cardBackground else FloatingNavigationBarDefaults.color(),
                            materialEffect = !scheme.isDark,
                        ) {
                            HomeTab.entries.forEach { item ->
                                FloatingNavigationBarItem(
                                    selected = tab == item, onClick = { tab = item }, icon = item.icon,
                                    label = stringResource(item.labelResource),
                                    colors = FloatingNavigationBarDefaults.itemColors(selectedColor = scheme.primary),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
