package studio.handheld.sidebar.console

import android.graphics.PixelFormat
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.*
import android.widget.FrameLayout
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.*
import androidx.savedstate.*
import studio.handheld.sidebar.FrameGeneration
import studio.handheld.sidebar.SidebarHost
import studio.handheld.sidebar.SidebarService
import studio.handheld.sidebar.plugins.*

private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val controller = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle
        get() = registry

    override val savedStateRegistry: SavedStateRegistry
        get() = controller.savedStateRegistry

    init {
        controller.performAttach()
        controller.performRestore(Bundle())
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    fun start() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun destroy() {
        if (registry.currentState.isAtLeast(Lifecycle.State.RESUMED))
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        if (registry.currentState.isAtLeast(Lifecycle.State.STARTED))
            registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }
}

class ConsoleOverlayHost(private val service: SidebarService) : SidebarHost {
    private var root: FrameLayout? = null
    private var composition: ComposeView? = null
    private var owner: OverlayOwner? = null
    private var opens = 0
    private val wm = service.getSystemService(WindowManager::class.java)
    private val axes = GamepadAxes()
    private var focusSidebar: (() -> Unit)? = null
    private var webSurface: WebPluginSurface? = null
    private var webAttached = false
    private val runtime = PackageRuntime.get(service)
    private val releaseWeb = Runnable { if(!webAttached){webSurface?.dispose();webSurface=null} }
    init { ScriptRuntime.get(service).probeAndSync() }

    private var consentOwner: Any? = null
    override fun awaitingCaptureConsent() = consentOwner != null

    // Only the Android consent activity takes this lease. Joining a live capture
    // never goes through here. Keep the composition, current route and pause reason.
    override fun yieldForCaptureConsent(): Runnable? {
        val panel = if (webAttached) webSurface?.view else root
        if (panel == null || consentOwner != null) return null
        val token = Any()
        consentOwner = token
        val origin = service.actualForeground
        axes.stop()
        panel.visibility = View.INVISIBLE
        return Runnable {
            if (token !== consentOwner) return@Runnable
            consentOwner = null
            if (!panel.isAttachedToWindow || !isOpen()) return@Runnable
            if (!service.getSystemService(android.os.PowerManager::class.java).isInteractive ||
                service.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked ||
                (origin.isNotBlank() && service.actualForeground != origin)) {
                closeNow()
                return@Runnable
            }
            panel.visibility = View.VISIBLE
        }
    }

    override fun isOpen() = root != null || webAttached

    override fun toggle() {
        if (awaitingCaptureConsent()) return
        if (isOpen()) closeNow() else open()
    }

    private fun open() {
        runtime.bootstrap()
        if(runtime.slot != "official.core/official.sidebar") {
            openWeb()
            return
        }
        val session=NavigationSession().also{it.inputBarrier=axes::barrier;it.crossing=axes::crossing}
        val started = SystemClock.elapsedRealtimeNanos()
        val lifecycle = OverlayOwner()
        owner = lifecycle
        val frame =
            object : FrameLayout(service) {
                private var replayingTouchKey = false
                private val deferredReleases = mutableSetOf<Int>()

                override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                    if (e.actionMasked == MotionEvent.ACTION_DOWN){UiStore.get(service).inputEpoch++;session.touch()}
                    return super.dispatchTouchEvent(e)
                }

                override fun onWindowFocusChanged(hasFocus: Boolean) {
                    super.onWindowFocusChanged(hasFocus)
                    if (!hasFocus) axes.stop() else post { if(!session.touchActive)focusSidebar?.invoke() }
                }

                override fun onDetachedFromWindow() {
                    axes.stop()
                    super.onDetachedFromWindow()
                }

                override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
                    if (
                        axes.dispatch(e) { k ->
                            dispatchKeyEvent(axes.keyEvent(k))
                            dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, k))
                        }
                    )
                        return true
                    return super.dispatchGenericMotionEvent(e)
                }

                override fun dispatchKeyEvent(e: KeyEvent): Boolean {
                    if(!replayingTouchKey && (e.duplicateAction() || axes.consumeDuplicate(e)))return true
                    if (
                        !replayingTouchKey &&
                            e.action == KeyEvent.ACTION_UP &&
                            deferredReleases.remove(e.keyCode)
                    )
                        return true
                    if (!replayingTouchKey && e.action == KeyEvent.ACTION_DOWN && isInTouchMode) {
                        // Native focus gain is completed after this input dispatch. Replaying on
                        // the next loop prevents Compose from consuming the first direction only
                        // to enter keyboard mode. Keep its matching up event with the replay.
                        deferredReleases.add(e.keyCode)
                        val down = KeyEvent(e)
                        composition?.requestFocusFromTouch()
                        post {
                            if (isAttachedToWindow) {
                                focusSidebar?.invoke()
                                replayingTouchKey = true
                                try {
                                    dispatchKeyEvent(down)
                                    if (isAttachedToWindow)
                                        dispatchKeyEvent(
                                            KeyEvent.changeAction(down, KeyEvent.ACTION_UP)
                                        )
                                } finally {
                                    replayingTouchKey = false
                                }
                            }
                        }
                        return true
                    }
                    // Android does not leave touch mode for every gamepad button (notably B).
                    // Establish the Compose focus target before mapping buttons to UI actions.
                    if (e.action == KeyEvent.ACTION_DOWN && isInTouchMode)
                        composition?.requestFocusFromTouch()
                    if (e.action == KeyEvent.ACTION_DOWN) focusSidebar?.invoke()
                    val mapped =
                        when (e.keyCode) {
                            KeyEvent.KEYCODE_BUTTON_A -> KeyEvent.KEYCODE_DPAD_CENTER
                            KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_ESCAPE
                            else -> e.keyCode
                        }
                    return super.dispatchKeyEvent(
                        if (mapped == e.keyCode) e
                        else
                            KeyEvent(
                                e.downTime,
                                e.eventTime,
                                e.action,
                                mapped,
                                e.repeatCount,
                                e.metaState,
                                e.deviceId,
                                e.scanCode,
                                e.flags,
                                InputDevice.SOURCE_KEYBOARD,
                            )
                    )
                }
            }
        frame.setViewTreeLifecycleOwner(lifecycle)
        frame.setViewTreeSavedStateRegistryOwner(lifecycle)
        val compose = ComposeView(service)
        compose.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
        )
        compose.setContent {
            ObsidianTheme {
                CompositionLocalProvider(LocalStore provides UiStore.get(service)) {
                    DesignSurface(transparent = true) {
                        SidebarContent(onClose = ::closeNow, registerFocus = { focusSidebar = it },session=session)
                    }
                }
            }
        }
        frame.addView(compose, FrameLayout.LayoutParams(-1, -1))
        frame.systemUiVisibility = 5894
        // The container must never steal input focus from AndroidComposeView.
        frame.descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
        val lp =
            WindowManager.LayoutParams(
                -1,
                -1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_DIM_BEHIND or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT,
            )
        lp.dimAmount = .12f
        lp.setTitle("OdinConsoleSidebar")
        lp.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        try {
            root = frame
            composition = compose
            FrameGeneration.pause(true)
            wm.addView(frame, lp)
            lifecycle.start()
            compose.requestFocusFromTouch()
            opens++
            val sample = if (opens == 1) "first_process_open" else "recreated_composition"
            val openingIndex = opens
            var measured = false
            var drawMs = 0.0
            val listener =
                object : ViewTreeObserver.OnDrawListener {
                    override fun onDraw() {
                        if (measured) return
                        measured = true
                        val elapsed = (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
                        Log.i(
                            "ConsoleOverlayPerf",
                            "sample=$sample open=$opens first_draw_ms=$elapsed",
                        )
                        drawMs = elapsed
                        frame.post {
                            if (frame.viewTreeObserver.isAlive)
                                frame.viewTreeObserver.removeOnDrawListener(this)
                        }
                    }
                }
            frame.viewTreeObserver.addOnDrawListener(listener)
            frame.viewTreeObserver.registerFrameCommitCallback {
                val commitMs = (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
                frame.post {
                    // Post after the measured frame. A capped local diagnostic is readable by ADB.
                    runCatching {
                        val file =
                            java.io.File(
                                service.getExternalFilesDir("diagnostics"),
                                "overlay-open.csv",
                            )
                        if (file.length() > 65536) file.writeText("")
                        file.appendText(
                            "${System.currentTimeMillis()},$sample,$openingIndex,$drawMs,$commitMs\n"
                        )
                    }
                        .onFailure { Log.w("ConsoleOverlayPerf", "diagnostic write failed", it) }
                }
            }
            frame.invalidate()
        } catch (error: Throwable) {
            Log.e("ConsoleOverlay", "open failed", error)
            closeNow()
        }
    }

    override fun control(key: Int): Boolean {
        if (awaitingCaptureConsent()) return false
        if(webAttached) { webSurface?.key(key);return true }
        val view = root ?: return false
        view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        return true
    }

    override fun closeNow() {
        consentOwner = null
        if(webAttached) {
            webAttached=false
            webSurface?.let { surface->surface.hidden();runCatching{wm.removeViewImmediate(surface.view)} }
            FrameGeneration.pause(false)
            runtime.handler.removeCallbacks(releaseWeb)
            if(service.getSystemService(android.os.PowerManager::class.java).isInteractive)runtime.handler.postDelayed(releaseWeb,30000)else releaseWeb.run()
        }
        axes.stop()
        focusSidebar = null
        val old = root ?: return
        root = null
        try {
            wm.removeViewImmediate(old)
        } catch (error: IllegalArgumentException) {
            Log.w("ConsoleOverlay", "already removed", error)
        }
        owner?.destroy()
        composition?.disposeComposition()
        owner = null
        composition = null
        FrameGeneration.pause(false)
        Log.i("ConsoleOverlayPerf", "closed; window_removed=true; composition_disposed=true")
    }

    private fun openWeb() {
        try {
            val id=runtime.slot.substringBefore('/')
            val providerId=runtime.slot.substringAfter('/')
            val p=runtime.requireEnabled(id)
            val provider=p.manifest.array("slotProviders").objects().first{it.getString("providerId")==providerId}
            val path=provider.getString("entry")
            runtime.handler.removeCallbacks(releaseWeb)
            if(webSurface?.pluginId!=id || webSurface?.isAlive()!=true) {
                webSurface?.dispose()
                webSurface=WebPluginSurface(service,id,path,::closeNow,::fallback)
            }
            val surface=webSurface!!
            val lp=WindowManager.LayoutParams(-1,-1,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT)
            lp.setTitle("OdinPluginSidebar:$id")
            lp.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            FrameGeneration.pause(true)
            surface.view.visibility = View.VISIBLE
            wm.addView(surface.view,lp)
            webAttached=true
            surface.shown()
        }catch(e:Exception){fallback("插件侧栏不可用：${e.message}")}
    }

    private fun fallback(reason:String) {
        closeNow()
        runtime.handler.removeCallbacks(releaseWeb)
        webSurface?.dispose();webSurface=null
        runtime.restoreSidebar();runtime.loadPackages();runtime.notice=reason
        open()
    }
    override fun trimMemory(){if(!webAttached){runtime.handler.removeCallbacks(releaseWeb);releaseWeb.run()}}
    override fun destroy(){closeNow();runtime.handler.removeCallbacks(releaseWeb);webSurface?.dispose();webSurface=null}
}
