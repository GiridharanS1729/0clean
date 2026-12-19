package com.zero.clean

import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.util.concurrent.Executors

class AppIconLoader(context: Context) {
    private val packageManager = context.packageManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(2)
    private val cache = LruCache<String, Drawable>(96)
    private val pendingTargets = mutableMapOf<String, MutableList<ImageView>>()

    fun load(packageName: String, target: ImageView) {
        target.tag = packageName
        val cached = cache.get(packageName)
        if (cached != null) {
            target.setImageDrawable(cached)
            return
        }
        target.setImageResource(R.drawable.ic_app_placeholder)

        val waiting = pendingTargets[packageName]
        if (waiting != null) {
            if (target !in waiting) waiting.add(target)
            return
        }
        pendingTargets[packageName] = mutableListOf(target)

        executor.execute {
            val icon = try {
                packageManager.getApplicationIcon(packageName)
            } catch (_: Throwable) {
                null
            }
            if (icon != null) {
                cache.put(packageName, icon)
            }
            mainHandler.post {
                val targets = pendingTargets.remove(packageName)
                if (icon != null) {
                    targets?.forEach { imageView ->
                        if (imageView.tag == packageName) {
                            imageView.setImageDrawable(icon)
                        }
                    }
                }
            }
        }
    }

    fun clear() {
        cache.evictAll()
        pendingTargets.clear()
    }

    fun shutdown() {
        executor.shutdownNow()
        pendingTargets.clear()
    }
}