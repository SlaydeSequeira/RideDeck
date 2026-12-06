package com.example.myapplication.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val DIALOG_SHAPE = RoundedCornerShape(24.dp)

/**
 * The app's dialog: a title, whatever the caller puts in the middle, and a
 * cancel/confirm pair sized for gloves. [destructive] turns the confirm
 * button red for actions that can't be undone.
 */
@Composable
fun RideDialog(
    title: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmEnabled: Boolean = true,
    destructive: Boolean = false,
    dismiss: String = "Cancel",
    content: @Composable ColumnScope.() -> Unit = {},
) {
    // Without the platform's default width the dialog would be a narrow strip on a phone held sideways.
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clip(DIALOG_SHAPE)
                .background(RideColors.Surface)
                .border(1.dp, RideColors.Outline, DIALOG_SHAPE)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                title,
                color = RideColors.OnSurface,
                fontSize = 24.sp,
                fontFamily = RideFonts.Display,
                fontWeight = FontWeight.SemiBold,
            )
            // Scrolls when the screen is short (landscape, or the keyboard is up).
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(dismiss, null, onDismiss, Modifier.weight(1f), height = 50.dp)
                PillButton(
                    confirm, null, onConfirm, Modifier.weight(1f),
                    container = if (destructive) RideColors.Danger else RideColors.Accent,
                    content = Color.Black,
                    height = 50.dp,
                    enabled = confirmEnabled,
                )
            }
        }
    }
}

/**
 * A one-line text box in the app's style. [onDone] runs when the keyboard's
 * Done key is pressed. [keyboardType] picks the keyboard, such as numbers only.
 */
@Composable
fun RideTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onDone: (() -> Unit)? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(RideColors.SurfaceHigh)
            .padding(horizontal = 16.dp),
        singleLine = true,
        textStyle = TextStyle(color = RideColors.OnSurface, fontSize = 18.sp),
        cursorBrush = SolidColor(RideColors.Accent),
        keyboardOptions = KeyboardOptions(
            capitalization = if (keyboardType == KeyboardType.Text) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
            keyboardType = keyboardType,
            imeAction = ImeAction.Done,
        ),
        // Without an action of its own, Done keeps doing what it always does: closes the keyboard.
        keyboardActions = if (onDone != null) KeyboardActions(onDone = { onDone() }) else KeyboardActions.Default,
        decorationBox = { field ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(placeholder, color = RideColors.Muted, fontSize = 18.sp, maxLines = 1)
                field()
            }
        },
    )
}

/** A small grey caption that heads a group of settings. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier = modifier.padding(top = 14.dp, bottom = 2.dp),
        color = RideColors.Muted,
        fontSize = 13.sp,
        fontFamily = RideFonts.Display,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.4.sp,
    )
}
