package com.airyl77.planetarium

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min

/** Shows the sky and handles looking around: by phone motion, by dragging, and by zooming. */
@SuppressLint("ViewConstructor")
class SkyView(context: Context, catalog: SkyCatalog) : View(context) {
    val camera = SkyCamera()
    val renderer = SkyRenderer(resources, catalog)

    var onSelect: (Target?) -> Unit = {}
    var onFollowChanged: (Boolean) -> Unit = {}
    var onViewChanged: () -> Unit = {}

    var latitude = 0.0
        private set
    var longitude = 0.0
        private set

    var selected: Target? = null
        set(value) {
            field = value
            invalidate()
        }

    /** While true the view follows the phone; touching and dragging turns it off. */
    var following = false
        set(value) {
            if (field == value) return
            field = value
            sensorForward = null
            flingX = 0.0
            flingY = 0.0
            goal = null
            onFollowChanged(value)
            invalidate()
        }

    private var bodies: List<BodyPosition> = emptyList()
    private var bodiesTime = Long.MIN_VALUE
    private var sensorRight = Vec3(1.0, 0.0, 0.0)
    private var sensorForward: Vec3? = null
    private var flingX = 0.0
    private var flingY = 0.0
    private var zoomTarget = 0.0

    /** World direction the view is turning to by itself. */
    private var goal: Vec3? = null
    private var lastFrame = 0L
    private var pinched = false

    fun setPlace(latitude: Double, longitude: Double) {
        this.latitude = latitude
        this.longitude = longitude
        bodiesTime = Long.MIN_VALUE
        invalidate()
    }

    fun onPhoneOrientation(right: Vec3, forward: Vec3) {
        if (!following) return
        sensorRight = right
        sensorForward = forward
        postInvalidateOnAnimation()
    }

    fun moment(now: Long = System.currentTimeMillis()): SkyMoment {
        if (bodiesTime == Long.MIN_VALUE || now - bodiesTime !in 0..5_000) {
            bodies = SolarSystem.positions(now, latitude, longitude)
            bodiesTime = now
        }
        return SkyMoment(now, latitude, longitude, bodies)
    }

    /** Smoothly zooms by [factor] around the middle of the screen. */
    fun zoomBy(factor: Double) {
        val from = if (zoomTarget > 0) zoomTarget else camera.fovDeg
        zoomTarget = (from / factor).coerceIn(SkyCamera.MIN_FOV, SkyCamera.MAX_FOV)
        postInvalidateOnAnimation()
    }

    /** Selects [target] and turns the view to it, with a field of view in which it can be seen. */
    fun show(target: Target) {
        following = false
        selected = target
        val moment = moment()
        flingX = 0.0
        flingY = 0.0
        goal = moment.toWorld * renderer.direction(target, moment)
        val comfortable = if (target is Target.Constellation) 60.0 else camera.fovDeg.coerceIn(20.0, 75.0)
        zoomTarget = min(comfortable, renderer.widestFieldFor(target, moment))
        postInvalidateOnAnimation()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = camera.resize(w, h)

    override fun onDraw(canvas: Canvas) {
        if (advance()) postInvalidateOnAnimation() else lastFrame = 0
        renderer.draw(canvas, camera, moment(), selected)
        onViewChanged()
    }

    /** Advances all motion by one frame. Returns true while something is still moving. */
    private fun advance(): Boolean {
        val now = System.nanoTime()
        val dt = if (lastFrame == 0L) 1 / 60.0 else min(0.1, (now - lastFrame) / 1e9)
        lastFrame = now
        var moving = false

        if (zoomTarget > 0) {
            val remaining = zoomTarget / camera.fovDeg
            if (remaining in 0.995..1.005) {
                camera.fovDeg = zoomTarget
                zoomTarget = 0.0
            } else {
                camera.fovDeg *= Math.pow(remaining, 1 - exp(-dt / 0.08))
                moving = true
            }
        }

        val target = sensorForward
        if (following) {
            if (target != null) {
                // Hand tremor is magnified along with the sky, so smooth harder when zoomed in
                val smoothing = 0.07 + 0.35 * (1 - min(1.0, camera.fovDeg / 40))
                camera.approach(sensorRight, target, 1 - exp(-dt / smoothing))
                val error = (camera.forward - target).length + (camera.right - sensorRight).length
                if (error * camera.focal > 0.5) moving = true
            }
        } else {
            if (camera.level(dt)) moving = true
            goal?.let {
                camera.turnTowards(it, 1 - exp(-dt / 0.2))
                if ((camera.forward - it).length * camera.focal > 0.5) moving = true else goal = null
            }
            if (hypot(flingX, flingY) > 10) {
                camera.drag(flingX * dt, flingY * dt)
                val decay = exp(-dt / 0.35)
                flingX *= decay
                flingY *= decay
                moving = true
            }
        }
        return moving
    }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            goal = null
            flingX = 0.0
            flingY = 0.0
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            // Fingers drift while pinching; that must not break off following the phone
            if (following && (pinched || e2.pointerCount > 1)) return false
            following = false
            camera.drag(-distanceX.toDouble(), -distanceY.toDouble())
            postInvalidateOnAnimation()
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (following || pinched) return false
            flingX = velocityX.toDouble()
            flingY = velocityY.toDouble()
            postInvalidateOnAnimation()
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            onSelect(renderer.pick(e.x, e.y, camera, moment()))
            performClick()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            zoomBy(2.0)
            return true
        }
    })

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            pinched = true
            zoomTarget = 0.0
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            camera.zoom(
                detector.scaleFactor.toDouble(), detector.focusX.toDouble(), detector.focusY.toDouble(),
                keepFocus = !following,
            )
            postInvalidateOnAnimation()
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    @SuppressLint("ClickableViewAccessibility") // performClick is called from onSingleTapConfirmed
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) pinched = false
        pinch.onTouchEvent(event)
        gestures.onTouchEvent(event)
        return true
    }
}
