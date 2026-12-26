package com.example

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.appcheck.configureAppCheck
import com.example.state.BroStateHub
import com.example.ui.BroTab
import com.example.ui.BroViewModel
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SetupScreen
import com.example.ui.theme.BroTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Initialize Firebase App Check with launch intent before Compose UI or ViewModels.
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            BroTheme {
                BroAppRoot()
            }
        }
    }
}

private data class NavEntry(
    val tab: BroTab,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val NAV_ENTRIES = listOf(
    NavEntry(BroTab.HOME, R.string.nav_home, Icons.Rounded.GraphicEq, Icons.Outlined.GraphicEq, "nav_home_tab"),
    NavEntry(BroTab.LOG, R.string.nav_history, Icons.Rounded.Forum, Icons.Outlined.Forum, "nav_log_tab"),
    NavEntry(BroTab.SETUP, R.string.nav_setup, Icons.Rounded.Tune, Icons.Outlined.Tune, "nav_setup_tab")
)

@Composable
fun BroAppRoot(vm: BroViewModel = viewModel()) {
    val runtime by vm.runtimeState.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val permissions by vm.permissions.collectAsStateWithLifecycle()
    val prefs by vm.preferencesState.collectAsStateWithLifecycle()
    val simulatedLock by vm.simulatedLockEnabled.collectAsStateWithLifecycle()
    val selectedTab by vm.selectedTab.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    BroStateHub.isAppForeground = true
                    vm.refreshEnvironment()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    BroStateHub.isAppForeground = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            BroStateHub.isAppForeground = false
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(context) {
        BroStateHub.launchEvents.collect { intent ->
            try {
                context.startActivity(intent)
            } catch (_: Exception) {
            }
        }
    }

    // Back gesture returns from secondary tabs to Home
    BackHandler(enabled = selectedTab != BroTab.HOME) {
        vm.selectTab(BroTab.HOME)
    }

    val micForStartLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        vm.refreshEnvironment()
        if (results[Manifest.permission.RECORD_AUDIO] == true) {
            vm.setServiceEnabled(true)
        }
    }

    val micOnlyLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { vm.refreshEnvironment() }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { vm.refreshEnvironment() }

    val callLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { vm.refreshEnvironment() }

    val contactsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { vm.refreshEnvironment() }

    val startOrStopBro: (Boolean) -> Unit = { enable ->
        if (enable) {
            val needed = buildList {
                if (!permissions.hasRecordAudio) add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 33 && !permissions.hasPostNotifications) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            if (needed.isNotEmpty()) {
                micForStartLauncher.launch(needed.toTypedArray())
            } else {
                vm.setServiceEnabled(true)
            }
        } else {
            vm.setServiceEnabled(false)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        NAV_ENTRIES.forEach { entry ->
                            val active = selectedTab == entry.tab
                            NavigationBarItem(
                                selected = active,
                                onClick = { vm.selectTab(entry.tab) },
                                icon = {
                                    Icon(
                                        imageVector = if (active) entry.selectedIcon else entry.unselectedIcon,
                                        contentDescription = stringResource(entry.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(entry.labelRes),
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag(entry.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        NAV_ENTRIES.forEach { entry ->
                            val active = selectedTab == entry.tab
                            NavigationRailItem(
                                selected = active,
                                onClick = { vm.selectTab(entry.tab) },
                                icon = {
                                    Icon(
                                        imageVector = if (active) entry.selectedIcon else entry.unselectedIcon,
                                        contentDescription = stringResource(entry.labelRes)
                                    )
                                },
                                label = { Text(stringResource(entry.labelRes)) },
                                modifier = Modifier.testTag(entry.testTag)
                            )
                        }
                    }
                }

                when (selectedTab) {
                    BroTab.HOME -> HomeScreen(
                        runtime = runtime,
                        handsFreeEnabled = prefs.handsFreeWakeEnabled,
                        simulatedLock = simulatedLock,
                        onToggleService = startOrStopBro,
                        onToggleHandsFree = { vm.setHandsFreeWakeEnabled(it) },
                        onOrbClick = {
                            if (runtime.mode == com.example.data.BroMode.SPEAKING) {
                                vm.stopSpeaking()
                            } else if (!permissions.hasRecordAudio) {
                                micForStartLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                            } else {
                                vm.triggerVoiceCommand()
                            }
                        },
                        onSendText = { vm.sendTextCommand(it) },
                        onOpenSetup = { vm.selectTab(BroTab.SETUP) },
                        modifier = Modifier.weight(1f)
                    )
                    BroTab.LOG -> HistoryScreen(
                        messages = messages,
                        onClearHistory = { vm.clearHistory() },
                        modifier = Modifier.weight(1f)
                    )
                    BroTab.SETUP -> SetupScreen(
                        permissions = permissions,
                        preferences = prefs,
                        onRequestMic = { micOnlyLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        onRequestPostNotif = {
                            if (Build.VERSION.SDK_INT >= 33) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onRequestCall = { callLauncher.launch(Manifest.permission.CALL_PHONE) },
                        onRequestContacts = { contactsLauncher.launch(Manifest.permission.READ_CONTACTS) },
                        onOpenNotificationListener = { vm.openNotificationListenerSettings() },
                        onOpenAppInfo = { vm.openAppInfoSettings() },
                        onOpenBackgroundPermissions = { vm.openBackgroundPermissionSettings() },
                        onOpenNetworkSettings = { vm.openNetworkSettings() },
                        onToggleTts = { vm.setTtsEnabled(it) },
                        onToggleNaturalVoice = { vm.setNaturalVoiceEnabled(it) },
                        onToggleHandsFree = { vm.setHandsFreeWakeEnabled(it) },
                        onSelectGeminiVoice = { vm.setGeminiVoiceName(it) },
                        onSpeechRateChange = { vm.setSpeechRate(it) },
                        onSelectLanguage = { vm.setLanguageMode(it) },
                        onToggleSimLock = { vm.setSimulateLockGuard(it) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}
