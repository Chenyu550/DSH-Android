package io.github.jackwener.dsh.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.toRoute
import io.github.jackwener.dsh.core.designsystem.Dsh
import io.github.jackwener.dsh.core.designsystem.ExpandedWidth
import io.github.jackwener.dsh.core.designsystem.LocalFold
import io.github.jackwener.dsh.core.designsystem.windowSize
import io.github.jackwener.dsh.feature.account.LocalAccount
import io.github.jackwener.dsh.feature.account.PlatformWebScreen
import io.github.jackwener.dsh.feature.automation.AutomationScreen
import io.github.jackwener.dsh.feature.automation.RuleDetailScreen
import io.github.jackwener.dsh.feature.conversation.HomeScreen
import io.github.jackwener.dsh.feature.conversation.HomeViewModel
import io.github.jackwener.dsh.feature.extensions.ExtensionsSubPage
import io.github.jackwener.dsh.feature.extensions.PanelScreen
import io.github.jackwener.dsh.feature.extensions.extensionsPageTitle
import io.github.jackwener.dsh.feature.settings.AppNotesScreen
import io.github.jackwener.dsh.feature.settings.EnhanceStep
import io.github.jackwener.dsh.feature.settings.ModeScreen
import io.github.jackwener.dsh.feature.settings.NotificationAppsScreen
import io.github.jackwener.dsh.feature.settings.Onboarding
import io.github.jackwener.dsh.feature.settings.ProviderScreen
import io.github.jackwener.dsh.feature.settings.SettingsIndexPane
import io.github.jackwener.dsh.feature.settings.SettingsIndexScreen
import io.github.jackwener.dsh.feature.settings.SettingsPage
import io.github.jackwener.dsh.feature.settings.SettingsSection
import io.github.jackwener.dsh.feature.settings.SettingsSectionScreen
import io.github.jackwener.dsh.feature.settings.shellAccessOf

/**
 * Every page of the app as a destination; home is the fixed start. Pages get Back
 * (`nav.up(entry)`, the same popBackStack system Back does) and `open` (a plain navigate one level
 * deeper). [home] is the activity-scoped conversation ViewModel.
 */
fun NavGraphBuilder.dshGraph(nav: NavHostController, home: () -> HomeViewModel) {
    val open: (Route) -> Unit = { nav.navigate(it) }
    composable<HomeRoute> { HomeScreen(home(), onSettings = { nav.openSettings(it) }, onAutomation = { nav.navigate(AutomationRoute) }, onPanel = { open(PanelRoute(it)) }) }
    composable<OnboardingRoute> { e -> OnboardingPage(nav, e, keyStep = false) }
    composable<OnboardingKeyRoute> { e -> OnboardingPage(nav, e, keyStep = true) }
    composable<EnhanceRoute> { e -> EnhanceStep(onDone = { nav.up(e) }) }
    composable<PlatformWebRoute> {
        val account = LocalAccount.current
        val page = account?.page?.collectAsStateWithLifecycle()?.value
        // Between closing and the pop (MainActivity): a blank page, not a flash of the page below.
        if (account != null && page != null) PlatformWebScreen(page, account) else Box(Modifier.fillMaxSize().background(Dsh.colors.bgBase))
    }
    composable<AutomationRoute> { e ->
        AutomationScreen(onBack = { nav.up(e) }, onNew = { prefill -> home().newSession(prefill); nav.toHome() }, onOpenRule = { open(RuleRoute(it.toString())) })
    }
    // Outside the settings graph: reached from the drawer as well as from a plugin's page; a page link pushes another.
    composable<PanelRoute> { e -> PanelScreen(onBack = { nav.up(e) }, onOpenPage = { open(PanelRoute(it)) }) }
    composable<RuleRoute> { e -> RuleDetailScreen(onBack = { nav.up(e) }, onOpenSession = { sid -> home().open(sid); nav.toHome() }) }
    navigation<SettingsGraph>(startDestination = SettingsRoute) {
        composable<SettingsRoute> { e ->
            InSettings(nav, e) { top ->
                if (settingsPanes() == null) SettingsIndexScreen(onBack = { nav.up(e) }, open = open)
                else SettingsSectionScreen(SettingsSection.entries.first(), onBack = null, open = open, onTop = top)
            }
        }
        composable<SectionRoute> { e ->
            val section = SettingsSection.of(e.toRoute<SectionRoute>().section)
            InSettings(nav, e) { top -> if (section != null) SettingsSectionScreen(section, onBack = if (settingsPanes() == null) ({ nav.up(e) }) else null, open = open, onTop = top) }
        }
        composable<ProviderRoute> { e ->
            // 完成 / 删除 / 取消 return to 模型服务, also from a new provider's editor (picker → editor).
            InSettings(nav, e) { ProviderScreen(e.toRoute(), onBack = { nav.up(e) }, open = open, onDone = { nav.toSection() }) }
        }
        composable<ModeRoute> { e ->
            InSettings(nav, e) { ModeScreen(e.toRoute(), onBack = { nav.up(e) }, onReplace = { nav.replaceMode(it) }) }
        }
        composable<RemoteHostRoute> { e -> InSettings(nav, e) { io.github.jackwener.dsh.feature.settings.RemoteHostScreen(e.toRoute<RemoteHostRoute>().id, onBack = { nav.up(e) }) } }
        composable<PluginRoute> { e -> ExtensionsPage(nav, e, e.toRoute<PluginRoute>()) }
        composable<MarketEntryRoute> { e -> ExtensionsPage(nav, e, e.toRoute<MarketEntryRoute>()) }
        composable<IndexesRoute> { e -> ExtensionsPage(nav, e, IndexesRoute) }
        composable<McpRoute> { e -> ExtensionsPage(nav, e, e.toRoute<McpRoute>()) }
        composable<AppNotesRoute> { e -> InSettings(nav, e) { AppNotesScreen(null, onBack = { nav.up(e) }, onOpen = { open(AppNotesGroupRoute(it)) }) } }
        composable<AppNotesGroupRoute> { e -> InSettings(nav, e) { AppNotesScreen(e.toRoute<AppNotesGroupRoute>().pkg, onBack = { nav.up(e) }) } }
        composable<NotifAppsRoute> { e -> InSettings(nav, e) { NotificationAppsScreen(onBack = { nav.up(e) }) } }
    }
}

/** Onboarding's credential choice, and its 使用 API Key step (the same screen with the key card open). */
@Composable
private fun OnboardingPage(nav: NavHostController, e: NavBackStackEntry, keyStep: Boolean) {
    val context = LocalContext.current
    Onboarding(showKey = keyStep, onShowKey = { show -> if (show && !keyStep) nav.navigate(OnboardingKeyRoute) { launchSingleTop = true } else if (!show && keyStep) nav.up(e) },
        onThirdParty = { nav.finishOnboarding(SectionRoute(SettingsSection.Model)) },
        // Optional 增强能力 step (Shizuku) unless it is already set up.
        onDone = { nav.finishOnboarding(if (shellAccessOf(context).refresh().ready) HomeRoute else EnhanceRoute) })
}

/**
 * A settings page: ViewModels resolve against the settings graph entry, so the pages share one
 * SettingsViewModel / ExtensionsViewModel / AppNotesViewModel like the single settings screen did.
 * On a wide window the section list stands beside every page (#122).
 * The content gets whether this page is on top (sheets show on one page only, also mid-transition).
 */
@Composable
private fun InSettings(nav: NavHostController, e: NavBackStackEntry, content: @Composable (onTop: Boolean) -> Unit) {
    val graph = remember(e) { nav.getBackStackEntry<SettingsGraph>() }
    val top by nav.currentBackStackEntryAsState()
    // The section this page belongs to: the last one on the stack when the page opened.
    val section = remember(e) {
        nav.currentBackStack.value.lastOrNull { it.destination.hasRoute(SectionRoute::class) }?.let { SettingsSection.of(it.toRoute<SectionRoute>().section) }
            ?: SettingsSection.entries.first()
    }
    val panes = settingsPanes()
    CompositionLocalProvider(LocalViewModelStoreOwner provides graph) {
        Row(Modifier.fillMaxSize().background(Dsh.colors.bgBase)) {
            if (panes != null) {
                SettingsIndexPane(section, onBack = { nav.toHome() }, onOpen = { nav.showSection(it) },
                    Modifier.width(panes.list).consumeWindowInsets(WindowInsets.navigationBars.only(WindowInsetsSides.Right)))
                Spacer(Modifier.width(panes.gap))
            }
            Box(Modifier.weight(1f)) { content(top?.id == e.id) }
        }
    }
}

/** 设置 as list + page: the list's width, and the hinge between them. */
class SettingsPanes(val list: Dp, val gap: Dp)

/** How 设置 divides the window (#122); null: one page at a time. Half-folded like a book, the hinge divides it. */
@Composable
fun settingsPanes(): SettingsPanes? {
    val width = windowSize().width
    val fold = LocalFold.current
    return when {
        fold != null && fold.vertical && fold.start >= 280.dp && width - fold.end >= 280.dp -> SettingsPanes(fold.start, fold.end - fold.start)
        width >= ExpandedWidth -> SettingsPanes(300.dp, 0.dp)
        else -> null
    }
}

/** Both pages are in 设置: with the list beside them a cross-fade would only make the list flicker. */
fun withinSettings(from: NavBackStackEntry, to: NavBackStackEntry) =
    listOf(from, to).all { e -> e.destination.hierarchy.any { it.hasRoute(SettingsGraph::class) } }

/** 扩展 sub-pages (plugin, index entry, 管理索引, MCP server). */
@Composable
private fun ExtensionsPage(nav: NavHostController, e: NavBackStackEntry, route: Route) = InSettings(nav, e) { top ->
    SettingsPage(extensionsPageTitle(route), onBack = { nav.up(e) }) {
        ExtensionsSubPage(route, onBack = { nav.up(e) }, toSection = { nav.toSection() }, onTop = top, open = { nav.navigate(it) })
    }
}
