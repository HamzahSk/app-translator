package com.rocat.translator

import android.provider.Settings
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.View
import android.view.ViewGroup

internal fun animateSettingsChange(root: ViewGroup) {
    TransitionManager.endTransitions(root)
    if (root.isLaidOut && Settings.Global.getFloat(root.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f) {
        TransitionManager.beginDelayedTransition(
            root,
            TransitionSet().apply {
                ordering = TransitionSet.ORDERING_TOGETHER
                addTransition(Fade())
                addTransition(ChangeBounds())
                duration = 160L
            },
        )
    }
}

internal fun View.showSetting(show: Boolean) {
    visibility = if (show) View.VISIBLE else View.GONE
}
