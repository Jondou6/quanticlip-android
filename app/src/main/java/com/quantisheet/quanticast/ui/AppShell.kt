package com.quantisheet.quanticast.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import com.quantisheet.quanticast.core.Store
import kotlinx.coroutines.delay

/** Three tabs in a floating capsule, as on iPhone. */
@Composable
fun AppShell(record: (Boolean) -> Unit, stop: () -> Unit) {
    val p = LocalPalette.current
    val c = androidx.compose.ui.platform.LocalContext.current
    val touch = remember { hasTouch(c) }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(p.page)) {
    val wide = maxWidth >= 840.dp && maxWidth > maxHeight
    val tabs = remember { androidx.compose.ui.focus.FocusRequester() }
    val entry = remember { androidx.compose.ui.focus.FocusRequester() }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    androidx.compose.runtime.CompositionLocalProvider(LocalWide provides wide, LocalTouch provides touch, LocalPageEntry provides entry) {
        AnimatedContent(Store.tab, Modifier.onPreviewKeyEvent { e ->
            // With a remote, Up from anywhere near the top of a page reaches the tabs. Scrolling lists would otherwise keep the key.
            if (e.type == KeyEventType.KeyDown) android.util.Log.i("QuantiClip", "key ${e.key} taken=${Arrows.taken}")
            if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp && !Arrows.taken) { if (!focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Up)) runCatching { tabs.requestFocus() }; true } else false
        }, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "tab") { t ->
            when (t) {
                Store.Tab.Record -> RecordScreen(record, stop)
                Store.Tab.Snap -> SnapScreen()
                Store.Tab.Guide -> GuideScreen()
            }
        }
        // On a wide, short screen the bar sits at the top beside the title, so it never covers the page.
        if (wide) TabBar(tabs, entry, Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.statusBars).padding(top = 18.dp))
        else TabBar(tabs, entry, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 10.dp))
        Note(Modifier.align(if (wide) Alignment.BottomCenter else Alignment.TopCenter).windowInsetsPadding(if (wide) WindowInsets.navigationBars else WindowInsets.statusBars).padding(vertical = 12.dp))
    }
    }
    Store.problem?.let { why ->
        AlertDialog(onDismissRequest = { Store.problem = null }, confirmButton = { TextAction("OK", strong = true) { Store.problem = null } },
            text = { Text(why, style = Type.body, color = p.ink) }, containerColor = p.raised, shape = RoundedCornerShape(24.dp))
    }
}

@Composable
private fun TabBar(focus: androidx.compose.ui.focus.FocusRequester, entry: androidx.compose.ui.focus.FocusRequester, modifier: Modifier) {
    val p = LocalPalette.current
    Row(
        modifier.shadow(12.dp, CircleShape, ambientColor = p.shadow, spotColor = p.shadow).clip(CircleShape).background(p.raised)
            .border(BorderStroke(0.75.dp, p.hairline), CircleShape).padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // Left and right stay on the bar with a remote; plain focus search could jump down into the page.
        val each = remember { List(3) { androidx.compose.ui.focus.FocusRequester() } }
        Tab(Store.Tab.Record, "Record", Glyph.Record, focus, entry, each, 0)
        Tab(Store.Tab.Snap, "Snap", Glyph.Snap, focus, entry, each, 1)
        Tab(Store.Tab.Guide, "Guide", Glyph.Guide, focus, entry, each, 2)
    }
}

@Composable
private fun Tab(t: Store.Tab, name: String, icon: androidx.compose.ui.graphics.vector.ImageVector, focus: androidx.compose.ui.focus.FocusRequester, entry: androidx.compose.ui.focus.FocusRequester, each: List<androidx.compose.ui.focus.FocusRequester>, i: Int) {
    val p = LocalPalette.current; val on = Store.tab == t
    val tint by animateColorAsState(if (on) Red else p.ink, spring(stiffness = 600f), label = "tint")
    val bg by animateColorAsState(if (on) p.fill else p.fill.copy(alpha = 0f), spring(stiffness = 600f), label = "bg")
    val src = remember { MutableInteractionSource() }
    Column(
        Modifier.width(92.dp).then(if (on) Modifier.focusRequester(focus) else Modifier).focusRequester(each[i])
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionLeft -> { if (i > 0) runCatching { each[i - 1].requestFocus() }; true }
                    Key.DirectionRight -> { if (i < each.lastIndex) runCatching { each[i + 1].requestFocus() }; true }
                    Key.DirectionDown, Key.DirectionUp -> { runCatching { entry.requestFocus() }; true } // into the page (the bar sits at the top on a TV)
                    else -> false
                }
            }
            .ring(src, CircleShape).clip(CircleShape).background(bg).clickable(src, null, role = Role.Tab) { Store.tab = t }
            .semantics { selected = on }.testTag("tab-$name").padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = tint)
        Spacer(Modifier.height(3.dp))
        Text(name, style = Type.caption, color = tint)
    }
}

/** Set while a control that uses the arrows itself (a guide picture's spot) has the focus. */
object Arrows { var taken = false }

/** A short confirmation that slides in at the top, then goes. */
@Composable
private fun Note(modifier: Modifier) {
    val p = LocalPalette.current; val n = Store.note
    LaunchedEffect(n) { if (n != null) { delay(3500); Store.note = null } }
    AnimatedVisibility(n != null, modifier, enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
        Row(
            Modifier.shadow(18.dp, CircleShape, ambientColor = p.shadow, spotColor = p.shadow).clip(CircleShape).background(p.raised).border(BorderStroke(0.75.dp, p.hairline), CircleShape)
                .padding(horizontal = 18.dp, vertical = 11.dp).testTag("note"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(20.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color(0xFF34C759)), contentAlignment = Alignment.Center) { Icon(Glyph.Check, null, Modifier.size(14.dp), tint = androidx.compose.ui.graphics.Color.White) }
            Spacer(Modifier.width(10.dp)); Text(n ?: "", style = Type.callout, color = p.ink)
        }
    }
}

/** The page under a large title, with room for the tab bar. */
@Composable
fun Page(title: String, modifier: Modifier = Modifier, wideContent: Boolean = false, trailing: @Composable () -> Unit = {}, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    val p = LocalPalette.current; val wide = LocalWide.current
    androidx.compose.foundation.lazy.LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 20.dp, end = 20.dp, bottom = if (wide) 40.dp else 120.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item {
            Row((if (wide && wideContent) Modifier.widthWide() else Modifier.widthMax()).windowInsetsPadding(WindowInsets.statusBars).padding(top = 28.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = Type.large, color = p.ink, modifier = Modifier.weight(1f)); trailing()
            }
        }
        content()
    }
}

/** Pages read best at phone width, also on tablets. */
fun Modifier.widthMax() = this.widthIn(max = 640.dp).fillMaxWidth()

/** Two columns side by side on a wide screen. */
fun Modifier.widthWide() = this.widthIn(max = 1080.dp).fillMaxWidth()
