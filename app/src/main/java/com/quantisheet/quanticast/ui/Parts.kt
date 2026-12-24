package com.quantisheet.quanticast.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val Card = RoundedCornerShape(22.dp)

/** A white card with a hairline edge and a soft, low shadow. */
@Composable
fun Panel(modifier: Modifier = Modifier, padding: Dp = 20.dp, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(
        modifier
            .shadow(if (p.dark) 0.dp else 6.dp, Card, ambientColor = p.shadow, spotColor = p.shadow)
            .clip(Card).background(p.card).border(BorderStroke(0.75.dp, p.hairline), Card)
            .padding(padding),
        content = content,
    )
}

/** Presses sink a little, with a spring. */
@Composable
fun Modifier.press(source: MutableInteractionSource): Modifier {
    val down by source.collectIsPressedAsState()
    val k by animateFloatAsState(if (down) 0.96f else 1f, spring(dampingRatio = 0.6f, stiffness = 700f), label = "press")
    return this.scale(k)
}

/** Where the remote's focus is: the control lifts a little and gets a clear ring, as on a TV. Rows inside a panel keep [lift] at 1, or the panel's edge would cut them off. */
@Composable
fun Modifier.ring(source: MutableInteractionSource, shape: androidx.compose.ui.graphics.Shape, color: Color = Red, lift: Float = 1.05f): Modifier {
    val on by source.collectIsFocusedAsState()
    val k by animateFloatAsState(if (on) lift else 1f, spring(dampingRatio = 0.7f, stiffness = 500f), label = "lift")
    // The same modifiers whether focused or not, so the focus itself is never rebuilt when the ring appears.
    return this.scale(k).border(BorderStroke(3.dp, if (on) color else Color.Transparent), shape)
}

/** The capsule buttons. The red one is kept for the main action on a screen. */
@Composable
fun Pill(text: String, modifier: Modifier = Modifier, primary: Boolean = false, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current; val src = remember { MutableInteractionSource() }; val haptic = LocalHapticFeedback.current
    val bg = if (primary) Modifier.background(Brush.verticalGradient(listOf(RedTop, RedBottom))) else Modifier.background(p.fill)
    Row(
        modifier.press(src).ring(src, CircleShape, if (primary) p.ink else Red).alpha(if (enabled) 1f else 0.4f)
            .then(if (primary && !p.dark) Modifier.shadow(10.dp, CircleShape, ambientColor = Red.copy(alpha = 0.35f), spotColor = Red.copy(alpha = 0.45f)) else Modifier)
            .clip(CircleShape).then(bg)
            .then(if (primary) Modifier.border(BorderStroke(0.75.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.Transparent))), CircleShape) else Modifier)
            .clickable(src, null, enabled = enabled, role = Role.Button) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onClick() }
            .defaultMinSize(minHeight = 50.dp).padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        val c = if (primary) Color.White else p.ink
        if (icon != null) { Icon(icon, null, Modifier.size(20.dp), tint = c); Spacer(Modifier.width(8.dp)) }
        Text(text, style = Type.headline, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A round icon-only button with a name for screen readers. */
@Composable
fun Round(icon: ImageVector, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color = LocalPalette.current.ink, filled: Boolean = true, size: Dp = 40.dp, onClick: () -> Unit) {
    val p = LocalPalette.current; val src = remember { MutableInteractionSource() }
    Box(
        modifier.press(src).ring(src, CircleShape).size(size).clip(CircleShape).then(if (filled) Modifier.background(p.fill) else Modifier)
            .clickable(src, null, enabled = enabled, role = Role.Button, onClick = onClick).alpha(if (enabled) 1f else 0.32f)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(size * 0.55f), tint = tint) }
}

/** Plain text that acts as a button, as in a toolbar. */
@Composable
fun TextAction(text: String, modifier: Modifier = Modifier, color: Color = Red, strong: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    Text(text, style = if (strong) Type.headline else Type.body, color = color, modifier = modifier.ring(src, RoundedCornerShape(8.dp)).alpha(if (enabled) 1f else 0.35f).clip(RoundedCornerShape(8.dp)).clickable(src, androidx.compose.foundation.LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp))
}

@Composable
fun Hint(icon: ImageVector, text: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Row(modifier, verticalAlignment = Alignment.Top) {
        Icon(icon, null, Modifier.padding(top = 1.dp).size(18.dp), tint = p.soft); Spacer(Modifier.width(10.dp))
        Text(text, style = Type.footnote, color = p.soft)
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = Type.caption, color = LocalPalette.current.soft, modifier = modifier.padding(start = 4.dp, bottom = 8.dp))
}

/** The big icon, title and words at the top of Snap and Guide. */
@Composable
fun Lead(icon: ImageVector, title: String, words: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(76.dp).clip(RoundedCornerShape(22.dp)).background(Red.copy(alpha = if (p.dark) 0.18f else 0.08f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(40.dp), tint = Red)
        }
        Spacer(Modifier.height(18.dp))
        Text(title, style = Type.title, color = p.ink, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(words, style = Type.callout, color = p.soft, textAlign = TextAlign.Center, modifier = Modifier.widthIn480())
    }
}

fun Modifier.widthIn480() = this.widthIn(max = 480.dp)

@Composable
fun Divider(modifier: Modifier = Modifier) { Box(modifier.fillMaxWidth().height(0.75.dp).background(LocalPalette.current.hairline)) }

@Composable
fun RowScope.Grow() = Spacer(Modifier.weight(1f))
