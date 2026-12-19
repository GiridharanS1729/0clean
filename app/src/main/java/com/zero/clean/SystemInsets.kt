package com.zero.clean

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets

object SystemInsets {
    fun apply(activity: Activity) {
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        val root = content.getChildAt(0) ?: return
        val baseLeft = root.paddingLeft
        val baseTop = root.paddingTop
        val baseRight = root.paddingRight
        val baseBottom = root.paddingBottom
        root.fitsSystemWindows = false
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Api30Insets.apply(view, insets, baseLeft, baseTop, baseRight, baseBottom)
            } else {
                @Suppress("DEPRECATION")
                view.setPadding(
                    baseLeft + insets.systemWindowInsetLeft,
                    baseTop + insets.systemWindowInsetTop,
                    baseRight + insets.systemWindowInsetRight,
                    baseBottom + insets.systemWindowInsetBottom
                )
            }
            insets
        }
        if (root.isAttachedToWindow) {
            root.requestApplyInsets()
        } else {
            root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) {
                    view.removeOnAttachStateChangeListener(this)
                    view.requestApplyInsets()
                }

                override fun onViewDetachedFromWindow(view: View) = Unit
            })
        }
    }

    @android.annotation.SuppressLint("NewApi")
    private object Api30Insets {
        fun apply(
            view: View,
            insets: WindowInsets,
            baseLeft: Int,
            baseTop: Int,
            baseRight: Int,
            baseBottom: Int
        ) {
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            view.setPadding(
                baseLeft + bars.left,
                baseTop + bars.top,
                baseRight + bars.right,
                baseBottom + bars.bottom
            )
        }
    }
}