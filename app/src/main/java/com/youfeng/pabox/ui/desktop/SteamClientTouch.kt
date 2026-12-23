package com.youfeng.pabox.ui.desktop

import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.roundToInt

/** One finger drives the Steam client's touchpad. Keep its target under the initial contact. */
internal class SteamClientTouch(
    private val view: View,
    private val tap: (Float, Float) -> Unit,
    private val scroll: (Float, Float, Float, Float, Boolean) -> Unit,
) : GestureDetector.SimpleOnGestureListener(), Runnable {
    private val detector = GestureDetector(view.context, this).apply { setIsLongpressEnabled(false) }
    private val inertia = OverScroller(view.context)
    private val flingThreshold = ViewConfiguration.get(view.context).scaledMinimumFlingVelocity * 4
    private var originX = 0f
    private var originY = 0f
    private var horizontal = false
    private var dragging = false
    private var stopTap = false
    private var last = 0

    fun onTouch(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) cancel()
        return detector.onTouchEvent(event)
    }

    override fun onDown(event: MotionEvent): Boolean {
        stopTap = !inertia.isFinished
        cancel()
        originX = event.x
        originY = event.y
        return true
    }

    override fun onSingleTapUp(event: MotionEvent): Boolean {
        if (!stopTap) {
            tap(event.x, event.y)
            view.performClick()
        }
        return true
    }

    override fun onScroll(start: MotionEvent?, end: MotionEvent, dx: Float, dy: Float): Boolean {
        if (!dragging) horizontal = abs(dx) > abs(dy)
        send(if (horizontal) dx else dy)
        return true
    }

    private fun send(distance: Float) {
        if (distance == 0f) return
        scroll(originX, originY, if (horizontal) distance else 0f, if (horizontal) 0f else distance, !dragging)
        dragging = true
    }

    override fun onFling(start: MotionEvent?, end: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
        if (!dragging) return false
        val speed = if (horizontal) velocityX else velocityY
        if (abs(speed) < flingThreshold) return false
        val limit = 3 * (if (horizontal) view.width else view.height)
        last = 0
        inertia.fling(0, 0, 0, -speed.roundToInt(), 0, 0, -limit, limit)
        view.postOnAnimation(this)
        return true
    }

    override fun run() {
        if (!inertia.computeScrollOffset()) return
        send((inertia.currY - last).toFloat())
        last = inertia.currY
        if (!inertia.isFinished) view.postOnAnimation(this)
    }

    fun cancel() {
        dragging = false
        inertia.forceFinished(true)
        view.removeCallbacks(this)
    }
}
