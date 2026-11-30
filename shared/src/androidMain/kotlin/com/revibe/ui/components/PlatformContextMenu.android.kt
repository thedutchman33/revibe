package com.revibe.ui.components

import androidx.compose.ui.Modifier

/** Touch devices have no secondary click; the Android library uses long-press. */
actual fun Modifier.secondaryClick(onClick: () -> Unit): Modifier = this
