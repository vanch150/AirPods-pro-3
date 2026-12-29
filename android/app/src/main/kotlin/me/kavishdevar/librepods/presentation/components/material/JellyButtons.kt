/** The Material buttons the app uses, with one difference: they can be pulled like jelly, see [jelly]. */
package me.kavishdevar.librepods.presentation.components.material

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.material3.Button as MaterialButton
import androidx.compose.material3.FilledIconButton as MaterialFilledIconButton
import androidx.compose.material3.FilledTonalButton as MaterialFilledTonalButton
import androidx.compose.material3.FilledTonalIconButton as MaterialFilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton as MaterialFilledTonalIconToggleButton
import androidx.compose.material3.FilterChip as MaterialFilterChip
import androidx.compose.material3.IconButton as MaterialIconButton
import androidx.compose.material3.OutlinedButton as MaterialOutlinedButton
import androidx.compose.material3.OutlinedIconButton as MaterialOutlinedIconButton
import androidx.compose.material3.TextButton as MaterialTextButton

@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shapes: ButtonShapes = ButtonDefaults.shapes(),
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit
) = MaterialButton(
    onClick = onClick, shapes = shapes.steady(), modifier = modifier.jelly(enabled), enabled = enabled,
    colors = colors, contentPadding = contentPadding, content = content
)

@Composable
fun FilledTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shapes: ButtonShapes = ButtonDefaults.shapes(),
    colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit
) = MaterialFilledTonalButton(
    onClick = onClick, shapes = shapes.steady(), modifier = modifier.jelly(enabled), enabled = enabled,
    colors = colors, contentPadding = contentPadding, content = content
)

@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shapes: ButtonShapes = ButtonDefaults.shapes(),
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit
) = MaterialOutlinedButton(
    onClick = onClick, shapes = shapes.steady(), modifier = modifier.jelly(enabled), enabled = enabled,
    colors = colors, contentPadding = contentPadding, content = content
)

@Composable
fun TextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shapes: ButtonShapes = ButtonDefaults.shapes(),
    colors: ButtonColors = ButtonDefaults.textButtonColors(),
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    content: @Composable RowScope.() -> Unit
) = MaterialTextButton(
    onClick = onClick, shapes = shapes.steady(), modifier = modifier.jelly(enabled), enabled = enabled,
    colors = colors, contentPadding = contentPadding, content = content
)

@Composable
fun IconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shapes: IconButtonShapes = IconButtonDefaults.shapes(),
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
    content: @Composable () -> Unit
) = MaterialIconButton(
    onClick = onClick, shapes = shapes.steady(), modifier = modifier.jelly(enabled), enabled = enabled, colors = colors, content = content
)

@Composable
fun FilledIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shapes: IconButtonShapes = IconButtonDefaults.shapes(),
    colors: IconButtonColors = IconButtonDefaults.filledIconButtonColors(),
    content: @Composable () -> Unit
) = MaterialFilledIconButton(
    onClick = onClick, shapes = shapes.steady(), modifier = modifier.jelly(enabled), enabled = enabled, colors = colors, content = content
)

@Composable
fun FilledTonalIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shapes: IconButtonShapes = IconButtonDefaults.shapes(),
    colors: IconButtonColors = IconButtonDefaults.filledTonalIconButtonColors(),
    content: @Composable () -> Unit
) = MaterialFilledTonalIconButton(
    onClick = onClick, shapes = shapes.steady(), modifier = modifier.jelly(enabled), enabled = enabled, colors = colors, content = content
)

@Composable
fun OutlinedIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shapes: IconButtonShapes = IconButtonDefaults.shapes(),
    content: @Composable () -> Unit
) = MaterialOutlinedIconButton(
    onClick = onClick, shapes = shapes.steady(), modifier = modifier.jelly(enabled), enabled = enabled, content = content
)

@Composable
fun FilledTonalIconToggleButton(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = IconButtonDefaults.filledShape,
    content: @Composable () -> Unit
) = MaterialFilledTonalIconToggleButton(
    checked = checked, onCheckedChange = onCheckedChange, modifier = modifier.jelly(enabled), enabled = enabled, shape = shape,
    content = content
)

@Composable
fun FilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: @Composable (() -> Unit)? = null
) = MaterialFilterChip(
    selected = selected, onClick = onClick, label = label, modifier = modifier.jelly(enabled), enabled = enabled, leadingIcon = leadingIcon
)

/** Pressed they would turn into squares, and that fights with the stretching. */
private fun ButtonShapes.steady() = ButtonShapes(shape, shape)
private fun IconButtonShapes.steady() = IconButtonShapes(shape, shape)
