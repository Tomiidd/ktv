package com.wildktv.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.wildktv.app.ui.theme.KtvBorderSubtle
import com.wildktv.app.ui.theme.KtvFocusHighlight
import com.wildktv.app.ui.theme.KtvGold
import com.wildktv.app.ui.theme.KtvSurface
import com.wildktv.app.ui.theme.KtvTextPrimary
import com.wildktv.app.ui.theme.KtvTextSecondary
import com.wildktv.app.ui.theme.isKtvLightTheme
import kotlinx.coroutines.delay

/** High-contrast focus color: electric yellow on dark skin, vivid blaze orange on light skin. */
val TvFocusHighlightColor: Color get() = KtvFocusHighlight

/**
 * Adds unmistakable TV remote D-pad focus highlight (electric yellow outer border + crisp white
 * inner rim + luminance lift + smooth pop-out zoom) while preserving normal touch clicks on phones.
 */
fun Modifier.tvFocusable(
    shape: Shape = RoundedCornerShape(10.dp),
    focusBorderColor: Color = TvFocusHighlightColor,
    focusBorderWidth: Dp = 3.5.dp,
    focusedScale: Float = 1.09f,
    enabled: Boolean = true,
    onFocused: (() -> Unit)? = null,
    onClick: () -> Unit
): Modifier = composed {
    var isFocused by remember { mutableStateOf(false) }
    val active = isFocused && enabled
    val scaleState = animateFloatAsState(
        targetValue = if (active) focusedScale else 1f,
        label = "tvFocusScale"
    )
    this
        .zIndex(if (active) 2f else 0f)
        .graphicsLayer {
            val s = scaleState.value
            scaleX = s
            scaleY = s
        }
        .onFocusChanged { state ->
            isFocused = state.isFocused
            if (state.isFocused) onFocused?.invoke()
        }
        .drawWithContent {
            drawContent()
            if (active) {
                val outerPx = focusBorderWidth.toPx()
                val innerPx = 1.5.dp.toPx()
                val outline = shape.createOutline(size, layoutDirection, this)
                drawOutline(outline, color = (if (isKtvLightTheme) focusBorderColor else Color.White).copy(alpha = 0.18f))
                drawOutline(outline, color = focusBorderColor, style = Stroke(width = outerPx))
                val insetPx = (outerPx * 0.7f).coerceAtMost(minOf(size.width, size.height) * 0.25f)
                if (insetPx > 0f && size.width > insetPx * 2f && size.height > insetPx * 2f) {
                    inset(insetPx) {
                        val innerOutline = shape.createOutline(size, layoutDirection, this)
                        drawOutline(innerOutline, color = Color.White.copy(alpha = 0.95f), style = Stroke(width = innerPx))
                    }
                }
            }
        }
        .clickable(enabled = enabled, onClick = onClick)
}

/**
 * IconButton with unmistakable circular electric-yellow + white TV focus highlight.
 */
@Composable
fun TvFocusIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 30.dp,
    onFocused: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val scaleState = animateFloatAsState(
        targetValue = if (isFocused) 1.18f else 1f,
        label = "tvIconScale"
    )
    Box(
        modifier = modifier
            .zIndex(if (isFocused) 2f else 0f)
            .size(size)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .background(if (isFocused) TvFocusHighlightColor.copy(alpha = 0.34f) else Color.Transparent)
            .drawWithContent {
                drawContent()
                if (isFocused) {
                    val outerPx = 3.dp.toPx()
                    val innerPx = 1.5.dp.toPx()
                    val outline = CircleShape.createOutline(this.size, layoutDirection, this)
                    drawOutline(outline, color = TvFocusHighlightColor, style = Stroke(width = outerPx))
                    val insetPx = outerPx * 0.7f
                    if (this.size.width > insetPx * 2f && this.size.height > insetPx * 2f) {
                        inset(insetPx) {
                            val inner = CircleShape.createOutline(this.size, layoutDirection, this)
                            drawOutline(inner, color = Color.White.copy(alpha = 0.95f), style = Stroke(width = innerPx))
                        }
                    }
                }
            }
            .onFocusChanged { state ->
                isFocused = state.isFocused
                if (state.isFocused) onFocused?.invoke()
            }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

/**
 * TV-friendly search/text input field:
 * - Moving TV remote D-pad focus onto it only shows a gold highlight border (NO auto-popup keyboard).
 * - Clicking OK / Confirm on TV remote (or tapping on phone) enters edit mode and opens the soft keyboard.
 * - Pressing Back, Search/Done, or leaving focus cleanly hides the keyboard and returns to browse mode.
 */
@Composable
fun TvSearchTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    imeAction: ImeAction = ImeAction.Search,
    onImeAction: (() -> Unit)? = null,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onDownKey: (() -> Boolean)? = null
) {
    var isEditing by remember { mutableStateOf(false) }
    var gainedFocusInEdit by remember { mutableStateOf(false) }
    var restoreBoxFocus by remember { mutableStateOf(false) }

    val boxFocusRequester = focusRequester
    val editFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    BackHandler(enabled = isEditing) {
        keyboardController?.hide()
        isEditing = false
        gainedFocusInEdit = false
        restoreBoxFocus = true
    }

    LaunchedEffect(isEditing) {
        if (isEditing) {
            gainedFocusInEdit = false
            delay(40)
            runCatching { editFocusRequester.requestFocus() }
            keyboardController?.show()
        } else if (restoreBoxFocus) {
            restoreBoxFocus = false
            delay(40)
            runCatching { boxFocusRequester.requestFocus() }
        }
    }

    if (isEditing) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier
                .focusRequester(editFocusRequester)
                .onFocusChanged { state ->
                    if (state.isFocused) {
                        gainedFocusInEdit = true
                    } else if (gainedFocusInEdit) {
                        keyboardController?.hide()
                        isEditing = false
                        gainedFocusInEdit = false
                    }
                },
            singleLine = true,
            placeholder = { Text(placeholder, fontSize = 13.sp) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = accentColor) },
            trailingIcon = {
                if (value.isNotEmpty()) {
                    IconButton(onClick = { onValueChange("") }) {
                        Icon(Icons.Default.Clear, contentDescription = "清除")
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = imeAction),
            keyboardActions = KeyboardActions(
                onSearch = {
                    keyboardController?.hide()
                    isEditing = false
                    gainedFocusInEdit = false
                    restoreBoxFocus = true
                    onImeAction?.invoke()
                },
                onDone = {
                    keyboardController?.hide()
                    isEditing = false
                    gainedFocusInEdit = false
                    restoreBoxFocus = true
                    onImeAction?.invoke()
                }
            ),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = KtvTextPrimary,
                unfocusedTextColor = KtvTextPrimary,
                focusedBorderColor = accentColor,
                unfocusedBorderColor = KtvBorderSubtle,
                focusedContainerColor = KtvSurface,
                unfocusedContainerColor = KtvSurface
            )
        )
    } else {
        Row(
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp)
                    .focusRequester(boxFocusRequester)
                    .onPreviewKeyEvent { keyEvent ->
                        if (keyEvent.type == KeyEventType.KeyDown &&
                            keyEvent.key == Key.DirectionDown &&
                            onDownKey != null &&
                            onDownKey()
                        ) {
                            true
                        } else {
                            false
                        }
                    }
                    .clip(RoundedCornerShape(14.dp))
                    .background(KtvSurface)
                    .border(1.dp, KtvBorderSubtle, RoundedCornerShape(14.dp))
                    .tvFocusable(
                        shape = RoundedCornerShape(14.dp),
                        focusedScale = 1.015f,
                        onClick = { isEditing = true }
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = accentColor, modifier = Modifier.size(20.dp))
                Text(
                    text = value.ifBlank { placeholder },
                    color = if (value.isBlank()) KtvTextSecondary else KtvTextPrimary,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            if (value.isNotEmpty()) {
                TvFocusIconButton(
                    onClick = { onValueChange("") },
                    size = 34.dp
                ) {
                    Icon(
                        Icons.Default.Clear,
                        contentDescription = "清除",
                        tint = KtvTextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
