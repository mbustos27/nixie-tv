// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.library

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import io.github.glacier_jellyfin.androidtv.core.log.Log

/**
 * TV 1.4 (speed): the pictures' memory for a small box. Coil's own memory cache takes a fifth of the heap class, and
 * with the app's large heap that is about 77 MB on a 2 GB box (the onn 4K Plus: 384 MB large heap, 428 MB free with
 * the app in front). [cacheBytes] sizes it by the device's RAM instead, and [trimTo] says what is let go when the
 * system asks ([ComponentCallbacks2.onTrimMemory]).
 */
object NixieImageMemory {
    private const val TAG = "Pictures"
    private const val MB = 1024L * 1024L

    /** A device with this much RAM or less is a small box (the onn 4K Plus reports about 1.9 GB). */
    const val SMALL_DEVICE_RAM = 2_560L * MB

    /** The cache's share of the heap class on a small box, and its ceiling there. */
    private const val SMALL_SHARE = 0.10
    private const val SMALL_MAX = 32L * MB

    /** On a box the system calls low-RAM. */
    private const val LOW_RAM_SHARE = 0.08
    private const val LOW_RAM_MAX = 16L * MB

    /** Elsewhere: Coil's own share, with a ceiling for a big large-heap class. */
    private const val SHARE = 0.20
    private const val MAX = 96L * MB

    /** The least the cache gets: a screen of posters. */
    private const val MIN = 8L * MB

    /**
     * The memory cache's size in bytes for a device whose heap class is [heapClassMb] (the large class when the app
     * asks for a large heap), with [totalRam] bytes of RAM (0 when unknown) and the system's [lowRam] flag.
     */
    fun cacheBytes(
        heapClassMb: Int,
        totalRam: Long,
        lowRam: Boolean,
    ): Long {
        val heap = heapClassMb.coerceAtLeast(0) * MB
        val (share, max) = when {
            lowRam -> LOW_RAM_SHARE to LOW_RAM_MAX
            totalRam in 1..SMALL_DEVICE_RAM -> SMALL_SHARE to SMALL_MAX
            else -> SHARE to MAX
        }
        return (heap * share).toLong().coerceIn(MIN, max)
    }

    /**
     * What the cache keeps after onTrimMemory([level]) when it may hold [maxSize] bytes: null keeps it as it is, 0
     * empties it. The app hidden (the home screen, the screensaver) keeps a quarter for coming back; the system
     * running low, or the app in the background list, lets everything go.
     */
    @Suppress("DEPRECATION") // the RUNNING_* levels: Android 14 no longer sends them, older boxes still do
    fun trimTo(level: Int, maxSize: Long): Long? = when {
        level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> 0L
        level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> maxSize / 4
        level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> 0L
        level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> maxSize / 4
        level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> maxSize / 2
        else -> null
    }

    /** The image loader's memory cache, sized for this device ([cacheBytes]). */
    fun cache(context: PlatformContext): MemoryCache {
        val manager = context.getSystemService(ActivityManager::class.java)
        val large = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_LARGE_HEAP) != 0
        val heapClass = manager?.let { if (large) it.largeMemoryClass else it.memoryClass } ?: 0
        val totalRam = manager?.let { ActivityManager.MemoryInfo().also(it::getMemoryInfo).totalMem } ?: 0L
        val lowRam = manager?.isLowRamDevice == true
        val bytes = cacheBytes(heapClass, totalRam, lowRam)
        Log.i(
            TAG,
            "Picture memory: ${bytes / MB} MB (heap class $heapClass MB, RAM ${totalRam / MB} MB, low-RAM $lowRam)",
        )
        return MemoryCache.Builder().maxSizeBytes(bytes).build()
    }

    /** The system asked the app to let memory go ([ComponentCallbacks2.onTrimMemory]). */
    fun trim(context: Context, level: Int) {
        val cache = SingletonImageLoader.get(context).memoryCache ?: return
        val keep = trimTo(level, cache.maxSize) ?: return
        if (keep <= 0L) cache.clear() else cache.trimToSize(keep)
        Log.i(TAG, "Memory trim (level $level): pictures kept ${cache.size / MB} MB")
    }
}
