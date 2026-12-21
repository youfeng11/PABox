package com.youfeng.pabox.ui.launcher

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.youfeng.pabox.BuildConfig
import com.youfeng.pabox.R
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.domain.launch.DesktopMode
import com.youfeng.pabox.domain.launch.LaunchPlan
import com.youfeng.pabox.domain.launch.SteamAccountState
import com.youfeng.pabox.ui.common.EdgeToEdgePage
import com.youfeng.pabox.ui.common.PABoxTheme
import com.youfeng.pabox.ui.common.summaryResource
import com.youfeng.pabox.ui.common.touchTarget

private val PageMargin = 16.dp
private val PaneMargin = 24.dp
private val LinkGap = 12.dp
private val CompactGap = 8.dp
private val MaxHomeWidth = 1040.dp
private const val MaxTileFontScale = 1.25f

private enum class LinkLayout { List, Tiles, CompactTiles }

@Composable
internal fun LauncherScreen(
    plan: LaunchPlan?,
    onPrimary: () -> Unit,
    onWorkshop: () -> Unit,
    onGitHub: () -> Unit,
    onSettings: () -> Unit = {},
    accountState: SteamAccountState = SteamAccountState.STOPPED,
    onAccount: () -> Unit = {},
    settings: GameSettings = GameSettings(),
) {
    EdgeToEdgePage {
        // The scroll container gives us an unbounded maxHeight and an inset-safe minimum height.
        val density = LocalDensity.current
        val viewport = with(density) { constraints.minHeight.toDp() }
        val twoPanes = maxWidth >= 600.dp
        val short = twoPanes && viewport < 480.dp
        val linkLayout = when {
            density.fontScale > MaxTileFontScale || maxWidth < 352.dp -> LinkLayout.List
            short -> LinkLayout.CompactTiles
            twoPanes -> LinkLayout.List
            else -> LinkLayout.Tiles
        }
        val links = @Composable {
            HomeLinks(plan, accountState, settings, linkLayout, onWorkshop, onAccount, onSettings, onGitHub)
        }
        if (short) {
            // Keep the primary action above the shortcuts, even with multiline installation terms.
            Row(
                Modifier.widthIn(max = MaxHomeWidth).fillMaxWidth().padding(horizontal = PaneMargin),
                horizontalArrangement = Arrangement.spacedBy(PageMargin),
            ) {
                val pane = Modifier.weight(1f).heightIn(min = viewport).padding(vertical = CompactGap)
                val spacing = Arrangement.spacedBy(CompactGap, Alignment.CenterVertically)
                Column(pane, verticalArrangement = spacing) {
                    LauncherBar()
                    GameCover(Modifier.clip(MaterialTheme.shapes.extraLarge))
                }
                Column(pane, verticalArrangement = spacing) {
                    LaunchCard(plan, onPrimary, compact = true)
                    links()
                }
            }
        } else {
            val margin = if (twoPanes) PaneMargin else PageMargin
            Column(
                Modifier.widthIn(max = if (twoPanes) MaxHomeWidth else 536.dp).fillMaxWidth()
                    .heightIn(min = viewport).padding(bottom = PaneMargin),
                verticalArrangement = if (twoPanes) Arrangement.Center else Arrangement.Top,
            ) {
                LauncherBar(Modifier.padding(horizontal = margin - PageMargin))
                val body = Modifier.padding(horizontal = margin, vertical = CompactGap)
                if (twoPanes) {
                    Row(
                        body,
                        horizontalArrangement = Arrangement.spacedBy(PageMargin),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LaunchCard(plan, onPrimary, Modifier.weight(1f))
                        Box(Modifier.weight(1f)) { links() }
                    }
                } else {
                    Column(body, verticalArrangement = Arrangement.spacedBy(PageMargin)) {
                        LaunchCard(plan, onPrimary)
                        links()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LauncherBar(modifier: Modifier = Modifier) {
    TopAppBar(
        modifier = modifier,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LinkGap),
            ) {
                Image(
                    painterResource(R.drawable.pabox_logo), null,
                    Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                )
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
            }
        },
        actions = {
            Text(
                "v${BuildConfig.VERSION_NAME}",
                Modifier.padding(end = LinkGap),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
        windowInsets = WindowInsets(0), // Already consumed by EdgeToEdgePage.
    )
}

@Composable
private fun GameCover(modifier: Modifier = Modifier) {
    Image(
        painterResource(R.drawable.game_header),
        contentDescription = stringResource(R.string.steam_game_title),
        modifier = modifier.fillMaxWidth().aspectRatio(460f / 215f).semantics { heading() },
        contentScale = ContentScale.Fit,
    )
}

@Composable
private fun LaunchCard(
    plan: LaunchPlan?,
    onPrimary: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        if (!compact) GameCover()
        Column(
            Modifier.fillMaxWidth().padding(if (compact) LinkGap else PageMargin),
            verticalArrangement = Arrangement.spacedBy(if (compact) CompactGap else PageMargin),
        ) {
            if (plan != null) LaunchStatus(plan, compact)
            Button(
                onClick = onPrimary,
                enabled = plan != null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) {
                when {
                    plan == null -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    plan.destination == DesktopMode.GAME -> Icon(Icons.Filled.PlayArrow, null, Modifier.size(24.dp))
                    else -> Icon(painterResource(R.drawable.ic_steam), null, Modifier.size(20.dp))
                }
                Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                Text(
                    stringResource(plan?.label ?: R.string.steam_preparing_game),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun LaunchStatus(plan: LaunchPlan, compact: Boolean) {
    val colors = MaterialTheme.colorScheme
    val local = plan == LaunchPlan.Unpack || plan == LaunchPlan.Local || plan == LaunchPlan.Offline
    Column(
        Modifier.fillMaxWidth().animateContentSize().semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (!compact) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(CompactGap)) {
                if (local) {
                    Icon(Icons.Filled.CheckCircle, null, Modifier.size(20.dp), tint = colors.tertiary)
                } else {
                    Icon(painterResource(R.drawable.ic_steam), null, Modifier.size(20.dp), tint = colors.secondary)
                }
                Text(
                    stringResource(if (local) R.string.launcher_local_game else R.string.steam_linux_platform),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
        val detail = stringResource(plan.detail)
        val text = if (plan.destination == DesktopMode.INSTALL) {
            AnnotatedString.fromHtml(
                detail,
                linkStyles = TextLinkStyles(
                    style = SpanStyle(color = colors.primary, textDecoration = TextDecoration.Underline),
                ),
            )
        } else {
            AnnotatedString(detail)
        }
        Text(
            text,
            color = if (plan == LaunchPlan.Retry || plan == LaunchPlan.SwitchAccount) colors.error else colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun HomeLinks(
    plan: LaunchPlan?,
    account: SteamAccountState,
    settings: GameSettings,
    layout: LinkLayout,
    onWorkshop: () -> Unit,
    onAccount: () -> Unit,
    onSettings: () -> Unit,
    onGitHub: () -> Unit,
) {
    val gap = if (layout == LinkLayout.CompactTiles) CompactGap else LinkGap
    val shortcut = account.takeIf { plan != null && (it.canUseWorkshop || plan.destination == DesktopMode.GAME) }
    Column(Modifier.fillMaxWidth()) {
        AnimatedContent(
            targetState = shortcut,
            contentKey = { it?.canUseWorkshop },
            label = "Steam shortcut",
        ) { state ->
            if (state != null) {
                val summary = when (state) {
                    SteamAccountState.READY -> R.string.steam_workshop_summary
                    SteamAccountState.OFFLINE -> R.string.steam_reconnect_summary
                    SteamAccountState.STOPPED, SteamAccountState.SIGNED_OUT,
                    SteamAccountState.CONNECTING -> R.string.steam_sign_in_summary
                    else -> state.summaryResource
                }
                HomeLink(
                    title = stringResource(if (state.canUseWorkshop) R.string.steam_workshop_web else R.string.steam_account_title),
                    summary = stringResource(summary),
                    icon = R.drawable.ic_steam,
                    onClick = if (state.canUseWorkshop) onWorkshop else onAccount,
                    modifier = Modifier.padding(bottom = gap),
                )
            }
        }
        val displaySummary = stringResource(
            R.string.launcher_settings_summary, "${settings.resolutionPercent}%", settings.frameRate.fps,
        )
        val settingsTitle = stringResource(R.string.launcher_settings)
        val github = stringResource(R.string.launcher_github)
        val source = stringResource(R.string.launcher_github_summary)
        if (layout == LinkLayout.List) {
            HomeLink(settingsTitle, displaySummary, R.drawable.ic_game_settings, onSettings)
            Spacer(Modifier.size(gap))
            HomeLink(github, source, R.drawable.ic_github, onGitHub, external = true)
        } else {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                val tile = Modifier.weight(1f).fillMaxHeight()
                HomeLink(settingsTitle, displaySummary, R.drawable.ic_game_settings, onSettings, tile, layout)
                HomeLink(github, source, R.drawable.ic_github, onGitHub, tile, layout, external = true)
            }
        }
    }
}

@Composable
private fun HomeLink(
    title: String,
    summary: String,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    layout: LinkLayout = LinkLayout.List,
    external: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val headline = @Composable { Text(title, style = MaterialTheme.typography.titleMedium) }
    val supporting = @Composable {
        Text(
            summary, color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Heading),
        )
    }
    val target = modifier.fillMaxWidth().touchTarget()
    // Give large text the full width below the icon instead of nesting it between two icons.
    if (layout == LinkLayout.List && LocalDensity.current.fontScale <= MaxTileFontScale) {
        ListItem(
            onClick = onClick,
            modifier = target,
            leadingContent = { LinkIcon(icon) },
            supportingContent = supporting,
            trailingContent = { LinkArrow(external) },
            shapes = ListItemDefaults.shapes(shape = MaterialTheme.shapes.large),
            colors = ListItemDefaults.colors(containerColor = colors.surfaceContainer),
            content = headline,
        )
        return
    }
    val compact = layout != LinkLayout.Tiles
    Card(
        onClick = onClick,
        modifier = target,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer),
    ) {
        Column(Modifier.padding(if (compact) LinkGap else PageMargin)) {
            if (compact) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(CompactGap),
                ) {
                    LinkIcon(icon, compact = true)
                    headline()
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LinkIcon(icon)
                    LinkArrow(external)
                }
                Spacer(Modifier.size(LinkGap))
                headline()
            }
            Spacer(Modifier.size(4.dp))
            supporting()
        }
    }
}

@Composable
private fun LinkIcon(@DrawableRes icon: Int, compact: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val (container, accent) = when (icon) {
        R.drawable.ic_steam -> colors.secondaryContainer to colors.secondary
        R.drawable.ic_game_settings -> colors.primaryContainer to colors.primary
        else -> colors.surfaceContainerHighest to colors.onSurfaceVariant
    }
    if (compact) {
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = accent)
        return
    }
    Surface(shape = CircleShape, color = container) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, Modifier.size(24.dp))
        }
    }
}

@Composable
private fun LinkArrow(external: Boolean) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    if (external) {
        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(20.dp).rotate(-45f), color)
    } else {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(24.dp), color)
    }
}

@Preview(name = "Local", widthDp = 392, heightDp = 820, locale = "zh")
@Composable
private fun LauncherLocalPreview() {
    PABoxTheme { LauncherScreen(LaunchPlan.Unpack, {}, {}, {}) }
}

@Preview(name = "Steam", widthDp = 880, heightDp = 400, uiMode = 0x20)
@Composable
private fun LauncherSteamPreview() {
    PABoxTheme { LauncherScreen(LaunchPlan.Online, {}, {}, {}, accountState = SteamAccountState.READY) }
}

@Preview(name = "Install", widthDp = 320, heightDp = 640)
@Composable
private fun LauncherInstallPreview() {
    PABoxTheme { LauncherScreen(LaunchPlan.Install, {}, {}, {}, accountState = SteamAccountState.READY) }
}
