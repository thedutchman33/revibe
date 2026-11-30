package com.revibe.ui.components

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent

@OptIn(ExperimentalComposeUiApi::class)
actual fun Modifier.secondaryClick(onClick: () -> Unit): Modifier =
    // Initial pass so the row's own tap handling cannot swallow the press first.
    onPointerEvent(PointerEventType.Press, pass = PointerEventPass.Initial) { event ->
        if (event.button == PointerButton.Secondary) onClick()
    }
