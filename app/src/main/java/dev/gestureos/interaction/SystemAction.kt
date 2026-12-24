package dev.gestureos.interaction

enum class SystemAction {
    TAP, DOUBLE_TAP, LONG_PRESS, SWIPE_LEFT, SWIPE_RIGHT, SWIPE_UP, SWIPE_DOWN, BACK, HOME;

    val isNavigation get() = this == BACK || this == HOME
    val isSwipe get() = this == SWIPE_LEFT || this == SWIPE_RIGHT || this == SWIPE_UP || this == SWIPE_DOWN
}
