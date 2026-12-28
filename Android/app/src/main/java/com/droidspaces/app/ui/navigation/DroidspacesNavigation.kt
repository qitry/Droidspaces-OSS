package com.droidspaces.app.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.droidspaces.app.util.PreferencesManager
import com.droidspaces.app.util.RootChecker
import com.droidspaces.app.util.RootStatus
import com.droidspaces.app.util.Constants
import com.droidspaces.app.util.AnimationUtils
import com.droidspaces.app.ui.screen.InstallationScreen
import com.droidspaces.app.ui.screen.ContainersScreen
import com.droidspaces.app.ui.screen.RootCheckScreen
import com.droidspaces.app.ui.screen.SettingsScreen
import com.droidspaces.app.ui.screen.RequirementsScreen
import com.droidspaces.app.ui.screen.AutoBootPriorityScreen
import com.droidspaces.app.ui.screen.AppearanceScreen
import com.droidspaces.app.ui.screen.TerminalAppearanceScreen
import com.droidspaces.app.ui.screen.WelcomeScreen
import com.droidspaces.app.ui.screen.ContainerNameScreen
import com.droidspaces.app.ui.screen.RecommendedConfigScreen
import com.droidspaces.app.ui.screen.SparseImageConfigScreen
import com.droidspaces.app.ui.screen.ContainerConfigScreen
import com.droidspaces.app.ui.screen.InstallationSummaryScreen
import com.droidspaces.app.ui.screen.InstallationProgressScreen
import com.droidspaces.app.ui.screen.EditContainerScreen
import com.droidspaces.app.ui.screen.ContainerDetailsScreen
import com.droidspaces.app.ui.screen.SystemdScreen
import com.droidspaces.app.ui.screen.UnitDetailScreen
import com.droidspaces.app.ui.screen.OverrideEditorScreen
import com.droidspaces.app.ui.screen.ProcdScreen
import com.droidspaces.app.ui.screen.OpenRCScreen
import com.droidspaces.app.ui.screen.RunitScreen
import com.droidspaces.app.ui.screen.ContainerTerminalScreen
import com.droidspaces.app.ui.viewmodel.ContainerInstallationViewModel
import com.droidspaces.app.ui.viewmodel.ContainerViewModel
import com.droidspaces.app.ui.viewmodel.SystemStatsViewModel
import com.droidspaces.app.util.ContainerManager
import com.droidspaces.app.util.FilePickerUtils
import com.droidspaces.app.ui.util.FullScreenLoading
import com.droidspaces.app.ui.util.LoadingSize
import com.droidspaces.app.R
import androidx.lifecycle.viewmodel.compose.viewModel
import com.droidspaces.app.ui.viewmodel.AppStateViewModel
import android.net.Uri
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.droidspaces.app.ui.screen.JournaldScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Sealed class representing all navigation destinations.
 * Simplified to remove skipRefresh parameter - state is now managed by ViewModel.
 */
sealed class Screen(val route: String) {
    data object Welcome : Screen("welcome")
    data object RootCheck : Screen("rootcheck")
    data object Installation : Screen("installation")
    data object Home : Screen("home?fromInstallation={fromInstallation}") {
        fun createRoute(fromInstallation: Boolean = false) = "home?fromInstallation=$fromInstallation"
    }
    data object Appearance : Screen("appearance")
    data object Settings : Screen("settings")
    data object Requirements : Screen("requirements")
    data object AutoBootPriority : Screen("auto_boot_priority")
    data object TerminalAppearance : Screen("terminal_appearance")

    // Container installation wizard screens
    data object ContainerName : Screen("container_name/{tarballUri}") {
        fun createRoute(tarballUri: String) = "container_name/${Uri.encode(tarballUri)}"
    }
    data object SparseImageConfig : Screen("sparse_image_config")
    data object RecommendedConfig : Screen("recommended_config")
    data object ContainerConfig : Screen("container_config")
    data object InstallationSummary : Screen("installation_summary")
    data object InstallationProgress : Screen("installation_progress")

    // Container editing screen
    data object EditContainer : Screen("edit_container/{containerName}") {
        fun createRoute(containerName: String) = "edit_container/${Uri.encode(containerName)}"
    }

    // Container management screens
    data object ContainerDetails : Screen("container_details/{containerName}") {
        fun createRoute(containerName: String) = "container_details/${Uri.encode(containerName)}"
    }
    data object Systemd : Screen("systemd/{containerName}") {
        fun createRoute(containerName: String) = "systemd/${Uri.encode(containerName)}"
    }
    data object JournaldDump : Screen("journald-dump/{containerName}/{unitName}") {
        fun createRoute(containerName: String, unitName: String) =
            "journald-dump/${Uri.encode(containerName)}/${Uri.encode(unitName)}"
    }
    data object UnitDetail : Screen("unit-detail/{containerName}/{unitName}") {
        fun createRoute(containerName: String, unitName: String) =
            "unit-detail/${Uri.encode(containerName)}/${Uri.encode(unitName)}"
    }
    data object OverrideEditor : Screen("unit-override/{containerName}/{unitName}") {
        fun createRoute(containerName: String, unitName: String) =
            "unit-override/${Uri.encode(containerName)}/${Uri.encode(unitName)}"
    }
    data object Procd : Screen("procd/{containerName}") {
        fun createRoute(containerName: String) = "procd/${Uri.encode(containerName)}"
    }
    data object OpenRC : Screen("openrc/{containerName}") {
        fun createRoute(containerName: String) = "openrc/${Uri.encode(containerName)}"
    }
    data object Runit : Screen("runit/{containerName}") {
        fun createRoute(containerName: String) = "runit/${Uri.encode(containerName)}"
    }

    data object Terminal : Screen("terminal/{containerName}") {
        fun createRoute(containerName: String) = "terminal/${Uri.encode(containerName)}"
    }
}

/**
 * Resolve the install-wizard [ContainerInstallationViewModel] scoped to the first
 * wizard screen's back-stack entry (so all wizard steps share one instance),
 * falling back to the current entry if that route isn't on the stack.
 */
@Composable
private fun wizardScopedViewModel(
    navController: NavHostController,
    backStackEntry: NavBackStackEntry
): ContainerInstallationViewModel = viewModel(
    remember(backStackEntry) {
        runCatching { navController.getBackStackEntry(Screen.ContainerName.route) }
            .getOrElse { backStackEntry }
    }
)

@Composable
private fun SharedTransitionScope.distroMotion(name: String, page: AnimatedVisibilityScope): Modifier =
    Modifier.sharedElement(
        rememberSharedContentState("distro:$name"), page,
        boundsTransform = { _, _ -> AnimationUtils.slowSpec() }
    )

@Composable
fun DroidspacesNavigation(
    navController: NavHostController = rememberNavController(),
    onContentReady: () -> Unit = {},
    pendingShortcut: String? = null,
    onShortcutHandled: () -> Unit = {}
) = SharedTransitionLayout {
    val shared = this
    val context = LocalContext.current
    val prefsManager = remember { PreferencesManager.getInstance(context) }

    // Composed inside setContent, so the store owner is the activity and these outlive
    // every screen.
    val sharedContainerViewModel: ContainerViewModel = viewModel()
    val sharedStats: SystemStatsViewModel = viewModel()
    val sharedAppStateViewModel: AppStateViewModel = viewModel()

    // Determine initial destination immediately (synchronous read)
    val initialDestination = remember(prefsManager) {
        if (prefsManager.isSetupCompleted) Screen.Home.route else Screen.Welcome.route
    }

    var rootStatus by remember { mutableStateOf<RootStatus?>(null) }

    // Signal content ready and check root in background if needed
    LaunchedEffect(Unit) {
        onContentReady()
        if (prefsManager.isSetupCompleted && prefsManager.rootChecked) {
            launch(Dispatchers.IO) {
                rootStatus = RootChecker.checkRootAccess()
            }
        }
    }

    // Existing pinned Panel shortcuts now open the same container list.
    // Ignored until onboarding is complete so we never deep-link past setup.
    LaunchedEffect(pendingShortcut) {
        val shortcut = pendingShortcut ?: return@LaunchedEffect
        if (prefsManager.isSetupCompleted) {
            when {
                // Tap on a "download complete" notification, carries the tarball's URI
                shortcut.startsWith("install:") -> navController.navigate(
                    Screen.ContainerName.createRoute(shortcut.removePrefix("install:"))
                ) {
                    popUpTo(Screen.Home.route) { inclusive = false }
                    launchSingleTop = true
                }
                shortcut == "settings" -> navController.navigate(Screen.Settings.route) {
                    popUpTo(Screen.Home.route) { inclusive = false }
                    launchSingleTop = true
                }
                shortcut == "containers" || shortcut == "panel" -> {
                    navController.navigate(Screen.Home.createRoute()) {
                        popUpTo(Screen.Home.route) { inclusive = false }
                        launchSingleTop = true
                    }
                }
            }
        }
        onShortcutHandled()
    }

    // Child pages travel farther than their parents. Start/End also mirror the path in RTL.
    val forward = AnimatedContentTransitionScope.SlideDirection.Start
    val back = AnimatedContentTransitionScope.SlideDirection.End
    val defaultEnterTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        slideIntoContainer(forward, AnimationUtils.slowSpec()) { it / 6 } + fadeIn(AnimationUtils.mediumSpec())
    }
    val defaultExitTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        slideOutOfContainer(forward, AnimationUtils.mediumSpec()) { it / 12 } + fadeOut(AnimationUtils.fastSpec())
    }
    val returnTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        slideIntoContainer(back, AnimationUtils.mediumSpec()) { it / 12 } + fadeIn(AnimationUtils.mediumSpec())
    }
    val leaveTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        slideOutOfContainer(back, AnimationUtils.mediumSpec()) { it / 6 } + fadeOut(AnimationUtils.fastSpec())
    }

    val setupEnterTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        fadeIn(animationSpec = AnimationUtils.mediumSpec())
    }
    val setupExitTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        fadeOut(animationSpec = AnimationUtils.mediumSpec())
    }

    // Home grows in over a finished installer, backend or container, so landing there
    // reads as arriving somewhere rather than the installer being torn away.
    val installers = setOf(Screen.Installation.route, Screen.InstallationProgress.route)
    val homeEnterTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        if (initialState.destination.route in installers) {
            scaleIn(initialScale = 0.9f, animationSpec = AnimationUtils.mediumSpec()) +
                fadeIn(animationSpec = AnimationUtils.mediumSpec())
        } else {
            returnTransition()
        }
    }

    NavHost(
        navController = navController,
        startDestination = initialDestination,
        enterTransition = defaultEnterTransition,
        exitTransition = defaultExitTransition,
        popEnterTransition = returnTransition,
        popExitTransition = leaveTransition
    ) {
        // Register before the content so draft editors and other nested handlers get first refusal.
        fun page(
            screen: Screen,
            afterBack: () -> Unit = {},
            content: @Composable AnimatedContentScope.(NavBackStackEntry, () -> Unit) -> Unit
        ) {
            composable(screen.route) { entry ->
                val goBack: () -> Unit = {
                    // A second press or a late callback from a departing page must not pop its parent.
                    if (navController.currentBackStackEntry === entry && navController.previousBackStackEntry != null) {
                        if (navController.popBackStack()) afterBack()
                    }
                }
                BackHandler(enabled = transition.targetState == EnterExitState.Visible, onBack = goBack)
                content(entry, goBack)
            }
        }

        composable(
            route = Screen.Welcome.route,
            enterTransition = setupEnterTransition,
            exitTransition = setupExitTransition
        ) {
            WelcomeScreen(
                onNavigateToRootCheck = {
                    navController.navigate(Screen.RootCheck.route)
                }
            )
        }

        composable(
            route = Screen.RootCheck.route,
            enterTransition = setupEnterTransition,
            exitTransition = setupExitTransition
        ) {
            RootCheckScreen(
                rootStatus = rootStatus,
                onRootCheck = { status ->
                    rootStatus = status
                    prefsManager.rootChecked = true
                },
                onNavigateToInstallation = {
                    navController.navigate(Screen.Installation.route)
                },
                onSkip = {
                    prefsManager.isSetupCompleted = true
                    navController.navigate(Screen.Home.route) {
                        popUpTo(Screen.Welcome.route) { inclusive = true }
                    }
                }
            )
        }

        composable(
            route = Screen.Installation.route,
            enterTransition = setupEnterTransition,
            // Home scales in over this screen, so the result hero has to be gone before
            // the new screen has settled or the two cross-paint; the fast spec does that.
            exitTransition = { fadeOut(animationSpec = AnimationUtils.fastSpec()) }
        ) {
            InstallationScreen(
                appStateViewModel = sharedAppStateViewModel,
                onInstallationComplete = {
                    prefsManager.isSetupCompleted = true

                    // Navigate to home with fromInstallation=true to trigger refresh
                    val isFromSetup = navController.previousBackStackEntry?.destination?.route == Screen.RootCheck.route
                    navController.navigate(Screen.Home.createRoute(fromInstallation = true)) {
                        if (isFromSetup) {
                            popUpTo(Screen.Welcome.route) { inclusive = true }
                        } else {
                            popUpTo(Screen.Home.route) { inclusive = true }
                        }
                    }
                }
            )
        }

        composable(
            route = Screen.Home.route,
            arguments = listOf(
                navArgument("fromInstallation") {
                    type = NavType.BoolType
                    defaultValue = false
                }
            ),
            enterTransition = homeEnterTransition,
            popEnterTransition = homeEnterTransition,
        ) { backStackEntry ->
            val fromInstallation = backStackEntry.arguments?.getBoolean("fromInstallation") ?: false

            ContainersScreen(
                distroMotion = { name -> shared.distroMotion(name, this) },
                stats = sharedStats,
                appStateViewModel = sharedAppStateViewModel,
                containerViewModel = sharedContainerViewModel,
                fromInstallation = fromInstallation,
                onNavigateToSettings = {
                    navController.navigate(Screen.Settings.route)
                },
                onNavigateToInstallation = {
                    navController.navigate(Screen.Installation.route)
                },
                onNavigateToContainerInstallation = { uri ->
                    navController.navigate(Screen.ContainerName.createRoute(uri.toString()))
                },
                onNavigateToEditContainer = { containerName ->
                    navController.navigate(Screen.EditContainer.createRoute(containerName))
                },
                onNavigateToContainerDetails = { containerName ->
                    navController.navigate(Screen.ContainerDetails.createRoute(containerName))
                },
                onNavigateToTerminal = { containerName ->
                    navController.navigate(Screen.Terminal.createRoute(containerName))
                }
            )
        }

        // Container installation wizard screens
        page(Screen.ContainerName) { backStackEntry, goBack ->
            val viewModel: ContainerInstallationViewModel = viewModel(backStackEntry)
            val tarballUriString = backStackEntry.arguments?.getString("tarballUri") ?: ""
            val tarballUri = Uri.parse(tarballUriString)

            LaunchedEffect(tarballUri) {
                viewModel.setTarball(context, tarballUri)
            }

            // ContainerNameScreen only reads its initial values once, so hold it until
            // the archive has been checked for settings to prefill.
            if (viewModel.readingRecommendation) {
                FullScreenLoading(context.getString(R.string.rootfs_config_loading))
            } else {
                ContainerNameScreen(
                    initialName = viewModel.containerName,
                    initialHostname = viewModel.hostname,
                    recommendationNotice = viewModel.recommendationNotice,
                    existingContainerNames = sharedContainerViewModel.containerList.map { it.name },
                    onNext = { name, hostname ->
                        viewModel.setName(name, hostname)
                        navController.navigate(
                            if (viewModel.recommendationLoaded) Screen.RecommendedConfig.route
                            else Screen.ContainerConfig.route
                        )
                    },
                    onClose = goBack
                )
            }
        }

        page(Screen.RecommendedConfig) { _, goBack ->
            RecommendedConfigScreen(
                onNext = { navController.navigate(Screen.ContainerConfig.route) },
                onBack = goBack
            )
        }

        page(Screen.ContainerConfig) { backStackEntry, goBack ->
            val viewModel = wizardScopedViewModel(navController, backStackEntry)

            ContainerConfigScreen(
                initialState = viewModel.configState,
                containerName = viewModel.containerName,
                installedContainers = sharedContainerViewModel.containerList,
                onNext = { state ->
                    viewModel.setConfig(state)
                    navController.navigate(Screen.SparseImageConfig.route)
                },
                onBack = goBack
            )
        }

        page(Screen.SparseImageConfig) { backStackEntry, goBack ->
            val viewModel = wizardScopedViewModel(navController, backStackEntry)

            SparseImageConfigScreen(
                initialUseSparseImage = viewModel.useSparseImage,
                initialSizeGB = viewModel.sparseImageSizeGB,
                initialStorageDir = viewModel.storageDir,
                onNext = { useSparseImage, sizeGB, storageDir ->
                    viewModel.setSparseImageConfig(useSparseImage, sizeGB, storageDir)
                    navController.navigate(Screen.InstallationSummary.route)
                },
                onBack = goBack
            )
        }

        page(Screen.InstallationSummary) { backStackEntry, goBack ->
            val viewModel = wizardScopedViewModel(navController, backStackEntry)
            val config = viewModel.buildConfig()
            val tarballUri = viewModel.tarballUri
            val ctx = LocalContext.current

            if (config != null && tarballUri != null) {
                // Extract filename from URI using FilePickerUtils (handles recent files properly)
                var tarballName by remember { mutableStateOf<String?>(null) }

                LaunchedEffect(tarballUri) {
                    tarballName = FilePickerUtils.getFileName(ctx, tarballUri) ?: "container.tar.gz"
                }

                // Show loading while extracting filename
                if (tarballName == null) {
                    FullScreenLoading()
                } else {
                    InstallationSummaryScreen(
                        config = config,
                        tarballName = tarballName!!,
                        onInstall = {
                            navController.navigate(Screen.InstallationProgress.route)
                        },
                        onBack = goBack
                    )
                }
            } else {
                // Error state - navigate back
                LaunchedEffect(Unit) {
                    navController.popBackStack(Screen.Home.route, false)
                }
            }
        }

        composable(Screen.InstallationProgress.route) { backStackEntry ->
            val viewModel = wizardScopedViewModel(navController, backStackEntry)
            val config = viewModel.buildConfig()
            val tarballUri = viewModel.tarballUri

            if (config != null && tarballUri != null) {
                InstallationProgressScreen(
                    tarballUri = tarballUri,
                    config = config,
                    onSuccess = {
                        viewModel.reset()
                        // Trigger container list refresh before navigating back
                        sharedContainerViewModel.fetchContainerList()
                        navController.popBackStack(Screen.Home.route, false)
                    },
                    onError = {
                        navController.popBackStack(Screen.Home.route, false)
                    }
                )
            } else {
                // Error state - navigate back
                LaunchedEffect(Unit) {
                    navController.popBackStack(Screen.Home.route, false)
                }
            }
        }

        page(Screen.EditContainer) { backStackEntry, goBack ->
            val containerName = backStackEntry.arguments?.getString("containerName") ?: ""
            // Use shared ViewModel to ensure updates are reflected in other screens
            val containerViewModel: ContainerViewModel = sharedContainerViewModel

            var containerInfo by remember { mutableStateOf<com.droidspaces.app.util.ContainerInfo?>(null) }
            var isLoading by remember { mutableStateOf(true) }

            LaunchedEffect(containerName) {
                isLoading = true
                containerInfo = withContext(Dispatchers.IO) {
                    // No answer from the backend leaves the screen, like a container that is gone
                    try { ContainerManager.getContainerInfo(containerName) } catch (e: java.io.IOException) { null }
                }
                isLoading = false
            }

            if (isLoading) {
                FullScreenLoading(size = LoadingSize.Medium)
            } else {
                containerInfo?.let { container ->
                    EditContainerScreen(
                        container = container,
                        containerViewModel = containerViewModel,
                        onBack = goBack
                    )
                } ?: LaunchedEffect(Unit) {
                    goBack()
                }
            }
        }

        page(Screen.Settings) { _, goBack ->
            SettingsScreen(
                appStateViewModel = sharedAppStateViewModel,
                onBack = goBack,
                onNavigateToInstallation = {
                    navController.navigate(Screen.Installation.route)
                },
                onNavigateToRequirements = {
                    navController.navigate(Screen.Requirements.route)
                },
                onNavigateToAutoBootPriority = {
                    navController.navigate(Screen.AutoBootPriority.route)
                },
                onNavigateToAppearance = { navController.navigate(Screen.Appearance.route) },
                onNavigateToTerminalAppearance = {
                    navController.navigate(Screen.TerminalAppearance.route)
                }
            )
        }

        page(Screen.Appearance) { _, goBack ->
            AppearanceScreen(onBack = goBack)
        }

        page(Screen.TerminalAppearance) { _, goBack ->
            TerminalAppearanceScreen(onBack = goBack)
        }

        page(Screen.AutoBootPriority) { _, goBack ->
            AutoBootPriorityScreen(
                containerViewModel = sharedContainerViewModel,
                onBack = goBack
            )
        }

        page(Screen.Requirements) { _, goBack ->
            RequirementsScreen(
                appStateViewModel = sharedAppStateViewModel,
                onNavigateBack = goBack
            )
        }

        page(Screen.ContainerDetails, afterBack = { sharedContainerViewModel.refresh() }) { backStackEntry, goBack ->
            val containerName = backStackEntry.arguments?.getString("containerName") ?: ""
            // Use shared ViewModel to ensure we see updated details
            val containerViewModel: ContainerViewModel = sharedContainerViewModel
            val container = containerViewModel.containerList.find { it.name == containerName }

            container?.let {
                ContainerDetailsScreen(
                    distroMotion = shared.distroMotion(containerName, this),
                    stats = sharedStats,
                    container = it,
                    containerViewModel = sharedContainerViewModel,
                    onEdit = { navController.navigate(Screen.EditContainer.createRoute(containerName)) },
                    onNavigateBack = goBack,
                    onNavigateToServices = { initSystem ->
                        when (initSystem) {
                            com.droidspaces.app.ui.screen.InitSystem.SYSTEMD ->
                                navController.navigate(Screen.Systemd.createRoute(containerName))
                            com.droidspaces.app.ui.screen.InitSystem.PROCD ->
                                navController.navigate(Screen.Procd.createRoute(containerName))
                            com.droidspaces.app.ui.screen.InitSystem.OPENRC ->
                                navController.navigate(Screen.OpenRC.createRoute(containerName))
                            com.droidspaces.app.ui.screen.InitSystem.RUNIT ->
                                navController.navigate(Screen.Runit.createRoute(containerName))
                        }
                    },
                    onNavigateToTerminal = {
                        navController.navigate(Screen.Terminal.createRoute(containerName))
                    }
                )
            } ?: LaunchedEffect(Unit) {
                goBack()
            }
        }

        page(Screen.Systemd) { backStackEntry, goBack ->
            val containerName = backStackEntry.arguments?.getString("containerName") ?: ""
            SystemdScreen(
                containerName = containerName,
                onNavigateBack = goBack,
                onInspectUnit = { unitName -> navController.navigate(Screen.UnitDetail.createRoute(containerName, unitName)) },
                onEditOverride = { unitName -> navController.navigate(Screen.OverrideEditor.createRoute(containerName, unitName)) },
                onViewLogs = { unitName -> navController.navigate(Screen.JournaldDump.createRoute(containerName, unitName)) }
            )
        }

        page(Screen.JournaldDump) { backStackEntry, goBack ->
            val containerName = backStackEntry.arguments?.getString("containerName") ?: ""
            val unitName = backStackEntry.arguments?.getString("unitName") ?: ""
            JournaldScreen(
                containerName = containerName,
                unitName = unitName,
                onNavigateBack = goBack
            )
        }

        page(Screen.UnitDetail) { backStackEntry, goBack ->
            val containerName = backStackEntry.arguments?.getString("containerName") ?: ""
            val unitName = backStackEntry.arguments?.getString("unitName") ?: ""
            UnitDetailScreen(
                containerName = containerName,
                unitName = unitName,
                onNavigateBack = goBack,
                onEditOverride = { navController.navigate(Screen.OverrideEditor.createRoute(containerName, unitName)) },
                onViewLogs = { navController.navigate(Screen.JournaldDump.createRoute(containerName, unitName)) }
            )
        }

        page(Screen.OverrideEditor) { backStackEntry, goBack ->
            val containerName = backStackEntry.arguments?.getString("containerName") ?: ""
            val unitName = backStackEntry.arguments?.getString("unitName") ?: ""
            OverrideEditorScreen(
                containerName = containerName,
                unitName = unitName,
                onNavigateBack = goBack
            )
        }

        page(Screen.Procd) { backStackEntry, goBack ->
            val containerName = backStackEntry.arguments?.getString("containerName") ?: ""
            ProcdScreen(
                containerName = containerName,
                onNavigateBack = goBack
            )
        }

        page(Screen.OpenRC) { backStackEntry, goBack ->
            val containerName = backStackEntry.arguments?.getString("containerName") ?: ""
            OpenRCScreen(
                containerName = containerName,
                onNavigateBack = goBack
            )
        }

        page(Screen.Runit) { backStackEntry, goBack ->
            val containerName = backStackEntry.arguments?.getString("containerName") ?: ""
            RunitScreen(
                containerName = containerName,
                onNavigateBack = goBack
            )
        }

        page(Screen.Terminal, afterBack = { sharedContainerViewModel.refresh() }) { backStackEntry, goBack ->
            val containerName = backStackEntry.arguments?.getString("containerName") ?: ""
            ContainerTerminalScreen(
                containerName = containerName,
                onNavigateBack = goBack
            )
        }
    }
}
