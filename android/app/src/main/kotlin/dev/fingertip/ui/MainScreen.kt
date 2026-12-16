package dev.fingertip.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.integerResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.chrisbanes.haze.HazeState
import dev.fingertip.R
import dev.fingertip.data.ConnectionStatus
import dev.fingertip.data.PairingFailure
import dev.fingertip.data.PairingStatus
import dev.fingertip.ui.components.ActionButton
import dev.fingertip.ui.components.AttentionColors
import dev.fingertip.ui.components.ConfirmationDialog
import dev.fingertip.ui.components.ConnectedColors
import dev.fingertip.ui.components.GlassBackdrop
import dev.fingertip.ui.components.GlassCard
import dev.fingertip.ui.components.GlassText
import dev.fingertip.ui.components.Palette
import dev.fingertip.ui.components.PausedColors
import dev.fingertip.ui.components.SetupColors
import dev.fingertip.ui.components.StepRow
import dev.fingertip.ui.components.WaitingColors
import dev.fingertip.ui.components.fadingVerticalScroll
import dev.fingertip.ui.components.glass

@Composable
fun MainScreen(
    state: MainUiState,
    onOpenTailscale: () -> Unit,
    onScan: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onOpenKeepRunning: () -> Unit,
    onPause: (Boolean) -> Unit,
    onUnpair: (String) -> Unit,
    onActivityFilter: (ActivityFilter) -> Unit,
    onClearActivity: () -> Unit,
) {
    // Open menus and dialogs are view state, so they stay here and not in the ViewModel.
    var aboutOpen by rememberSaveable { mutableStateOf(false) }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var blockedOpen by rememberSaveable { mutableStateOf(false) }

    val tailscale = state.device.tailscale
    val ignoringBattery = state.device.ignoringBattery
    val failure = state.failure
    val colors = when (state.screen) {
        Screen.Setup -> SetupColors
        Screen.ServiceOff, Screen.Rejected -> AttentionColors
        Screen.Connected -> ConnectedColors
        Screen.Paused -> PausedColors
        Screen.Waiting -> WaitingColors
    }

    GlassBackdrop(colors) { haze, palette ->
        val screen = Modifier.fillMaxSize().systemBarsPadding().padding(bottom = 16.dp)
        val content = screen.padding(horizontal = 16.dp)
        if (state.screen == Screen.Connected || state.screen == Screen.Paused) {
            ConnectedScreens(
                haze, palette, state, screen, onPause, onScan, onUnpair, onActivityFilter, onClearActivity,
                onAbout = { aboutOpen = true },
            )
        } else Column(content) {
            TopRow(palette, onMenu = { menuOpen = true })
            Column(
                Modifier.weight(1f).fadingVerticalScroll(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Spacer(Modifier.height(72.dp))
                when (state.screen) {
                    Screen.Setup -> {
                        Hero(haze, palette, stringResource(R.string.setup_title), stringResource(R.string.setup_intro))
                        if (failure != null && state.pairings.isEmpty()) GlassText(haze, palette, failureText(failure))
                        GlassCard(haze, palette) {
                            TailscaleStep(palette, 1, tailscale, onOpenTailscale)
                            StepRow(
                                palette, 2,
                                title = stringResource(R.string.step_pair_title),
                                subtitle = (state.pairingStatus as? PairingStatus.InProgress)
                                    ?.let { stringResource(R.string.step_pair_in_progress, it.serverName) }
                                    ?: stringResource(R.string.step_pair_subtitle),
                                done = state.pairings.isNotEmpty(),
                            ) { ActionButton(palette, stringResource(R.string.scan_code), onScan, enabled = !state.pairingNow) }
                            StepRow(
                                palette, 3,
                                title = stringResource(R.string.step_access_title),
                                subtitle = stringResource(R.string.step_access_subtitle),
                                done = state.serviceRunning,
                            ) { ActionButton(palette, stringResource(R.string.open), onOpenAccessibility) }
                            // Android 13+ greys out Accessibility for apps installed from a file until the user allows restricted settings.
                            if (!state.serviceRunning && state.sideloaded) {
                                Row(Modifier.fillMaxWidth().padding(start = 40.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        stringResource(R.string.step_access_restricted),
                                        color = palette.muted, fontSize = 13.sp, lineHeight = 18.sp,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    ActionButton(palette, stringResource(R.string.app_info), onOpenAppInfo)
                                }
                            }
                            StepRow(
                                palette, 4,
                                title = stringResource(R.string.step_keep_title),
                                subtitle = stringResource(R.string.step_keep_subtitle),
                                done = ignoringBattery,
                            ) { ActionButton(palette, stringResource(R.string.open), onOpenKeepRunning) }
                        }
                    }
                    Screen.ServiceOff -> Hero(
                        haze, palette, stringResource(R.string.service_off_title), stringResource(R.string.service_off_text),
                    )
                    Screen.Rejected -> Hero(
                        haze, palette,
                        stringResource(R.string.rejected_title),
                        stringResource(R.string.rejected_text),
                    )
                    Screen.Connected, Screen.Paused -> Unit
                    Screen.Waiting -> {
                        val computer = state.pairings.singleOrNull()?.serverName
                        Hero(
                            haze, palette,
                            stringResource(if (computer == null) R.string.waiting_multiple else R.string.waiting_title),
                            if (computer == null) stringResource(R.string.waiting_tailnet) else stringResource(R.string.step_pair_done, computer),
                        )
                        GlassCard(haze, palette) {
                            Text(
                                if (computer == null) stringResource(R.string.waiting_reconnect) else stringResource(R.string.waiting_text, computer),
                                color = palette.text, fontSize = 15.sp, lineHeight = 22.sp,
                                modifier = Modifier.padding(vertical = 4.dp),
                            )
                            // A disconnected Tailscale is the most common reason the Mac cannot be reached.
                            val tailscaleRow = tailscale != Tailscale.On
                            if (tailscaleRow) TailscaleStep(palette, 1, tailscale, onOpenTailscale)
                            if (!ignoringBattery) {
                                StepRow(
                                    palette, if (tailscaleRow) 2 else 1,
                                    title = stringResource(R.string.step_keep_title),
                                    subtitle = stringResource(R.string.step_keep_subtitle),
                                    done = false,
                                ) { ActionButton(palette, stringResource(R.string.open), onOpenKeepRunning) }
                            }
                        }
                    }
                }
                if (state.pairings.isNotEmpty()) Computers(haze, palette, state, onScan, onUnpair)
                Spacer(Modifier.height(8.dp))
            }
            when (state.screen) {
                Screen.Setup, Screen.Waiting, Screen.Connected, Screen.Paused -> Unit
                Screen.ServiceOff -> ActionButton(palette, stringResource(R.string.turn_on), onOpenAccessibility, wide = true)
                Screen.Rejected -> ActionButton(palette, stringResource(R.string.scan_code), onScan, enabled = !state.pairingNow, wide = true)
            }
        }
        AnimatedVisibility(
            blockedOpen,
            enter = fadeIn() + slideInHorizontally(spring(dampingRatio = 0.8f, stiffness = 400f)) { it / 4 },
            exit = fadeOut() + slideOutHorizontally(spring(stiffness = 600f)) { it / 4 },
        ) {
            GlassBackdrop(colors) { background, tint ->
                Box(content) { BlockedAppsScreen(background, tint, onClose = { blockedOpen = false }) }
            }
        }
        AnimatedVisibility(menuOpen, enter = fadeIn(), exit = fadeOut()) {
            Menu(
                haze, palette,
                onBlockedApps = { blockedOpen = true }, onAbout = { aboutOpen = true }, onClose = { menuOpen = false },
            )
        }
        AnimatedVisibility(aboutOpen, enter = fadeIn(), exit = fadeOut()) {
            About(haze, palette, state.version, onClose = { aboutOpen = false })
        }
    }
}

private enum class Page(val label: Int, val icon: Int) {
    Home(R.string.home, R.drawable.ic_home),
    Activity(R.string.open_activity, R.drawable.ic_history),
    Blocked(R.string.menu_blocked_apps, R.drawable.ic_shield),
    Settings(R.string.settings, R.drawable.ic_settings),
}

@Composable
private fun ConnectedScreens(
    haze: HazeState,
    palette: Palette,
    state: MainUiState,
    modifier: Modifier,
    onPause: (Boolean) -> Unit,
    onScan: () -> Unit,
    onUnpair: (String) -> Unit,
    onActivityFilter: (ActivityFilter) -> Unit,
    onClearActivity: () -> Unit,
    onAbout: () -> Unit,
) {
    val navController = rememberNavController()
    val entry by navController.currentBackStackEntryAsState()
    val duration = integerResource(android.R.integer.config_shortAnimTime)
    val inset = Modifier.padding(horizontal = 16.dp)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        NavHost(
            navController,
            startDestination = Page.Home.name,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            enterTransition = {
                val from = Page.valueOf(requireNotNull(initialState.destination.route))
                val to = Page.valueOf(requireNotNull(targetState.destination.route))
                val direction = if (to > from) SlideDirection.Start else SlideDirection.End
                slideIntoContainer(direction, tween(duration))
            },
            exitTransition = {
                scaleOut(tween(duration), targetScale = 0.92f) + fadeOut(tween(duration))
            },
        ) {
            composable(Page.Home.name) {
                Column(inset.fillMaxSize()) {
                    PageTitle(palette, stringResource(R.string.app_name))
                    Spacer(Modifier.height(14.dp))
                    ControlStatus(haze, palette, state, Modifier.weight(1f))
                    Spacer(Modifier.height(22.dp))
                    ActionButton(
                        palette, stringResource(if (state.paused) R.string.resume_control else R.string.pause_control),
                        onClick = { onPause(!state.paused) },
                        wide = true,
                        icon = if (state.paused) R.drawable.ic_resume else R.drawable.ic_pause,
                    )
                }
            }
            composable(Page.Activity.name) {
                ActivityScreen(haze, palette, state.activity, onActivityFilter, onClearActivity)
            }
            composable(Page.Blocked.name) { Box(inset) { BlockedAppsScreen(haze, palette) } }
            composable(Page.Settings.name) {
                Column(inset.fillMaxSize().fadingVerticalScroll()) {
                    PageTitle(palette, stringResource(R.string.settings))
                    Spacer(Modifier.height(8.dp))
                    Computers(haze, palette, state, onScan, onUnpair)
                    Spacer(Modifier.height(12.dp))
                    GlassCard(haze, palette) { SettingsRow(palette, stringResource(R.string.about_fingertip), onAbout) }
                }
            }
        }
        NavigationBar(
            modifier = inset.glass(haze, palette.ground),
            containerColor = Color.Transparent,
            windowInsets = WindowInsets(0),
        ) {
            Page.entries.forEach { destination ->
                val selected = entry?.destination?.route == destination.name
                NavigationBarItem(
                    selected = selected,
                    onClick = {
                        if (selected) return@NavigationBarItem
                        navController.navigate(destination.name) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    icon = { Icon(painterResource(destination.icon), contentDescription = null) },
                    label = { Text(stringResource(destination.label), textAlign = TextAlign.Center) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = palette.text, selectedTextColor = palette.text,
                        unselectedIconColor = palette.muted, unselectedTextColor = palette.muted,
                        indicatorColor = Color.White.copy(alpha = 0.2f),
                    ),
                )
            }
        }
    }
}

@Composable
private fun PageTitle(palette: Palette, title: String) {
    Box(Modifier.height(48.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
        Text(title, color = palette.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Computers(
    haze: HazeState,
    palette: Palette,
    state: MainUiState,
    onScan: () -> Unit,
    onUnpair: (String) -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    GlassCard(haze, palette) {
        Text(stringResource(R.string.paired_computers), color = palette.muted, fontSize = 13.sp)
        for (computer in state.pairings) {
            val status = when (state.connections[computer.url]) {
                ConnectionStatus.Ready -> R.string.computer_connected
                ConnectionStatus.Connecting -> R.string.computer_connecting
                ConnectionStatus.Unverified -> R.string.computer_unverified
                ConnectionStatus.Rejected -> R.string.rejected_title
                ConnectionStatus.Idle, null -> R.string.computer_offline
            }
            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_computer), null, Modifier.size(20.dp), tint = palette.text)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(state.label(computer), color = palette.text, fontSize = 15.sp)
                    Text(stringResource(status), color = palette.muted, fontSize = 13.sp)
                }
                ActionButton(palette, stringResource(R.string.menu_unpair), { selected = computer.url })
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.2f))
        }
        val progress = state.pairingStatus as? PairingStatus.InProgress
        ActionButton(palette, onScan, Modifier.fillMaxWidth(), enabled = !state.pairingNow) {
            Text(
                if (progress == null) stringResource(R.string.pair_another) else stringResource(R.string.step_pair_in_progress, progress.serverName),
                fontSize = 15.sp, modifier = Modifier.weight(1f),
            )
        }
        state.failure?.let { Text(failureText(it), color = palette.text, fontSize = 14.sp) }
    }
    state.pairings.find { it.url == selected }?.let { computer ->
        ConfirmationDialog(
            palette,
            title = stringResource(R.string.unpair_title, state.label(computer)),
            message = stringResource(if (state.pairings.size == 1) R.string.unpair_warning else R.string.unpair_one_warning),
            confirmLabel = stringResource(R.string.menu_unpair),
            onConfirm = {
                selected = null
                onUnpair(computer.url)
            },
            onCancel = { selected = null },
        )
    }
}

@Composable
private fun SettingsRow(palette: Palette, text: String, onClick: () -> Unit) {
    ActionButton(palette, onClick, Modifier.fillMaxWidth()) {
        Text(text, color = palette.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Text("›", color = palette.muted, fontSize = 18.sp)
    }
}

/** The card grows from [origin] with the same spring as the state colors; the scrim around it only fades. */
internal fun AnimatedVisibilityScope.popIn(origin: TransformOrigin): Modifier = Modifier.animateEnterExit(
    enter = scaleIn(spring(dampingRatio = 0.8f, stiffness = 400f), initialScale = 0.88f, transformOrigin = origin),
    exit = scaleOut(spring(stiffness = 600f), targetScale = 0.92f, transformOrigin = origin),
)

@Composable
private fun AnimatedVisibilityScope.About(haze: HazeState, palette: Palette, version: String, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    Box(
        Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.35f))
            .pointerInput(Unit) { detectTapGestures { onClose() } }
            .systemBarsPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            popIn(TransformOrigin.Center)
                .fillMaxWidth()
                .glass(haze, palette.ground)
                .fadingVerticalScroll()
                .pointerInput(Unit) { detectTapGestures { } } // Taps on the card must not close it.
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(88.dp).clip(RoundedCornerShape(24.dp)).background(colorResource(R.color.ic_launcher_background)),
                contentAlignment = Alignment.Center,
            ) {
                Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.size(132.dp))
            }
            Text(stringResource(R.string.app_name), color = palette.text, fontSize = 26.sp, fontWeight = FontWeight.Medium)
            Text(stringResource(R.string.about_version, version), color = palette.muted, fontSize = 14.sp)
            Text(
                stringResource(R.string.privacy_notice),
                color = palette.text, fontSize = 15.sp, lineHeight = 22.sp, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            ActionButton(palette, stringResource(R.string.close), onClose, wide = true)
        }
    }
}

@Composable
private fun TopRow(palette: Palette, onMenu: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.app_name), color = palette.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.weight(1f))
        val more = stringResource(R.string.menu_more)
        ActionButton(palette, onMenu, Modifier.size(48.dp).semantics { contentDescription = more }) {
            Text("⋮", color = palette.text, fontSize = 22.sp)
        }
    }
}

// Drawn in the app's own window, not as a popup, so the glass can blur the backdrop.
@Composable
private fun AnimatedVisibilityScope.Menu(
    haze: HazeState,
    palette: Palette,
    onBlockedApps: () -> Unit,
    onAbout: () -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { onClose() } }
            .systemBarsPadding()
            .padding(top = 48.dp, end = 16.dp),
        contentAlignment = Alignment.TopEnd,
    ) {
        Column(
            popIn(TransformOrigin(1f, 0f))
                .width(200.dp)
                .glass(haze, palette.ground, RoundedCornerShape(20.dp))
                .pointerInput(Unit) { detectTapGestures { } } // Taps on the card must not close it.
                .padding(vertical = 6.dp),
        ) {
            MenuItem(palette, stringResource(R.string.menu_blocked_apps)) {
                onClose()
                onBlockedApps()
            }
            MenuItem(palette, stringResource(R.string.menu_about)) {
                onClose()
                onAbout()
            }
        }
    }
}

@Composable
private fun MenuItem(palette: Palette, label: String, onClick: () -> Unit) {
    ActionButton(palette, onClick, Modifier.fillMaxWidth()) {
        Text(label, fontSize = 16.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ControlStatus(haze: HazeState, palette: Palette, state: MainUiState, modifier: Modifier) {
    val active = !state.paused && state.controller != null
    val (icon, title) = when {
        state.paused -> R.drawable.ic_pause to stringResource(R.string.paused_title)
        state.controller != null -> R.drawable.ic_control to stringResource(R.string.connected_title_working, state.controller)
        else -> R.drawable.ic_fingertip to stringResource(R.string.connected_title)
    }
    Column(
        modifier.fillMaxWidth().glass(haze, palette.ground).fadingVerticalScroll().padding(20.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(132.dp).background(Color.White.copy(alpha = if (active) 0.13f else 0.04f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(104.dp).background(if (active) palette.text else Color.White.copy(alpha = 0.09f), CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.32f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(icon), null, Modifier.size(if (active) 80.dp else 52.dp), tint = if (active) palette.ground else palette.text)
            }
        }
        Spacer(Modifier.height(22.dp))
        Text(
            title, color = palette.text, fontSize = 30.sp, lineHeight = 34.sp,
            fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_computer), null, Modifier.size(18.dp), tint = palette.muted)
            Spacer(Modifier.width(8.dp))
            Text(
                state.computer?.let(state::label) ?: stringResource(R.string.connected_count, state.connected.size),
                color = palette.muted, fontSize = 14.sp, lineHeight = 20.sp,
            )
        }
    }
}

@Composable
private fun Hero(haze: HazeState, palette: Palette, title: String, text: String) {
    Column(Modifier.fillMaxWidth().glass(haze, palette.ground).padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier.padding(bottom = 4.dp).size(48.dp).background(Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) { Text("⇄", color = palette.text, fontSize = 22.sp) }
        Text(title, color = palette.text, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Medium)
        Text(text, color = palette.muted, fontSize = 15.sp, lineHeight = 22.sp)
    }
}

@Composable
private fun TailscaleStep(palette: Palette, number: Int, state: Tailscale, onOpen: () -> Unit) {
    StepRow(
        palette, number,
        title = stringResource(if (state == Tailscale.On) R.string.step_tailscale_done else R.string.step_tailscale_title),
        subtitle = stringResource(
            when (state) {
                Tailscale.Missing -> R.string.step_tailscale_missing
                Tailscale.Off -> R.string.step_tailscale_off
                Tailscale.On -> R.string.step_tailscale_on
            },
        ),
        done = state == Tailscale.On,
    ) {
        ActionButton(palette, stringResource(if (state == Tailscale.Missing) R.string.get else R.string.open), onOpen)
    }
}

@Composable
private fun failureText(failure: PairingFailure): String = stringResource(
    when (failure) {
        PairingFailure.BadToken -> R.string.pair_failed_bad_token
        PairingFailure.Tailnet -> R.string.waiting_tailnet
        PairingFailure.Unreachable -> R.string.pair_failed_unreachable
        PairingFailure.Other -> R.string.pair_failed_other
    },
)
