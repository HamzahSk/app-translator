package com.rocat.translator

object TranslationControlState {
    @Volatile var selecting: Boolean = false

    @Volatile var paused: Boolean = false
}
