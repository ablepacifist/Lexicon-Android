package com.alexdyakin.lexicon.widget

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.wrapContentSize
import androidx.glance.text.FontWeight
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.alexdyakin.lexicon.MainActivity
import com.alexdyakin.lexicon.R
import com.alexdyakin.lexicon.ui.theme.LexPalette

/**
 * The widgets have no panel of their own: the wallpaper shows through. Text and icons are light on a
 * dark wallpaper and dark on a light one, and text has a halo in the opposite colour so it stays
 * readable over a busy part of a photo, the way the launcher's own icon labels do.
 */
internal class WidgetTone(
    val text: Color,
    val muted: Color,
    val accent: Color,
    /** The translucent circle behind an icon button. */
    val button: Color,
    /** An icon button that does nothing right now. */
    val dimmed: Color,
    /** Layout of a text with a halo of the right colour (see [WidgetText]). */
    val textLayout: Int,
    /** Layout of the Lexi widget's timer countdown, with the same halo. */
    val countdownLayout: Int,
)

private val OnDarkWallpaper = WidgetTone(
    text = LexPalette.Bright,
    muted = Color(0xFFE2E2EA),
    accent = LexPalette.IndigoLight,
    button = Color(0x59000000),
    dimmed = Color(0x80FFFFFF),
    textLayout = R.layout.widget_text_on_dark_wallpaper,
    countdownLayout = R.layout.widget_timer_countdown_on_dark_wallpaper,
)

private val OnLightWallpaper = WidgetTone(
    text = Color(0xFF14141C),
    muted = Color(0xFF3A3A4A),
    accent = LexPalette.IndigoDeep,
    button = Color(0x80FFFFFF),
    dimmed = Color(0x66000000),
    textLayout = R.layout.widget_text_on_light_wallpaper,
    countdownLayout = R.layout.widget_timer_countdown_on_light_wallpaper,
)

/**
 * True when the home-screen wallpaper is light enough that dark text reads better on it. Android gives
 * one answer for the whole wallpaper. With no answer (Android 8.0 and older, some live wallpapers) the
 * text is light, which its halo keeps readable on most wallpapers.
 */
internal fun wallpaperWantsDarkText(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return false
    val colors = runCatching {
        WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
    }.getOrNull() ?: return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        return colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
    }
    return colors.primaryColor.luminance() > 0.5f
}

private val LocalWidgetTone = staticCompositionLocalOf { OnDarkWallpaper }

internal object WidgetColors {
    val text: ColorProvider @Composable get() = ColorProvider(LocalWidgetTone.current.text)
    val muted: ColorProvider @Composable get() = ColorProvider(LocalWidgetTone.current.muted)
    val accent: ColorProvider @Composable get() = ColorProvider(LocalWidgetTone.current.accent)
}

internal val TitleStyle: TextStyle
    @Composable get() = TextStyle(color = WidgetColors.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
internal val BodyStyle: TextStyle
    @Composable get() = TextStyle(color = WidgetColors.text, fontSize = 13.sp)
internal val CaptionStyle: TextStyle
    @Composable get() = TextStyle(color = WidgetColors.muted, fontSize = 12.sp)

/** The layout of the Lexi widget's timer countdown, with the halo for the current wallpaper. */
internal val CountdownLayout: Int
    @Composable get() = LocalWidgetTone.current.countdownLayout

/** Opens the app on [route], or on its start screen when null. A running app gets the screen through onNewIntent. */
internal fun openScreen(context: Context, route: String? = null): Action = actionStartActivity(
    Intent(context, MainActivity::class.java)
        .apply { if (route != null) putExtra(MainActivity.EXTRA_ROUTE, route) }
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
)

/** Every widget's root. It picks the colours for the current wallpaper, and everything inside follows them. */
@Composable
internal fun WidgetPanel(content: @Composable () -> Unit) {
    val tone = if (wallpaperWantsDarkText(LocalContext.current)) OnLightWallpaper else OnDarkWallpaper
    CompositionLocalProvider(LocalWidgetTone provides tone) {
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .appWidgetBackground()
                .padding(12.dp),
        ) { content() }
    }
}

/**
 * Text with a halo in the opposite colour. Glance's own Text can't draw one, so this is an Android
 * TextView from a layout that sets the halo (a shadow with no offset). Colour, size and weight come
 * from [style].
 */
@Composable
internal fun WidgetText(
    text: String,
    style: TextStyle,
    maxLines: Int = Int.MAX_VALUE,
    modifier: GlanceModifier = GlanceModifier,
) {
    val context = LocalContext.current
    val view = RemoteViews(context.packageName, LocalWidgetTone.current.textLayout).apply {
        val shown: CharSequence = if (style.fontWeight == FontWeight.Bold) {
            SpannableString(text).apply { setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE) }
        } else {
            text
        }
        setTextViewText(R.id.widget_text, shown)
        setTextColor(R.id.widget_text, style.color.getColor(context).toArgb())
        style.fontSize?.let { setTextViewTextSize(R.id.widget_text, TypedValue.COMPLEX_UNIT_SP, it.value) }
        setInt(R.id.widget_text, "setMaxLines", maxLines)
    }
    // Sized to its text unless [modifier] says otherwise: left alone, an Android view in a widget fills its
    // whole parent and pushes the texts after it out of sight.
    AndroidRemoteViews(view, modifier = GlanceModifier.wrapContentSize().then(modifier))
}

@Composable
internal fun SignedOutMessage(context: Context) {
    Box(
        modifier = GlanceModifier.fillMaxSize().clickable(openScreen(context)),
        contentAlignment = Alignment.Center,
    ) {
        WidgetText("Sign in to Lexicon", style = BodyStyle)
    }
}

/**
 * A round icon button on a translucent circle. With no [onClick] it is shown dimmed and does nothing,
 * rather than disappearing: a button that comes and goes moves the ones next to it, and a tap meant for
 * one lands on another.
 */
@Composable
internal fun IconButton(icon: Int, description: String, onClick: Action?, size: Dp = 40.dp) {
    val tone = LocalWidgetTone.current
    val base = GlanceModifier.size(size).background(ColorProvider(tone.button)).cornerRadius(size / 2)
    Box(
        modifier = if (onClick != null) base.clickable(onClick) else base,
        contentAlignment = Alignment.Center,
    ) {
        Image(
            provider = ImageProvider(icon),
            contentDescription = description,
            colorFilter = ColorFilter.tint(ColorProvider(if (onClick != null) tone.text else tone.dimmed)),
            modifier = GlanceModifier.size(size * 0.55f),
        )
    }
}
