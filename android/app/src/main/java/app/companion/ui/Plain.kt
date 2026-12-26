package app.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.ui.theme.Tokens

/**
 * The original (v0.4.1) look: system font, light text on the dark deck palette, rounded panels, pill buttons.
 * Text over scenery carries a soft shadow instead of a bar behind it.
 */
private val SceneShadow = Shadow(Color.Black.copy(alpha = .75f), Offset(0f, 2f), 6f)

/** A short label (headings, button text, plaque lines): semibold, one line by default, ellipsised. */
@Composable
fun Label(text: String, modifier: Modifier = Modifier, size: TextUnit = 14.sp, maxLines: Int = 1, align: TextAlign = TextAlign.Center,
          color: Color = Deck.text, weight: FontWeight = FontWeight.SemiBold) =
    Text(text, modifier, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        style = TextStyle(color = color, fontSize = size, fontWeight = weight, textAlign = align, lineHeight = size * 1.25f, shadow = SceneShadow))

/** A sentence (hints, explanations, bubbles). */
@Composable
fun Body(text: String, modifier: Modifier = Modifier, color: Color = Deck.text, size: TextUnit = 15.sp, align: TextAlign = TextAlign.Center,
         maxLines: Int = Int.MAX_VALUE) =
    Text(text, modifier, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        style = TextStyle(color = color, fontSize = size, textAlign = align, lineHeight = size * 1.3f, shadow = SceneShadow))

/** Pill button with its label (and optional icon); [primary] = accent fill. 48dp touch floor, shared press feedback. */
@Composable
fun Btn(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, icon: Int? = null, size: TextUnit = 14.sp,
        danger: Boolean = false) {
    val bg = when { danger -> Deck.danger; primary -> Deck.accent; else -> Deck.bezel }
    val fg = if (primary && !danger) Deck.onAccent else Deck.text
    Row(modifier.heightIn(min = 48.dp).semantics(mergeDescendants = true) { role = Role.Button }.pressable(onTap = onClick)
        .clip(RoundedCornerShape(Tokens.Radius.pill)).background(bg).padding(horizontal = 18.dp, vertical = 8.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        icon?.let { Ic(it, tint = fg, size = 18.dp) }
        Text(label, color = fg, fontSize = size, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A small rounded panel for a notice or a status line; [content] sits centred in a row. Sized to its content, never a full-width bar. */
@Composable
fun Plaque(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Row(modifier.clip(RoundedCornerShape(Tokens.Radius.md)).background(Deck.panel.copy(alpha = .92f)).padding(horizontal = 14.dp, vertical = 8.dp),
        Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically, content)

/** The dialog card. */
@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.clip(RoundedCornerShape(Tokens.Radius.lg)).background(Deck.panel).padding(20.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally, content)

/** A round chip with an [icon] in [tint]: checklist states, transport chips. */
@Composable
fun Chip(icon: Int, tint: Color, modifier: Modifier = Modifier, iconSize: Dp = 24.dp, desc: String? = null, bg: Color = Deck.bezel) =
    Box(modifier.then(if (desc != null) Modifier.semantics { contentDescription = desc } else Modifier).clip(CircleShape).background(bg), Alignment.Center) {
        Ic(icon, tint = tint, size = iconSize)
    }

/** Rounded dark surface behind a control or card (the original deck panel). */
fun Modifier.panel(color: Color = Deck.panel, radius: Dp = Tokens.Radius.md): Modifier = clip(RoundedCornerShape(radius)).background(color)
