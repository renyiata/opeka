package app.opeka.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton as MaterialOutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import app.opeka.mobile.data.LoggedSport
import androidx.compose.material3.Card as MaterialCard

/** Only the light look needs edges: there, a pale card would fade into the page (UI-16). */
private fun edge(color: Color) = if (Brick.isLight) BorderStroke(1.dp, color) else null

@Composable
fun Card(modifier: Modifier = Modifier, shape: Shape = CardDefaults.shape, content: @Composable ColumnScope.() -> Unit) =
    MaterialCard(modifier, shape, border = edge(Brick.edge), content = content)

/** A card to tap, in the color of its [sport] (UI-3). */
@Composable
fun SportCard(sport: LoggedSport, open: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = MaterialCard(
    open, modifier, colors = CardDefaults.cardColors(containerColor = Brick.of(sport), contentColor = Brick.text), border = edge(Brick.frameOf(sport)), content = content,
)

/** The edge of something small in the color of its [sport]. */
fun Modifier.sportEdge(sport: LoggedSport, shape: Shape) = if (Brick.isLight) border(1.dp, Brick.frameOf(sport), shape) else this

/** Behind a small effort graph on a colored card. */
fun Modifier.graphBox() = background(Brick.background, RoundedCornerShape(8.dp)).padding(8.dp)

@Composable
fun Card(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    MaterialCard(onClick, modifier, border = edge(Brick.edge), content = content)

/** Every button beside the main one. In the light look it has a tone of its own (UI-16). */
@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.outlinedShape,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(containerColor = Brick.button),
    border: BorderStroke? = ButtonDefaults.outlinedButtonBorder(enabled),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) = MaterialOutlinedButton(onClick, modifier, enabled, shape, colors, border = border, contentPadding = contentPadding, content = content)
