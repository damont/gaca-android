package dev.monts.gaca.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.monts.gaca.di.AppContainer
import dev.monts.gaca.ui.setup.SetupScreen
import dev.monts.gaca.ui.setup.rememberSetupViewModel
import dev.monts.gaca.util.SetupLink
import dev.monts.gaca.ui.artifact.ArtifactViewModel
import dev.monts.gaca.ui.artifact.ArtifactViewScreen
import dev.monts.gaca.ui.artifact.ArtifactsScreen
import dev.monts.gaca.ui.artifact.ArtifactsViewModel
import dev.monts.gaca.ui.artifact.PublishViewModel
import dev.monts.gaca.ui.artifact.ShareViewModel
import dev.monts.gaca.ui.common.ArtifactLinkEnv
import dev.monts.gaca.ui.common.LocalArtifactLinks
import dev.monts.gaca.ui.automations.AutomationDetailScreen
import dev.monts.gaca.ui.automations.AutomationDetailViewModel
import dev.monts.gaca.ui.automations.AutomationsScreen
import dev.monts.gaca.ui.automations.AutomationsViewModel
import dev.monts.gaca.ui.chat.ChatHomeScreen
import dev.monts.gaca.ui.chat.ChatHomeViewModel
import dev.monts.gaca.ui.chat.ChatListScreen
import dev.monts.gaca.ui.chat.ChatListViewModel
import dev.monts.gaca.ui.chatthread.ChatThreadScreen
import dev.monts.gaca.ui.chatthread.ChatThreadViewModel
import dev.monts.gaca.ui.crewdetail.CrewDetailScreen
import dev.monts.gaca.ui.crewdetail.CrewDetailViewModel
import dev.monts.gaca.ui.daily.DailyScreen
import dev.monts.gaca.ui.daily.DailyViewModel
import dev.monts.gaca.ui.detail.AlertDetailScreen
import dev.monts.gaca.ui.detail.AlertDetailViewModel
import dev.monts.gaca.ui.inbox.InboxScreen
import dev.monts.gaca.ui.inbox.InboxViewModel
import dev.monts.gaca.ui.newdelegation.NewDelegationScreen
import dev.monts.gaca.ui.newdelegation.NewDelegationViewModel
import dev.monts.gaca.ui.join.JoinScreen
import dev.monts.gaca.ui.join.JoinViewModel
import dev.monts.gaca.ui.settings.CloudLinkViewModel
import dev.monts.gaca.ui.settings.SettingsScreen
import dev.monts.gaca.ui.settings.SettingsViewModel
import dev.monts.gaca.ui.theme.ChipBackground
import dev.monts.gaca.ui.theme.HeaderAccent
import dev.monts.gaca.ui.theme.OnAccent
import dev.monts.gaca.ui.theme.PageBackground
import dev.monts.gaca.ui.theme.TextSecondary

private const val ROUTE_LOGIN = "login"
private const val ROUTE_DAILY = "daily"
private const val ROUTE_INBOX = "inbox"
private const val ROUTE_CHAT = "chat"
private const val ROUTE_CHAT_HISTORY = "chat-history"
private const val ROUTE_AUTOMATIONS = "automations"
private const val ROUTE_AUTOMATION = "automation/{crew}/{id}"
private const val ROUTE_ARTIFACTS = "artifacts"
private const val ROUTE_ARTIFACT = "artifact/{artifactId}"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_JOIN = "join"
private const val ROUTE_CREW_DETAIL = "crew/{name}"
private const val ROUTE_DETAIL = "detail/{alertId}"
private const val ROUTE_NEW_DELEGATION = "new-delegation"
private const val ROUTE_CHAT_THREAD = "chat-thread/{sessionId}?prefill={prefill}&voice={voice}"

/** The three daily destinations — Settings stays a top-corner icon everywhere
 * else, it's not one of these (per BUILD_NEXT.md Slice 4). */
private data class BottomNavTab(val route: String, val label: String, val icon: ImageVector)

private val bottomNavTabs = listOf(
    BottomNavTab(ROUTE_CHAT, "Chat", Icons.AutoMirrored.Filled.Chat),
    BottomNavTab(ROUTE_DAILY, "Today", Icons.Filled.WbSunny),
    BottomNavTab(ROUTE_INBOX, "Alerts", Icons.Filled.Notifications),
    BottomNavTab(ROUTE_ARTIFACTS, "Artifacts", Icons.Filled.Dashboard),
    BottomNavTab(ROUTE_AUTOMATIONS, "Automations", Icons.Filled.Schedule),
)

@Composable
fun GacaNavHost(
    container: AppContainer,
    pendingAlertId: String? = null,
    onPendingAlertConsumed: () -> Unit = {},
    pendingSessionId: String? = null,
    onPendingSessionConsumed: () -> Unit = {},
    pendingArtifactId: String? = null,
    onPendingArtifactConsumed: () -> Unit = {},
    pendingSetupLink: SetupLink? = null,
    onPendingSetupConsumed: () -> Unit = {},
    pendingJoinLink: String? = null,
    onPendingJoinConsumed: () -> Unit = {},
) {
    val authState by container.authRepository.state.collectAsState()

    LaunchedEffect(Unit) { container.authRepository.restoreSession() }

    // Keep this device's FCM token current whenever a session becomes active —
    // both a fresh sign-in and an already-authenticated restore at app start.
    LaunchedEffect(authState.user != null) {
        if (authState.user != null) {
            container.pushRepository.registerCurrentToken()
        }
    }

    if (authState.loading) {
        Box(Modifier.fillMaxSize().background(PageBackground), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = HeaderAccent)
        }
        return
    }

    val navController = rememberNavController()
    var hasSeenUser by remember { mutableStateOf(authState.user != null) }

    LaunchedEffect(authState.user) {
        if (authState.user != null) {
            // Fresh sign-in while sitting on the login screen — hasSeenUser was
            // still false, so this is the transition into a session, not the
            // one restoreSession() already resolved before NavHost's
            // startDestination was picked.
            if (!hasSeenUser) {
                navController.navigate(ROUTE_CHAT) { popUpTo(0) { inclusive = true } }
            }
            hasSeenUser = true
        } else if (hasSeenUser) {
            hasSeenUser = false
            navController.navigate(ROUTE_LOGIN) { popUpTo(0) { inclusive = true } }
        }
    }

    // A notification tap delivers the alert id here (from MainActivity's
    // intent extras, both the cold-start and already-running/singleTask
    // cases). Only act on it once we're actually signed in and past the
    // splash — jumping straight to a detail screen the moment it's safe to.
    LaunchedEffect(pendingAlertId, authState.user) {
        if (pendingAlertId != null && authState.user != null) {
            navController.navigate("detail/$pendingAlertId")
            onPendingAlertConsumed()
        }
    }

    // Same idea for a chat-reply notification: open that thread once we're signed in.
    LaunchedEffect(pendingSessionId, authState.user) {
        if (pendingSessionId != null && authState.user != null) {
            navController.navigate("chat-thread/$pendingSessionId")
            onPendingSessionConsumed()
        }
    }

    // A gaca://artifact/<id> link from outside the app (a notification, another app).
    LaunchedEffect(pendingArtifactId, authState.user) {
        if (pendingArtifactId != null && authState.user != null) {
            navController.navigate("artifact/$pendingArtifactId")
            onPendingArtifactConsumed()
        }
    }

    // A gaca://join/<token> link: open "Add a shared page" with it. The token stays out of the route (and so out of any
    // navigation logging); it is handed over through this state and cleared as soon as the screen has taken it.
    var joinLink by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingJoinLink, authState.user) {
        if (pendingJoinLink != null && authState.user != null) {
            joinLink = pendingJoinLink
            navController.navigate(ROUTE_JOIN) { launchSingleTop = true }
            onPendingJoinConsumed()
        }
    }

    val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route

    // Lets any screen show a tappable "open this page" chip without being wired to navigation.
    val artifactLinks = remember(navController, container) {
        ArtifactLinkEnv(
            open = { id -> navController.navigate("artifact/$id") },
            titleOf = { id -> container.artifactRepository.title(id) },
        )
    }

    CompositionLocalProvider(LocalArtifactLinks provides artifactLinks) {
    NavHost(
        navController = navController,
        startDestination = if (authState.user != null) ROUTE_CHAT else ROUTE_LOGIN,
    ) {
        composable(ROUTE_LOGIN) {
            // Signed out (this phone was unpaired from the server): pair again.
            val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as dev.monts.gaca.GacaApp
            val vm = rememberSetupViewModel(app, container, initialAddress = container.serverAddress)
            LaunchedEffect(pendingSetupLink) {
                if (pendingSetupLink != null) {
                    vm.applyLink(pendingSetupLink)
                    onPendingSetupConsumed()
                }
            }
            SetupScreen(vm)
        }
        composable(ROUTE_DAILY) {
            val vm = viewModel<DailyViewModel>(
                factory = viewModelFactory { initializer { DailyViewModel(container.briefingRepository, container.automationsRepository) } },
            )
            TabbedScreen(navController, currentRoute) {
                DailyScreen(
                    viewModel = vm,
                    onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                    onOpenAutomation = { crew, id -> navController.navigate("automation/${android.net.Uri.encode(crew)}/${android.net.Uri.encode(id)}") },
                    onOpenAutomations = {
                        navController.navigate(ROUTE_AUTOMATIONS) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                )
            }
        }
        composable(ROUTE_INBOX) {
            val vm = viewModel<InboxViewModel>(
                factory = viewModelFactory {
                    initializer { InboxViewModel(container.alertsRepository, container.authRepository) }
                },
            )
            TabbedScreen(navController, currentRoute) {
                InboxScreen(
                    viewModel = vm,
                    onOpenAlert = { id -> navController.navigate("detail/$id") },
                    onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                    onNewDelegation = { navController.navigate(ROUTE_NEW_DELEGATION) },
                )
            }
        }
        composable(ROUTE_CHAT) {
            val vm = viewModel<ChatHomeViewModel>(
                factory = viewModelFactory {
                    initializer { ChatHomeViewModel(container.sessionsRepository, container.authRepository, container.skillsRepository) }
                },
            )
            TabbedScreen(navController, currentRoute) {
                ChatHomeScreen(
                    vm,
                    onOpenThread = { sessionId -> navController.navigate("chat-thread/$sessionId") },
                    onOpenVoiceThread = { sessionId -> navController.navigate("chat-thread/$sessionId?voice=true") },
                    onOpenHistory = { navController.navigate(ROUTE_CHAT_HISTORY) },
                    onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                )
            }
        }
        composable(ROUTE_CHAT_HISTORY) {
            val vm = viewModel<ChatListViewModel>(
                factory = viewModelFactory {
                    initializer { ChatListViewModel(container.sessionsRepository, container.authRepository) }
                },
            )
            ChatListScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() },
                onOpenThread = { sessionId -> navController.navigate("chat-thread/$sessionId") },
            )
        }
        composable(ROUTE_ARTIFACTS) {
            val vm = viewModel<ArtifactsViewModel>(
                factory = viewModelFactory { initializer { ArtifactsViewModel(container.artifactRepository, container.templatesRepository, container.homeRepository) } },
            )
            LaunchedEffect(Unit) { vm.refresh() } // pages may have been made or changed since last visit
            TabbedScreen(navController, currentRoute) {
                ArtifactsScreen(
                    viewModel = vm,
                    onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                    onOpenArtifact = { id -> navController.navigate("artifact/$id") },
                    onJoinWithLink = { navController.navigate(ROUTE_JOIN) },
                    publishFactory = { artifact ->
                        viewModelFactory {
                            initializer {
                                PublishViewModel(artifact.id, artifact.title, artifact.publishedTemplateId != null, container.publishRepository, container.cloudLinkRepository, vm::refresh)
                            }
                        }
                    },
                    shareFactory = { artifact ->
                        viewModelFactory {
                            initializer {
                                ShareViewModel(artifact.id, artifact.title, artifact.home, container.shareRepository, container.cloudLinkRepository, vm::refresh)
                            }
                        }
                    },
                )
            }
        }
        composable(
            ROUTE_ARTIFACT,
            arguments = listOf(navArgument("artifactId") { type = NavType.StringType }),
        ) { backStackEntry ->
            val artifactId = backStackEntry.arguments?.getString("artifactId").orEmpty()
            val vm = viewModel<ArtifactViewModel>(
                factory = viewModelFactory {
                    initializer { ArtifactViewModel(artifactId, container.artifactRepository, container.sessionsRepository) }
                },
            )
            ArtifactViewScreen(
                viewModel = vm,
                repo = container.artifactRepository,
                onBack = { navController.popBackStack() },
                onOpenChat = { sessionId, prefill ->
                    navController.navigate("chat-thread/$sessionId?prefill=${android.net.Uri.encode(prefill)}")
                },
            )
        }
        composable(ROUTE_JOIN) {
            val vm = viewModel<JoinViewModel>(
                factory = viewModelFactory { initializer { JoinViewModel(container.joinRepository) } },
            )
            LaunchedEffect(joinLink) {
                joinLink?.let { vm.useLink(it); joinLink = null }
            }
            JoinScreen(
                vm,
                onBack = { navController.popBackStack() },
                onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                onOpenArtifact = { id -> navController.navigate("artifact/$id") { popUpTo(ROUTE_JOIN) { inclusive = true } } },
            )
        }
        composable(ROUTE_AUTOMATIONS) {
            val vm = viewModel<AutomationsViewModel>(
                factory = viewModelFactory { initializer { AutomationsViewModel(container.automationsRepository) } },
            )
            LaunchedEffect(Unit) { vm.refresh() } // jobs run on their own; look again each visit
            TabbedScreen(navController, currentRoute) {
                AutomationsScreen(
                    viewModel = vm,
                    onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                    onOpenAutomation = { crew, id -> navController.navigate("automation/${android.net.Uri.encode(crew)}/${android.net.Uri.encode(id)}") },
                )
            }
        }
        composable(
            ROUTE_AUTOMATION,
            arguments = listOf(
                navArgument("crew") { type = NavType.StringType },
                navArgument("id") { type = NavType.StringType },
            ),
        ) { backStackEntry ->
            val crew = backStackEntry.arguments?.getString("crew").orEmpty()
            val id = backStackEntry.arguments?.getString("id").orEmpty()
            val vm = viewModel<AutomationDetailViewModel>(
                factory = viewModelFactory {
                    initializer { AutomationDetailViewModel(crew, id, container.automationsRepository, container.sessionsRepository) }
                },
            )
            AutomationDetailScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() },
                onOpenThread = { sessionId, prefill ->
                    navController.navigate("chat-thread/$sessionId?prefill=${android.net.Uri.encode(prefill)}")
                },
            )
        }
        composable(
            ROUTE_CHAT_THREAD,
            arguments = listOf(
                navArgument("sessionId") { type = NavType.StringType },
                navArgument("prefill") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("voice") {
                    type = NavType.BoolType
                    defaultValue = false
                },
            ),
        ) { backStackEntry ->
            val sessionId = backStackEntry.arguments?.getString("sessionId").orEmpty()
            val prefill = backStackEntry.arguments?.getString("prefill")
            val startVoice = backStackEntry.arguments?.getBoolean("voice") ?: false
            val vm = viewModel<ChatThreadViewModel>(
                factory = viewModelFactory {
                    initializer {
                        ChatThreadViewModel(
                            sessionId,
                            container.sessionsRepository,
                            container.authRepository,
                            container.alertsRepository,
                            container.skillsRepository,
                            container.remindersRepository,
                            initialMessageText = prefill,
                        )
                    }
                },
            )
            ChatThreadScreen(
                vm,
                onBack = { navController.popBackStack() },
                onOpenAlert = { alertId -> navController.navigate("detail/$alertId") },
                onOpenCrew = { name -> navController.navigate("crew/${android.net.Uri.encode(name)}") },
                startVoice = startVoice,
            )
        }
        composable(
            ROUTE_CREW_DETAIL,
            arguments = listOf(navArgument("name") { type = NavType.StringType }),
        ) { backStackEntry ->
            val crewName = backStackEntry.arguments?.getString("name").orEmpty()
            val vm = viewModel<CrewDetailViewModel>(
                factory = viewModelFactory {
                    initializer { CrewDetailViewModel(crewName, container.crewProfileRepository, container.sessionsRepository) }
                },
            )
            CrewDetailScreen(
                vm,
                onBack = { navController.popBackStack() },
                onOpenThread = { sessionId, prefill ->
                    navController.navigate("chat-thread/$sessionId?prefill=${android.net.Uri.encode(prefill)}")
                },
            )
        }
        composable(
            ROUTE_DETAIL,
            arguments = listOf(navArgument("alertId") { type = NavType.StringType }),
        ) { backStackEntry ->
            val alertId = backStackEntry.arguments?.getString("alertId").orEmpty()
            val vm = viewModel<AlertDetailViewModel>(
                factory = viewModelFactory {
                    initializer { AlertDetailViewModel(alertId, container.alertsRepository, container.authRepository, container.remindersRepository) }
                },
            )
            AlertDetailScreen(
                vm,
                onBack = { navController.popBackStack() },
                // Taking it to chat closes the alert (the API's call), so Back from the chat
                // should land in the inbox, not on a finished alert: pop the detail screen.
                onOpenChat = { sessionId, draft ->
                    val route = if (draft.isNullOrBlank()) {
                        "chat-thread/$sessionId"
                    } else {
                        "chat-thread/$sessionId?prefill=${android.net.Uri.encode(draft)}"
                    }
                    navController.navigate(route) { popUpTo(ROUTE_DETAIL) { inclusive = true } }
                },
            )
        }
        composable(ROUTE_NEW_DELEGATION) {
            val vm = viewModel<NewDelegationViewModel>(
                factory = viewModelFactory {
                    initializer { NewDelegationViewModel(container.alertsRepository, container.authRepository) }
                },
            )
            NewDelegationScreen(vm, onBack = { navController.popBackStack() })
        }
        composable(ROUTE_SETTINGS) {
            val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
            val vm = viewModel<SettingsViewModel>(
                factory = viewModelFactory {
                    initializer { SettingsViewModel(container.settingsStore, container.authRepository, container.pushRepository, container.heartbeatRepository) {
                        (appContext as dev.monts.gaca.GacaApp).reconfigure()
                    } }
                },
            )
            val cloudLinkVm = viewModel<CloudLinkViewModel>(
                factory = viewModelFactory { initializer { CloudLinkViewModel(container.cloudLinkRepository) } },
            )
            SettingsScreen(
                vm,
                cloudLinkVm,
                onBack = { navController.popBackStack() },
                onOpenCrew = { name -> navController.navigate("crew/${android.net.Uri.encode(name)}") },
            )
        }
    }
    }
}

/** Wraps one of the three daily destinations with the shared bottom nav bar —
 * Settings, the alert detail drill-down, new-delegation, and the chat thread
 * all render full-screen instead, same as the design canvas shows them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TabbedScreen(navController: NavHostController, currentRoute: String?, content: @Composable () -> Unit) {
    // The keyboard covers the bar anyway; keeping it in the layout would make a screen's own
    // keyboard padding double-count the bar's height and squeeze the content.
    val imeVisible = WindowInsets.isImeVisible
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) { content() }
        if (!imeVisible) GacaBottomNavBar(navController, currentRoute)
    }
}

@Composable
private fun GacaBottomNavBar(navController: NavHostController, currentRoute: String?) {
    NavigationBar(containerColor = OnAccent) {
        bottomNavTabs.forEach { tab ->
            NavigationBarItem(
                selected = currentRoute == tab.route,
                onClick = {
                    if (currentRoute != tab.route) {
                        navController.navigate(tab.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                },
                icon = { Icon(tab.icon, contentDescription = tab.label) },
                label = { Text(tab.label, fontSize = 11.sp, maxLines = 1) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = HeaderAccent,
                    selectedTextColor = HeaderAccent,
                    unselectedIconColor = TextSecondary,
                    unselectedTextColor = TextSecondary,
                    indicatorColor = ChipBackground,
                ),
            )
        }
    }
}
