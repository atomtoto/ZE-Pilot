package com.atom.zepilot.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.atom.zepilot.ui.theme.appColors

/** The filled button of Material, in the color of the app. */
@Composable
fun MainButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) = Button(
    onClick, modifier, enabled,
    colors = ButtonDefaults.buttonColors(MaterialTheme.appColors.button, MaterialTheme.appColors.onButton),
    content = content,
)
