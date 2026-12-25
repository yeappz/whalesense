package com.whalesense.app

import android.os.Build
import android.view.View
import android.view.WindowInsets

// Yeapps Code. Preserve the design padding when the system bars move.
internal fun protectControls(view: View) {
    if (Build.VERSION.SDK_INT < 35) return
    val left = view.paddingLeft
    val top = view.paddingTop
    val right = view.paddingRight
    val bottom = view.paddingBottom
    view.setOnApplyWindowInsetsListener { v, insets ->
        val edges = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        v.setPadding(left + edges.left, top + edges.top, right + edges.right, bottom + edges.bottom)
        insets
    }
    view.requestApplyInsets()
}
