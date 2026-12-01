package com.revibe.ui.components

import androidx.compose.ui.Modifier

/**
 * iPhones and iPads use long-press context menus, not a secondary mouse button.
 * The mobile surfaces expose their own long-press actions.
 */
actual fun Modifier.secondaryClick(onClick: () -> Unit): Modifier = this
