package com.tideengine.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.activity.compose.BackHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.key
import com.tideengine.mobile.shared.R
import com.tideengine.mobile.ui.components.CouiPage
import com.tideengine.mobile.ui.components.TideLogo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tideengine.mobile.ServiceLocator
import com.tideengine.mobile.api.ApiException
import com.tideengine.mobile.api.dto.PublicUser
import com.tideengine.mobile.auth.SavedAccount
import com.tideengine.mobile.ui.components.TideErrorBanner
import com.tideengine.mobile.ui.components.TideGhostButton
import com.tideengine.mobile.ui.components.TideLoadingRow
import com.tideengine.mobile.ui.components.errorText
import com.tideengine.mobile.ui.pages.HomePage
import com.tideengine.mobile.ui.pages.LoginPage
import io.github.suqi8.coui.kmp.basic.Surface
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.theme.ThemeController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun TideApp(onOpenManager: (String) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier) { TideAppContent(onOpenManager = onOpenManager) }
}

@Composable
private fun TideAppContent(onOpenManager: (String) -> Unit) {
    var user by remember { mutableStateOf<PublicUser?>(null) }
    var checking by remember { mutableStateOf(true) }
    var bootError by remember { mutableStateOf<String?>(null) }
    var bootKey by remember { mutableIntStateOf(0) }
    // 添加账号模式：当前账号保持登录，展示登录页登录另一个账号后自动切换过去
    var addingAccount by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }
    val resources = LocalResources.current
    BackHandler(enabled = addingAccount) { addingAccount = false }
    val scope = rememberCoroutineScope()

    fun switchTo(entry: SavedAccount) {
        if (switching) return
        switching = true
        scope.launch {
            try {
                user = ServiceLocator.auth.switchAccount(entry.userId)
            } catch (throwable: Throwable) {
                if (throwable is CancellationException) throw throwable
                if (throwable is ApiException && throwable.isUnauthorized) {
                    // 目标账号登录态已失效：移除条目、恢复当前账号 token，回到登录页
                    ServiceLocator.auth.removeSavedAccount(entry.userId)
                    ServiceLocator.auth.restoreActiveToken(user?.id ?: "")
                    addingAccount = true
                }
            } finally {
                switching = false
            }
        }
    }

    LaunchedEffect(bootKey) {
        checking = true
        bootError = null
        try {
            if (!ServiceLocator.isInitialized) {
                bootError = resources.getString(R.string.boot_uninitialized)
                return@LaunchedEffect
            }
            if (!ServiceLocator.auth.hasToken()) {
                user = null
                return@LaunchedEffect
            }
            user = ServiceLocator.auth.me()
        } catch (throwable: Throwable) {
            if (throwable is CancellationException) throw throwable
            if (throwable is ApiException && throwable.isUnauthorized) {
                ServiceLocator.auth.logout()
                user = null
            } else {
                bootError = errorText(throwable, resources)
            }
        } finally {
            checking = false
        }
    }

    when {
        checking -> SplashScreen()
        bootError != null -> BootErrorScreen(
            message = bootError!!,
            onRetry = { bootKey += 1 },
            onSignOut = {
                if (ServiceLocator.isInitialized) {
                    ServiceLocator.auth.logout()
                    user = null
                    bootError = null
                    checking = false
                } else {
                    bootError = resources.getString(R.string.boot_uninitialized)
                }
            },
        )

        user == null || addingAccount -> LoginPage(
            onAuthenticated = {
                addingAccount = false
                user = it
            },
        )
        else -> key(user!!.id) { HomePage(
            user = user!!,
            onSessionExpired = {
                ServiceLocator.auth.logout()
                user = null
                checking = false
            },
            onOpenManager = onOpenManager,
            onUserUpdated = { user = it },
            otherAccounts = remember(user) {
                ServiceLocator.auth.otherAccounts(user!!.id)
            },
            switching = switching,
            onAddAccount = { addingAccount = true },
            onSwitchAccount = ::switchTo,
        ) }
    }
}

@Composable
private fun SplashScreen() {
    CouiPage(title = stringResource(R.string.app_name)) {
        item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { TideLogo() } }
        item { TideLoadingRow(text = stringResource(R.string.boot_restoring)) }
    }
}

@Composable
private fun BootErrorScreen(message: String, onRetry: () -> Unit, onSignOut: () -> Unit) {
    CouiPage(title = stringResource(R.string.app_name)) {
        item { TideErrorBanner(message = message, onRetry = onRetry) }
        item { TideGhostButton(text = stringResource(R.string.boot_clear_session), modifier = Modifier.padding(horizontal = 16.dp), onClick = onSignOut) }
    }
}
