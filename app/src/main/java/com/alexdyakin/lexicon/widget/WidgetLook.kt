package com.alexdyakin.lexicon.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.ColorFilter
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.alexdyakin.lexicon.MainActivity
import com.alexdyakin.lexicon.ui.theme.LexPalette

/** The widgets use the app's own dark colours, the same as every screen in it. */
internal object WidgetColors {
    val background = ColorProvider(LexPalette.Panel)
    val text = ColorProvider(LexPalette.Text)
    val muted = ColorProvider(LexPalette.Muted)
    val accent = ColorProvider(LexPalette.IndigoLight)
    val button = ColorProvider(LexPalette.High)
    val dimmed = ColorProvider(LexPalette.Line)
}

internal val TitleStyle = TextStyle(color = WidgetColors.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
internal val BodyStyle = TextStyle(color = WidgetColors.text, fontSize = 13.sp)
internal val CaptionStyle = TextStyle(color = WidgetColors.muted, fontSize = 12.sp)

/** Opens the app on [route], or on its start screen when null. A running app gets the screen through onNewIntent. */
internal fun openScreen(context: Context, route: String? = null): Action = actionStartActivity(
    Intent(context, MainActivity::class.java)
        .apply { if (route != null) putExtra(MainActivity.EXTRA_ROUTE, route) }
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
)

/** The rounded panel every widget sits on. */
@Composable
internal fun WidgetPanel(content: @Composable () -> Unit) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(WidgetColors.background)
            .cornerRadius(16.dp)
            .padding(12.dp),
    ) { content() }
}

@Composable
internal fun SignedOutMessage(context: Context) {
    Box(
        modifier = GlanceModifier.fillMaxSize().clickable(openScreen(context)),
        contentAlignment = Alignment.Center,
    ) {
        Text("Sign in to Lexicon", style = BodyStyle)
    }
}

/**
 * A round icon button. With no [onClick] it is shown dimmed and does nothing, rather than disappearing:
 * a button that comes and goes moves the ones next to it, and a tap meant for one lands on another.
 */
@Composable
internal fun IconButton(icon: Int, description: String, onClick: Action?, size: Dp = 40.dp) {
    val base = GlanceModifier.size(size).background(WidgetColors.button).cornerRadius(size / 2)
    Box(
        modifier = if (onClick != null) base.clickable(onClick) else base,
        contentAlignment = Alignment.Center,
    ) {
        Image(
            provider = ImageProvider(icon),
            contentDescription = description,
            colorFilter = ColorFilter.tint(if (onClick != null) WidgetColors.text else WidgetColors.dimmed),
            modifier = GlanceModifier.size(size * 0.55f),
        )
    }
}
