package io.github.jackwener.dsh.feature.extensions

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.designsystem.readable
import io.github.jackwener.dsh.core.designsystem.BtnSize
import io.github.jackwener.dsh.core.designsystem.BtnVariant
import io.github.jackwener.dsh.core.designsystem.ChatImage
import io.github.jackwener.dsh.core.designsystem.DButton
import io.github.jackwener.dsh.core.designsystem.DCheckbox
import io.github.jackwener.dsh.core.designsystem.DIcon
import io.github.jackwener.dsh.core.designsystem.DInput
import io.github.jackwener.dsh.core.designsystem.DMenu
import io.github.jackwener.dsh.core.designsystem.DSwitch
import io.github.jackwener.dsh.core.designsystem.DTopBar
import io.github.jackwener.dsh.core.designsystem.Dsh
import io.github.jackwener.dsh.core.designsystem.DshMarkdown
import io.github.jackwener.dsh.core.designsystem.DshType
import io.github.jackwener.dsh.core.designsystem.MenuItem
import io.github.jackwener.dsh.core.designsystem.Radius
import io.github.jackwener.dsh.core.designsystem.Segmented
import io.github.jackwener.dsh.core.designsystem.SettingsCard
import io.github.jackwener.dsh.core.designsystem.SettingsRow
import io.github.jackwener.dsh.core.designsystem.Spinner
import io.github.jackwener.dsh.core.designsystem.pressable
import io.github.jackwener.dsh.core.engine.EngineManager
import io.github.jackwener.dsh.core.engine.EngineState
import io.github.jackwener.dsh.core.extensions.ExtException
import io.github.jackwener.dsh.core.extensions.ExtText
import io.github.jackwener.dsh.core.extensions.ExtensionsRepository
import io.github.jackwener.dsh.core.extensions.PanelButtonVariant
import io.github.jackwener.dsh.core.extensions.PanelFrame
import io.github.jackwener.dsh.core.extensions.PanelHandler
import io.github.jackwener.dsh.core.extensions.PanelNode
import io.github.jackwener.dsh.core.extensions.PanelPage
import io.github.jackwener.dsh.core.extensions.PanelRevisions
import io.github.jackwener.dsh.core.extensions.PanelTextStyle
import io.github.jackwener.dsh.core.extensions.UserError
import io.github.jackwener.dsh.core.platform.Workspace
import io.github.jackwener.dsh.core.session.AttachmentImage
import io.github.jackwener.dsh.core.session.ImageScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.util.Locale
import javax.inject.Inject

// ---- plugin panels (#103, ENGINE-CONTRACT §2.9) --------------------------------------------------

/** A page's `icon` name → the app's icon (a closed set; anything else is the plugin icon). */
object PanelIcons {
    private val icons = mapOf(
        "plugin" to R.drawable.dsw_cordis_plugin_outline, "puzzle" to R.drawable.dsw_cordis_plugin_outline,
        "memory" to R.drawable.dsw_database_outline, "database" to R.drawable.dsw_database_outline, "data" to R.drawable.dsw_data_outline,
        "chart" to R.drawable.dsw_gauge_outline, "gauge" to R.drawable.dsw_gauge_outline, "usage" to R.drawable.dsw_gauge_outline,
        "list" to R.drawable.dsw_flat_list_outline, "checklist" to R.drawable.dsw_checklist_outline, "tasks" to R.drawable.dsw_checklist_outline,
        "settings" to R.drawable.dsw_settings_outline, "search" to R.drawable.dsw_search_outline, "globe" to R.drawable.dsw_globe_outline,
        "clock" to R.drawable.dsw_clock_outline, "schedule" to R.drawable.dsw_alarm_clock_outline, "folder" to R.drawable.dsw_folder_open_outline,
        "code" to R.drawable.dsw_code_outline, "skill" to R.drawable.dsw_skill_outline, "user" to R.drawable.dsw_user_outline,
        "users" to R.drawable.dsw_users_outline, "shield" to R.drawable.dsw_shield_outline, "doc" to R.drawable.dsw_deliver_doc,
        "branch" to R.drawable.dsw_branch_outline, "sparkle" to R.drawable.dsw_sparkle, "context" to R.drawable.dsw_context_injection_outline,
        "compact" to R.drawable.dsw_compact_outline, "link" to R.drawable.dsw_link_outline, "bell" to R.drawable.dsw_bell_off_outline,
    )

    @DrawableRes fun of(name: String?): Int = icons[name] ?: R.drawable.dsw_cordis_plugin_outline
}

/**
 * One open panel page: its frames (in revision order, per engine generation), the engine's state, and
 * the actions the user sends. Keeps the engine from idling out while the page is on screen.
 */
@HiltViewModel
class PanelViewModel @Inject constructor(
    saved: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val repo: ExtensionsRepository,
    private val engine: EngineManager,
) : ViewModel() {
    val pageId: String = saved.get<String>("pageId").orEmpty()

    /** [root] on screen (null while loading or after a failure: [error]); [gone]: the plugin stopped. */
    data class Ui(val root: PanelNode? = null, val revision: Long = 0, val truncated: Boolean = false, val error: UserError? = null,
                  val gone: Boolean = false, val loading: Boolean = true)

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui.asStateFlow()
    val engineState: StateFlow<EngineState> = engine.state
    val page: StateFlow<PanelPage?> = repo.panels.pages.map { pages -> pages.firstOrNull { it.id == pageId } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, repo.panels.pages.value.firstOrNull { it.id == pageId })
    private val _messages = MutableSharedFlow<UserError>(extraBufferCapacity = 8)
    /** An action the plugin refused or that failed: shown briefly over the page. */
    val messages: SharedFlow<UserError> = _messages.asSharedFlow()

    val imageScope = ImageScope(remote = false, dshHome = File(context.filesDir, "dsh-home"), home = Workspace.home(context))

    private val revisions = PanelRevisions()
    private var visible = false
    private var release: (() -> Unit)? = null
    private var openJob: Job? = null
    /** Opens sent in [openedGeneration] (each is closed again when the page leaves). */
    private var openedGeneration = -1
    private var opens = 0
    private val sending = Mutex()
    private val pendingInputs = LinkedHashMap<String, Pair<PanelHandler, String>>()
    private var inputJob: Job? = null

    private fun language() = Locale.getDefault().toLanguageTag()

    init {
        viewModelScope.launch {
            repo.panels.frames.collect { o ->
                if ((o["pageId"] as? JsonPrimitive)?.contentOrNull == pageId) PanelFrame.of(o, language())?.let { apply(it, engine.generation) }
            }
        }
        // A restarted engine has none of the old pushes: open again once it is back.
        viewModelScope.launch {
            engine.state.collect { s -> if (s == EngineState.Ready && visible && engine.generation != openedGeneration && openJob?.isActive != true) open() }
        }
        // The plugin registered the page again (it reloaded, or came back after a restart).
        viewModelScope.launch {
            repo.panels.pages.collect { pages -> if (_ui.value.gone && visible && pages.any { it.id == pageId } && openJob?.isActive != true) open() }
        }
    }

    /** The screen is shown ([on]) or left; only a shown page holds the engine. */
    fun setVisible(on: Boolean) {
        if (on == visible) return
        visible = on
        if (on) {
            release = engine.hold()
            val u = _ui.value
            if (engine.state.value != EngineState.Ready || engine.generation != openedGeneration || u.root == null) open()
        } else {
            release?.invoke()
            release = null
        }
    }

    /** `page/open` (starting the engine when needed): the first frame; pushes follow while open. */
    fun open() {
        openJob?.cancel()
        openJob = viewModelScope.launch {
            _ui.update { it.copy(loading = true) }
            val o = try {
                repo.client.pageOpen(pageId)
            } catch (e: ExtException) {
                _ui.update { it.copy(root = null, error = e.error, loading = false) }
                return@launch
            }
            val gen = engine.generation
            if (gen != openedGeneration) { openedGeneration = gen; opens = 0 }
            val frame = PanelFrame.of(o, language(), pageId)
            if (frame != null && !frame.gone) opens++
            when {
                frame == null -> _ui.update { it.copy(loading = false) }
                // `{error: panel-unknown-page}` has no revision: not a frame to order, the page is not there.
                frame.gone -> _ui.value = Ui(gone = true, loading = false)
                else -> apply(frame, gen)
            }
            _ui.update { it.copy(loading = false) }
        }
    }

    private fun apply(frame: PanelFrame, generation: Int) {
        if (!revisions.accept(frame, generation)) return
        _ui.value = when {
            frame.gone -> Ui(gone = true, loading = false).also { recheck() }
            frame.root == null -> Ui(error = frame.error, revision = frame.revision, loading = false)
            else -> Ui(root = frame.root, revision = frame.revision, truncated = frame.truncated, loading = false)
        }
    }

    /** A plugin that reloads registers its pages again at once: look before showing "unloaded" for good. */
    private fun recheck() {
        viewModelScope.launch {
            delay(600)
            if (_ui.value.gone && repo.panels.refresh()?.any { it.id == pageId } == true) open()
        }
    }

    /** A button / list item / switch / choice: [value] is the control's (null = the handler's own). */
    fun act(nodeId: String?, handler: PanelHandler?, value: JsonElement? = null) {
        if (nodeId == null || handler == null) return
        viewModelScope.launch {
            flushInputs()
            send(nodeId, handler.event, value ?: handler.value)
        }
    }

    /** Typing in an input: sent once the user pauses (and before any other action of the page). */
    fun input(nodeId: String?, handler: PanelHandler?, text: String) {
        if (nodeId == null || handler == null) return
        pendingInputs[nodeId] = handler to text
        inputJob?.cancel()
        inputJob = viewModelScope.launch { delay(INPUT_PAUSE_MS); flushInputs() }
    }

    fun flushInputsNow() { viewModelScope.launch { flushInputs() } }

    private suspend fun flushInputs() {
        inputJob?.cancel()
        val items = pendingInputs.toList()
        pendingInputs.clear()
        items.forEach { (id, p) -> send(id, p.first.event, JsonPrimitive(p.second)) }
    }

    private suspend fun send(nodeId: String, event: String, value: JsonElement?) = sending.withLock {
        val error = try { repo.client.pageAction(pageId, nodeId, event, value) } catch (e: ExtException) { e.error }
        error?.let { _messages.tryEmit(it) }
    }

    override fun onCleared() {
        release?.invoke()
        release = null
        repo.closePanel(pageId, opens, openedGeneration)
    }

    companion object {
        const val INPUT_PAUSE_MS = 600L
    }
}

/** The plugin page as a full screen in the app's style: top bar, the plugin's tree, graceful states. */
@Composable
fun PanelScreen(onBack: () -> Unit, onOpenPage: (String) -> Unit, vm: PanelViewModel = hiltViewModel()) {
    val c = Dsh.colors
    val context = LocalContext.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val page by vm.page.collectAsStateWithLifecycle()
    val engine by vm.engineState.collectAsStateWithLifecycle()
    LifecycleStartEffect(Unit) {
        vm.setVisible(true)
        onStopOrDispose { vm.setVisible(false) }
    }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { vm.messages.collect { message = ExtText.error(context, it) } }
    LaunchedEffect(message) { if (message != null) { delay(4000); message = null } }
    val ready = engine == EngineState.Ready
    Box(Modifier.fillMaxSize().background(c.bgBase).statusBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
            DTopBar(page?.displayTitle ?: vm.pageId.substringAfterLast('.'), onBack) {
                if (ui.loading && ui.root != null) Box(Modifier.padding(end = 12.dp)) { Spinner(14.dp) }
            }
            Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).readable().navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
                if (!ready && ui.root != null) Notice(stringResource(if (engine is EngineState.Failed) R.string.panel_engine_failed else R.string.panel_engine_restarting))
                val root = ui.root
                when {
                    ui.gone -> StateCard(stringResource(R.string.panel_gone_title), stringResource(R.string.panel_gone_desc), null)
                    root != null -> {
                        Spacer(Modifier.padding(top = 4.dp))
                        CompositionLocalProvider(LocalPanel provides PanelContext(vm, ui.revision, ready, onOpenPage),
                            io.github.jackwener.dsh.core.designsystem.LocalImageScope provides vm.imageScope) {
                            Box(Modifier.alpha(if (ready) 1f else 0.6f)) { NodeView(root, inCard = false) }
                        }
                        if (ui.truncated) Text(stringResource(R.string.panel_truncated), Modifier.padding(start = 4.dp, top = 12.dp), style = DshType.xxs12, color = c.labelTertiary)
                    }
                    ui.error != null -> StateCard(stringResource(R.string.panel_error_title), ExtText.error(context, ui.error!!)) { vm.open() }
                    else -> Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Spinner(18.dp)
                            if (!ready) Text(stringResource(R.string.panel_engine_starting), Modifier.padding(top = 10.dp), style = DshType.xs13, color = c.labelTertiary)
                        }
                    }
                }
            }
        }
        message?.let { m ->
            Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp).fillMaxWidth().clip(Radius.md).background(c.toastBg)
                .pressable({ message = null }, Radius.md).padding(horizontal = 14.dp, vertical = 12.dp)) {
                Text(m, style = DshType.xs13, color = Color.White)
            }
        }
    }
}

@Composable
private fun Notice(text: String) {
    val c = Dsh.colors
    Row(Modifier.padding(top = 8.dp).fillMaxWidth().clip(Radius.md).background(c.bgModule).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Spinner(12.dp)
        Spacer(Modifier.width(8.dp))
        Text(text, style = DshType.xs13, color = c.labelSecondary)
    }
}

@Composable
private fun StateCard(title: String, body: String, onRetry: (() -> Unit)?) {
    val c = Dsh.colors
    SettingsCard(Modifier.padding(top = 12.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = DshType.s14m, color = c.labelPrimary)
            Text(body, style = DshType.xs13, color = c.labelSecondary)
            if (onRetry != null) Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                DButton(stringResource(R.string.retry), onRetry, variant = BtnVariant.Outline, size = BtnSize.Sm)
            }
        }
    }
}

/** What every node of one page needs: the page's view model, the frame on screen, whether controls work. */
private class PanelContext(val vm: PanelViewModel, val revision: Long, val enabled: Boolean, val openPage: (String) -> Unit)
private val LocalPanel = staticCompositionLocalOf<PanelContext> { error("no panel") }

/** Nodes drawn as settings rows (grouped into one card when they stand side by side outside a card). */
private fun PanelNode.isRow() = this is PanelNode.ListItem || this is PanelNode.Switch

@Composable
private fun Children(children: List<PanelNode>, inCard: Boolean) {
    if (inCard) {
        var previousRow = false
        children.forEach { n ->
            NodeView(n, inCard = true, divider = previousRow && n.isRow())
            previousRow = n.isRow()
        }
        return
    }
    // Outside a card: consecutive rows share one card, like a settings group.
    val groups = mutableListOf<MutableList<PanelNode>>()
    children.forEach { n -> if (n.isRow() && groups.lastOrNull()?.lastOrNull()?.isRow() == true) groups.last() += n else groups += mutableListOf(n) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        groups.forEach { g ->
            if (g.first().isRow()) SettingsCard { g.forEachIndexed { i, n -> NodeView(n, inCard = true, divider = i > 0) } }
            else NodeView(g.first(), inCard = false)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NodeView(node: PanelNode, inCard: Boolean, divider: Boolean = false) {
    val c = Dsh.colors
    val p = LocalPanel.current
    // Inside a card, everything that is not a row gets the row's inset.
    val inset = if (inCard) Modifier.padding(horizontal = 16.dp, vertical = 8.dp) else Modifier
    when (node) {
        is PanelNode.Column -> Box(inset) { Children(node.children, inCard = false) }
        is PanelNode.Row -> FlowRow(inset.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically) { node.children.forEach { NodeView(it, inCard = false) } }
        is PanelNode.Card -> Column {
            node.title?.let { Text(it, Modifier.padding(start = 4.dp, top = 10.dp, bottom = 8.dp), style = DshType.xs13m, color = c.labelTertiary) }
            SettingsCard(if (inCard) inset else Modifier) { Column(Modifier.padding(vertical = 4.dp)) { Children(node.children, inCard = true) } }
        }
        is PanelNode.Text -> Text(node.text, inset, style = when (node.style) {
            PanelTextStyle.Title -> DshType.base16m
            PanelTextStyle.Caption -> DshType.xxs12
            PanelTextStyle.Body -> DshType.s14
        }, color = when (node.style) {
            PanelTextStyle.Title -> c.labelPrimary
            PanelTextStyle.Caption -> c.labelTertiary
            PanelTextStyle.Body -> c.labelSecondary
        })
        is PanelNode.Markdown -> Box(inset) { DshMarkdown(node.markdown) }
        is PanelNode.Image -> {
            val scope = io.github.jackwener.dsh.core.designsystem.LocalImageScope.current
            val source = node.attachment?.let { scope.resolve(AttachmentImage(it, null, node.width, node.height, node.alt)) } ?: node.url?.let(scope::resolve)
            ChatImage(source, node.alt, inset, pixels = if (node.width > 0 && node.height > 0) node.width to node.height else null)
        }
        is PanelNode.ListItem -> {
            val clickable = p.enabled && node.enabled && (node.page != null || node.onClick != null)
            SettingsRow(node.title, node.subtitle, divider = divider,
                onClick = if (clickable) ({ node.page?.let(p.openPage) ?: p.vm.act(node.id, node.onClick) }) else null,
                trailing = if (node.trailing != null || node.page != null) ({
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        node.trailing?.let { Text(it, style = DshType.xs13, color = c.labelTertiary, maxLines = 1) }
                        if (node.page != null) { Spacer(Modifier.width(4.dp)); DIcon(R.drawable.dsw_chevron_right_outline, size = 14.dp, tint = c.labelTertiary) }
                    }
                }) else null)
        }
        is PanelNode.Switch -> {
            // Flips at once; the next frame (the plugin re-renders after every action) has the final say.
            var checked by remember(node.id, p.revision, node.checked) { mutableStateOf(node.checked) }
            val row = @Composable { SettingsRow(node.title.orEmpty(), node.subtitle, divider = divider, trailing = {
                DSwitch(checked, { on -> checked = on; p.vm.act(node.id, node.onChange, JsonPrimitive(on)) }, enabled = p.enabled && node.enabled && node.onChange != null)
            }) }
            if (inCard) row() else SettingsCard { row() }
        }
        is PanelNode.Input -> InputView(node, inset)
        is PanelNode.Choice -> ChoiceView(node, inset)
        is PanelNode.Button -> DButton(node.text, { p.vm.act(node.id, node.onClick) }, inset, size = BtnSize.Sm,
            enabled = p.enabled && node.enabled && node.onClick != null, variant = when (node.variant) {
                PanelButtonVariant.Primary -> BtnVariant.Primary
                PanelButtonVariant.Secondary -> BtnVariant.Outline
                PanelButtonVariant.Danger -> BtnVariant.Danger
                PanelButtonVariant.Ghost -> BtnVariant.Ghost
            })
        is PanelNode.Progress -> Column(inset.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            node.text?.let { Text(it, style = DshType.xs13, color = c.labelSecondary) }
            val v = node.value
            if (v == null) LinearProgressIndicator(Modifier.fillMaxWidth().clip(Radius.xs), color = c.brandPrimary, trackColor = c.bgModule)
            else LinearProgressIndicator(progress = { v }, modifier = Modifier.fillMaxWidth().clip(Radius.xs), color = c.brandPrimary, trackColor = c.bgModule,
                gapSize = 0.dp, drawStopIndicator = {})
        }
        is PanelNode.Unsupported -> Text(stringResource(R.string.panel_unsupported, node.type), inset, style = DshType.xxs12, color = c.labelTertiary)
    }
}

@Composable
private fun InputView(node: PanelNode.Input, modifier: Modifier) {
    val c = Dsh.colors
    val p = LocalPanel.current
    var focused by remember { mutableStateOf(false) }
    var text by remember(node.id) { mutableStateOf(node.value) }
    // The plugin's value replaces the text unless the user is typing in it.
    LaunchedEffect(node.value, p.revision) { if (!focused) text = node.value }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        node.title?.let { Text(it, style = DshType.xs13m, color = c.labelSecondary) }
        val enabled = p.enabled && node.enabled && node.onChange != null
        if (enabled) DInput(text, { text = it; p.vm.input(node.id, node.onChange, it) },
            Modifier.onFocusChanged { f -> if (focused && !f.isFocused) p.vm.flushInputsNow(); focused = f.isFocused },
            placeholder = node.placeholder ?: if (node.secret && node.filled) stringResource(R.string.panel_secret_set) else "",
            secret = node.secret, singleLine = !node.multiline, minHeight = if (node.multiline) 80.dp else 40.dp)
        else Text(if (node.secret) (if (node.filled) "••••••" else "—") else text.ifEmpty { "—" }, style = DshType.s14, color = c.labelTertiary)
        if (node.secret && node.filled && node.placeholder != null) Text(stringResource(R.string.panel_secret_set), style = DshType.xxs12, color = c.labelTertiary)
    }
}

@Composable
private fun ChoiceView(node: PanelNode.Choice, modifier: Modifier) {
    val c = Dsh.colors
    val p = LocalPanel.current
    val enabled = p.enabled && node.enabled && node.onChange != null
    var selected by remember(node.id, p.revision, node.selected) { mutableStateOf(node.selected) }
    fun choose(values: List<String>) {
        selected = values
        p.vm.act(node.id, node.onChange, if (node.multiple) JsonArray(values.map(::JsonPrimitive)) else JsonPrimitive(values.firstOrNull()))
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        node.title?.let { Text(it, style = DshType.xs13m, color = c.labelSecondary) }
        when {
            node.multiple -> node.options.forEach { o ->
                val on = o.value in selected
                Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).clip(Radius.sm)
                    .pressable({ choose(if (on) selected - o.value else selected + o.value) }, Radius.sm, enabled)
                    .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    DCheckbox(on, null)
                    Spacer(Modifier.width(10.dp))
                    Text(o.label, style = DshType.s14, color = if (enabled) c.labelPrimary else c.labelTertiary)
                }
            }
            node.options.size in 1..4 -> Segmented(node.options.map { it.label }, node.options.indexOfFirst { it.value in selected },
                { i -> if (enabled) choose(listOf(node.options[i].value)) }, Modifier.alpha(if (enabled) 1f else 0.5f))
            else -> {
                var open by remember { mutableStateOf(false) }
                Box {
                    DButton(node.options.firstOrNull { it.value in selected }?.label ?: "—", { if (enabled) open = true }, variant = BtnVariant.Outline, size = BtnSize.Sm, enabled = enabled)
                    DMenu(open, { open = false }) {
                        node.options.forEach { o -> MenuItem(o.label, { open = false; choose(listOf(o.value)) }, selected = o.value in selected) }
                    }
                }
            }
        }
    }
}
