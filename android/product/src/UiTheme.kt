package org.thaibridge.app

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.View
import android.view.Window
import android.view.WindowInsetsController

internal data class Palette(
    val isDark: Boolean,
    val paper: Int,
    val surface: Int,
    val layer: Int,
    val key: Int,
    val ink: Int,
    val muted: Int,
    val line: Int,
    val primary: Int,
    val onPrimary: Int,
    val tonal: Int,
    val onTonal: Int,
    val hero: Int,
    val onHero: Int,
    val heroMuted: Int,
    val heroAction: Int,
    val heroActionInk: Int,
    val live: Int,
    val liveBg: Int,
    val warn: Int,
    val warnBg: Int,
    val highlightBg: Int,
    val highlightFg: Int
)

internal object UiTheme {
    val Light = Palette(
        isDark = false,
        paper = Color.parseColor("#FAFAFA"),
        surface = Color.parseColor("#FFFFFF"),
        layer = Color.parseColor("#F3F3F3"),
        key = Color.parseColor("#E2E2E2"),
        ink = Color.parseColor("#151515"),
        muted = Color.parseColor("#555555"),
        line = Color.parseColor("#DEDEDE"),
        primary = Color.parseColor("#141414"),
        onPrimary = Color.parseColor("#FFFFFF"),
        tonal = Color.parseColor("#EBEBEB"),
        onTonal = Color.parseColor("#141414"),
        hero = Color.parseColor("#161616"),
        onHero = Color.parseColor("#FFFFFF"),
        heroMuted = Color.parseColor("#CCCCCC"),
        heroAction = Color.parseColor("#FFFFFF"),
        heroActionInk = Color.parseColor("#141414"),
        live = Color.parseColor("#9E303C"),
        liveBg = Color.parseColor("#FCE5E7"),
        warn = Color.parseColor("#744D13"),
        warnBg = Color.parseColor("#FAEBCF"),
        highlightBg = Color.parseColor("#E0E0E0"),
        highlightFg = Color.parseColor("#151515")
    )

    val Dark = Palette(
        isDark = true,
        paper = Color.parseColor("#101010"),
        surface = Color.parseColor("#181818"),
        layer = Color.parseColor("#222222"),
        key = Color.parseColor("#353535"),
        ink = Color.parseColor("#F4F4F4"),
        muted = Color.parseColor("#BDBDBD"),
        line = Color.parseColor("#383838"),
        primary = Color.parseColor("#F4F4F4"),
        onPrimary = Color.parseColor("#151515"),
        tonal = Color.parseColor("#2C2C2C"),
        onTonal = Color.parseColor("#F2F2F2"),
        hero = Color.parseColor("#242424"),
        onHero = Color.parseColor("#FFFFFF"),
        heroMuted = Color.parseColor("#CCCCCC"),
        heroAction = Color.parseColor("#FFFFFF"),
        heroActionInk = Color.parseColor("#141414"),
        live = Color.parseColor("#FFB9C0"),
        liveBg = Color.parseColor("#4C282F"),
        warn = Color.parseColor("#FFD999"),
        warnBg = Color.parseColor("#44351F"),
        highlightBg = Color.parseColor("#484848"),
        highlightFg = Color.parseColor("#FFFFFF")
    )

    fun resolve(context: Context, mode: String): Palette = when (mode) {
        "light" -> Light
        "dark" -> Dark
        else -> {
            val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            if (night == Configuration.UI_MODE_NIGHT_YES) Dark else Light
        }
    }

    fun widgetContext(context: Context, palette: Palette): Context =
        ContextThemeWrapper(context, if (palette.isDark) R.style.Theme_ThaiBridge_Dark else R.style.Theme_ThaiBridge_Light)

    fun modeLabel(mode: String): String = when (mode) {
        "light" -> "Light"
        "dark" -> "Dark"
        else -> "System"
    }

    @Suppress("DEPRECATION")
    fun applySystemBars(window: Window, palette: Palette, bottomBarSurface: Boolean) {
        window.statusBarColor = palette.paper
        window.navigationBarColor = if (bottomBarSurface) palette.surface else palette.paper
        if (Build.VERSION.SDK_INT >= 30) {
            val flags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            val appearance = if (palette.isDark) 0 else flags
            window.decorView.windowInsetsController?.setSystemBarsAppearance(appearance, flags)
        } else {
            val lightFlags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            val current = window.decorView.systemUiVisibility
            window.decorView.systemUiVisibility = if (palette.isDark) current and lightFlags.inv() else current or lightFlags
        }
    }
}
