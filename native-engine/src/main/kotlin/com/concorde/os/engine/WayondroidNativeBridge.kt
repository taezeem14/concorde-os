package com.concorde.os.engine

import android.view.Surface

/**
 * JNI bridge for the vendored Wayondroid (`libvine_runtime.so`, GPL-3.0) rootless
 * Android 13+ container engine (`tawcroot` + `binderd` + `vine_wl` Wayland compositor).
 *
 * All native calls gracefully degrade when `libvine_runtime.so` is unavailable
 * (e.g. JVM unit tests or unsupported 32-bit ABIs).
 */
object WayondroidNativeBridge {

    const val HELPER_BIN: String = "libvine_helper.so"
    const val TAWCROOT_BIN: String = "libtawcroot.so"
    const val BINDERD_BIN: String = "libbinderd.so"
    const val WAYLAND_SERVER_BIN: String = "libvine_wl.so"
    const val LMKD_BIN: String = "libvine_lmkd.so"
    const val PULSE_BIN: String = "libvine_pulse.so"

    val isLoaded: Boolean = try {
        System.loadLibrary("vine_runtime")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    } catch (_: SecurityException) {
        false
    }

    fun runtimeVersion(): String = if (isLoaded) getRuntimeVersion() else "unavailable"

    fun supportsAArch32(): Boolean = if (isLoaded) hostSupportsAArch32() else false

    fun probeHostCapabilities(): String = if (isLoaded) probeHost() else "engine=unavailable"

    fun openDisplayHandle(vinefbPath: String): Long =
        if (isLoaded) openDisplay(vinefbPath) else 0L

    fun closeDisplayHandle(handle: Long) {
        if (isLoaded && handle != 0L) closeDisplay(handle)
    }

    fun attachDisplaySurface(handle: Long, surface: Surface?) {
        if (isLoaded && handle != 0L) attachSurface(handle, surface)
    }

    fun detachDisplaySurface(handle: Long) {
        if (isLoaded && handle != 0L) detachSurface(handle)
    }

    fun setFrameRate(handle: Long, refreshHz: Int) {
        if (isLoaded && handle != 0L) setDisplayFrameRate(handle, refreshHz)
    }

    fun startDisplay(handle: Long): Boolean =
        if (isLoaded && handle != 0L) startRendering(handle) else false

    fun stopDisplay(handle: Long) {
        if (isLoaded && handle != 0L) stopRendering(handle)
    }

    /** Returns `[open, rendering, width, height, guestFrames, framesDrawn]`. */
    fun getDisplayInfo(handle: Long): LongArray =
        if (isLoaded && handle != 0L) displayInfo(handle) else LongArray(6)

    fun probeNamespaces(): String =
        if (isLoaded) nativeProbeNamespaces() else "unshare_ok=0;mount_ok=0"

    private external fun getRuntimeVersion(): String
    private external fun hostSupportsAArch32(): Boolean
    private external fun probeHost(): String
    private external fun verifyQemu(path: String): Boolean
    private external fun openDisplay(vinefbPath: String): Long
    private external fun closeDisplay(handle: Long)
    private external fun attachSurface(handle: Long, surface: Surface?)
    private external fun detachSurface(handle: Long)
    private external fun setDisplayFrameRate(handle: Long, refreshHz: Int)
    private external fun startRendering(handle: Long): Boolean
    private external fun stopRendering(handle: Long)
    private external fun displayInfo(handle: Long): LongArray
    private external fun nativeProbeNamespaces(): String
}
