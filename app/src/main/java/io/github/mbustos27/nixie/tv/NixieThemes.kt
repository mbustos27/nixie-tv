// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.StringRes
import io.github.glacier_jellyfin.androidtv.BuildConfig
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.mbustos27.nixie.tv.designsystem.GlassTier
import io.github.mbustos27.nixie.tv.designsystem.NixieAccent
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.NixieThemeId
import io.github.mbustos27.nixie.tv.designsystem.NixieVisuals
import io.github.mbustos27.nixie.tv.designsystem.VisualCapabilities
import io.github.mbustos27.nixie.tv.theme.cinematic.CinematicTheme
import io.github.mbustos27.nixie.tv.theme.drivein.DriveInTheme
import io.github.mbustos27.nixie.tv.theme.editorial.EditorialTheme

/**
 * The app's theme registry: every theme module's [io.github.mbustos27.nixie.tv.designsystem.NixieThemeSpec] is
 * registered here, and the chosen theme is kept on the device. Drive-in is the default.
 *
 * Debug builds switch themes without a picker:
 * `adb shell am start -n io.github.mbustos27.nixie.tv.debug/io.github.glacier_jellyfin.androidtv.MainActivity
 * --es nixie.theme Cinematic` (DriveIn, Cinematic, Editorial or Glacier). The choice is kept until the next one.
 * Settings > Appearance offers the same choice ([pickable]); the switch is live and keeps the focus. Below it, the
 * accent color ([accentChoices]): Nixie (the default), the theme's own or one of seven more, kept per theme
 * ([chooseAccent]).
 */
object NixieThemes {
    const val EXTRA = "nixie.theme"
    const val GLASS_EXTRA = "nixie.glass"
    const val ACCENT_EXTRA = "nixie.accent"
    private const val PREFS = "nixie"
    private const val KEY = "theme"
    private const val ACCENT_KEY = "accent."
    private const val TAG = "NixieThemes"

    /** From the application's onCreate, in every process, before anything is drawn. */
    fun install(context: Context) {
        NixieTheme.register(DriveInTheme)
        NixieTheme.register(CinematicTheme)
        NixieTheme.register(EditorialTheme)
        NixieTheme.forgetAccents()
        for (id in NixieThemeId.entries) {
            storedAccent(context, id)?.let { NixieTheme.pickAccent(id, NixieAccent.fromSaved(it)) }
        }
        NixieTheme.use(stored(context) ?: NixieThemeId.DriveIn)
        NixieVisuals.use(VisualCapabilities(detectTier(context)))
        Log.i(TAG, "Glass tier ${NixieVisuals.current.tier}")
    }

    /** The box's glass tier from its memory: 2 GB boxes (1.9 GB usable) and the 2 GB Chromecast get fake glass. */
    private fun detectTier(context: Context): GlassTier {
        val activities = context.getSystemService(ActivityManager::class.java) ?: return GlassTier.Fake
        val memory = ActivityManager.MemoryInfo().also(activities::getMemoryInfo)
        return NixieVisuals.tierFor(memory.totalMem, activities.isLowRamDevice, Build.VERSION.SDK_INT)
    }

    /**
     * The themes Settings > Appearance offers, Drive-in (the default) first. Glacier's original look is for
     * comparing in debug builds only.
     */
    fun pickable(debug: Boolean = BuildConfig.DEBUG): List<NixieThemeId> =
        listOf(NixieThemeId.DriveIn, NixieThemeId.Cinematic, NixieThemeId.Editorial) +
            listOfNotNull(NixieThemeId.Glacier.takeIf { debug })

    /** A theme's name in the picker. */
    @StringRes
    fun labelOf(id: NixieThemeId): Int = when (id) {
        NixieThemeId.DriveIn -> R.string.nixie_theme_drivein
        NixieThemeId.Cinematic -> R.string.nixie_theme_cinematic
        NixieThemeId.Editorial -> R.string.nixie_theme_editorial
        NixieThemeId.Glacier -> R.string.nixie_theme_glacier
    }

    /** Wears [id] now and from the next start on. */
    fun choose(context: Context, id: NixieThemeId) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, id.name).apply()
        NixieTheme.use(id)
        Log.i(TAG, "Theme ${id.name}")
    }

    /**
     * Debug builds: a launch with the [EXTRA] extra switches the theme; with [GLASS_EXTRA] (Live, Fake or Flat) the
     * glass tier, until the next start, to see a big box's drawing on a small one and back; with [ACCENT_EXTRA] (TV
     * 1.3: a swatch's name, or ThemeOwn) the theme's accent, kept as a pick in Settings is.
     */
    fun fromIntent(context: Context, intent: Intent?) {
        if (!BuildConfig.DEBUG) return
        intent?.getStringExtra(GLASS_EXTRA)?.let { glass ->
            GlassTier.entries.firstOrNull { it.name.equals(glass, ignoreCase = true) }
                ?.let { NixieVisuals.use(VisualCapabilities(it)) }
        }
        intent?.getStringExtra(EXTRA)?.let { name ->
            val id = NixieThemeId.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
            if (id == null) Log.w(TAG, "No theme called $name") else choose(context, id)
        }
        intent?.getStringExtra(ACCENT_EXTRA)?.let { chooseAccent(context, NixieAccent.fromSaved(it)) }
    }

    private fun stored(context: Context): NixieThemeId? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            ?.let { name -> NixieThemeId.entries.firstOrNull { it.name == name } }

    /**
     * The accent picker's choices for a theme with its own accent, in desktop 1.13's order: Nixie (the default), null
     * ("Theme's own"), then the seven swatches ([NixieAccent]).
     */
    val accentChoices: List<NixieAccent?> =
        listOf(NixieAccent.Nixie, null) + NixieAccent.entries.filter { it != NixieAccent.Nixie }

    /** A choice's name in the accent picker. */
    @StringRes
    fun accentLabelOf(accent: NixieAccent?): Int = when (accent) {
        null -> R.string.nixie_accent_own
        NixieAccent.Nixie -> R.string.nixie_accent_nixie
        NixieAccent.Red -> R.string.nixie_accent_red
        NixieAccent.Amber -> R.string.nixie_accent_amber
        NixieAccent.Green -> R.string.nixie_accent_green
        NixieAccent.Teal -> R.string.nixie_accent_teal
        NixieAccent.Blue -> R.string.nixie_accent_blue
        NixieAccent.Violet -> R.string.nixie_accent_violet
        NixieAccent.Pink -> R.string.nixie_accent_pink
    }

    /**
     * Wears [accent] in the theme in use (null: the theme's own) now and from the next start on. Each theme keeps its
     * own pick, on the device, as the theme itself is; "Theme's own" is kept too (desktop's ThemeOwn), so the default
     * (Nixie) never overrides it.
     */
    fun chooseAccent(context: Context, accent: NixieAccent?) {
        val id = NixieTheme.current.id
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(accentKey(id), NixieAccent.savedId(accent)).apply()
        NixieTheme.pickAccent(id, accent)
        Log.i(TAG, "Accent ${id.name} ${NixieAccent.savedId(accent)}")
    }

    private fun accentKey(id: NixieThemeId) = "$ACCENT_KEY${id.name}"

    /**
     * The words kept for [id]'s accent, null when it was never given one (it wears Nixie). [NixieAccent.fromSaved]
     * reads them: a retired Orange, or a name this build doesn't know, is Nixie.
     */
    private fun storedAccent(context: Context, id: NixieThemeId): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(accentKey(id), null)
}
