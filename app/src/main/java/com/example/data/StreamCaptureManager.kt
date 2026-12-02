package com.example.data

import android.app.Activity
import android.graphics.Rect
import android.view.Window
import androidx.camera.view.PreviewView
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Tracks the current Window, CameraX PreviewView, foreground state, and viewport bounds.
 */
object StreamCaptureManager {

    private var currentWindowRef: WeakReference<Window>? = null
    private var cameraPreviewRef: WeakReference<PreviewView>? = null
    private val foregroundState = AtomicBoolean(true)
    private val programViewportBounds = AtomicReference<Rect?>(null)
    private val previewViewportBounds = AtomicReference<Rect?>(null)

    fun attachActivity(activity: Activity?) {
        currentWindowRef = activity?.window?.let { WeakReference(it) }
    }

    fun detachActivity() {
        currentWindowRef?.clear()
        currentWindowRef = null
    }

    fun setWindow(window: Window?) {
        currentWindowRef = window?.let { WeakReference(it) }
    }

    fun getWindow(): Window? = currentWindowRef?.get()

    fun setAppInForeground(inForeground: Boolean) {
        foregroundState.set(inForeground)
    }

    fun isAppInForeground(): Boolean = foregroundState.get()

    fun registerCameraPreviewView(view: PreviewView?) {
        cameraPreviewRef = view?.let { WeakReference(it) }
    }

    fun getCameraPreviewView(): PreviewView? = cameraPreviewRef?.get()

    fun updateViewport(coordinates: LayoutCoordinates, isProgram: Boolean) {
        if (!coordinates.isAttached) return
        val bounds = coordinates.boundsInWindow()
        val rect = Rect(
            bounds.left.toInt().coerceAtLeast(0),
            bounds.top.toInt().coerceAtLeast(0),
            bounds.right.toInt().coerceAtLeast(1),
            bounds.bottom.toInt().coerceAtLeast(1)
        )
        if (rect.width() > 10 && rect.height() > 10) {
            if (isProgram) {
                programViewportBounds.set(rect)
            } else {
                previewViewportBounds.set(rect)
            }
        }
    }

    /**
     * Returns the active capture rect. Prefers the Program viewport in dual view,
     * falling back to the Preview viewport when only single viewport is shown.
     */
    fun getCaptureRect(): Rect? {
        return programViewportBounds.get() ?: previewViewportBounds.get()
    }

    fun clearViewport(isProgram: Boolean) {
        if (isProgram) {
            programViewportBounds.set(null)
        } else {
            previewViewportBounds.set(null)
        }
    }

    fun clearBounds() {
        programViewportBounds.set(null)
        previewViewportBounds.set(null)
    }
}
