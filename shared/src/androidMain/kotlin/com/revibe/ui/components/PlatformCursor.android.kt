package com.revibe.ui.components

import androidx.compose.ui.input.pointer.PointerIcon

/** Android has no pointer cursor; touch devices never compose the desktop gutters. */
actual fun panelResizeCursor(): PointerIcon = PointerIcon.Default
