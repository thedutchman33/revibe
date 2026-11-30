package com.revibe.ui.components

import androidx.compose.ui.Modifier

/**
 * Desktop right-click handler for library rows. Android has no secondary mouse
 * button; its long-press equivalent lives in the platform library screen.
 */
expect fun Modifier.secondaryClick(onClick: () -> Unit): Modifier
