package com.pierre.midaso

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.CircularProgressIndicator
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import java.util.Date
import java.util.Locale
import kotlin.math.abs

// State kept per placed widget.
val RangeKey = stringPreferencesKey("range")
val SnapshotKey = stringPreferencesKey("snapshot")
val RefreshingKey = booleanPreferencesKey("refreshing")
val FailedKey = booleanPreferencesKey("failed")

fun rangeOf(prefs: Preferences): Range =
    Range.entries.firstOrNull { it.name == prefs[RangeKey] } ?: Range.D1

// Layout buckets: Glance picks the largest one that fits the widget's current size.
private val TINY = DpSize(50.dp, 50.dp)
private val NARROW = DpSize(130.dp, 50.dp)
private val SMALL = DpSize(130.dp, 150.dp)
private val WIDE = DpSize(250.dp, 50.dp)
private val MEDIUM = DpSize(250.dp, 150.dp)
private val LARGE = DpSize(250.dp, 250.dp)

private val SURFACE = Color(0xFF17181C)
private val CARD = Color(0xFF23252B)
private val TEXT = Color(0xFFF4F4F5)
private val MUTED = Color(0xFFA1A1AA)
private val OFFLINE = Color(0xFF71717A)
private val UP = Color(0xFF4ADE80)
private val DOWN = Color(0xFFFB7185)
private val COIN_INK = Color(0xFF1A1208)
private val BTC = Color(0xFFF7931A)
private val GOLD = Color(0xFFE8B931)

private const val STALE_AFTER_MS = 30 * 60 * 1000L

class MidasoReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MidasoWidget()

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        RefreshWorker.cancel(context)
    }
}

class MidasoWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(TINY, NARROW, SMALL, WIDE, MEDIUM, LARGE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        RefreshWorker.schedule(context)
        val prefs = getAppWidgetState(context, PreferencesGlanceStateDefinition, id)
        if (prefs[SnapshotKey] == null && prefs[FailedKey] != true) RefreshWorker.refreshNow(context)

        provideContent {
            val state = currentState<Preferences>()
            Content(
                snapshot = state[SnapshotKey]?.let(::snapshotFromJson),
                status = Status(
                    range = rangeOf(state),
                    refreshing = state[RefreshingKey] == true,
                    failed = state[FailedKey] == true,
                ),
            )
        }
    }
}

class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        updateAppWidgetState(context, glanceId) { it[RefreshingKey] = true }
        MidasoWidget().update(context, glanceId)
        RefreshWorker.refreshNow(context)
    }
}

private val RangeParam = ActionParameters.Key<String>("range")

class RangeAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        updateAppWidgetState(context, glanceId) {
            it[RangeKey] = parameters[RangeParam] ?: Range.D1.name
            it[RefreshingKey] = true
        }
        MidasoWidget().update(context, glanceId)
        RefreshWorker.refreshNow(context)
    }
}

private data class Status(val range: Range, val refreshing: Boolean, val failed: Boolean)

private class Asset(
    val name: String,
    val short: String,
    val glyph: String,
    val color: Color,
    val decimals: Int,
    val quote: Quote,
) {
    val sparkline = cachedSparkline(quote.closes, color)
    val up = quote.change >= 0
    val changeColor = if (up) UP else DOWN

    fun price(full: Boolean = true) = "$" + String.format(Locale.US, "%,.${if (full) decimals else 0}f", quote.price)
    fun compact() = if (quote.price >= 10_000) String.format(Locale.US, "%.1fk", quote.price / 1000) else String.format(Locale.US, "%,.0f", quote.price)
    fun change() = (if (up) "▲ " else "▼ ") + String.format(Locale.US, "%.2f%%", abs(quote.changePercent))
}

@Composable
private fun Content(snapshot: Snapshot?, status: Status) {
    Box(
        GlanceModifier.fillMaxSize()
            .appWidgetBackground()
            .cornerRadius(android.R.dimen.system_app_widget_background_radius)
            .background(SURFACE)
            .clickable(actionRunCallback<RefreshAction>()),
        contentAlignment = Alignment.Center,
    ) {
        if (snapshot == null) {
            val message = if (status.failed && !status.refreshing) "Can't reach Binance · tap to retry" else "Loading…"
            Label(message, 12.sp, MUTED, modifier = GlanceModifier.padding(12.dp))
            return@Box
        }
        val stale = status.failed || System.currentTimeMillis() - snapshot.updatedAt > STALE_AFTER_MS
        val assets = listOf(
            Asset("Bitcoin", "BTC", "₿", BTC, 0, snapshot.btc),
            Asset("Gold · oz", "Gold", "Au", GOLD, 2, snapshot.gold),
        )
        val priceColor = if (stale) MUTED else TEXT
        when (LocalSize.current) {
            TINY -> Tiny(assets, priceColor)
            NARROW -> Narrow(assets, priceColor)
            SMALL -> Small(assets, priceColor)
            WIDE -> Wide(assets, priceColor)
            MEDIUM -> Medium(assets, priceColor, status, stale, snapshot.updatedAt)
            else -> Large(assets, priceColor, status, stale, snapshot.updatedAt)
        }
    }
}

// 1×1: both tickers, compact numbers, direction arrow only.
@Composable
private fun Tiny(assets: List<Asset>, priceColor: Color) {
    Column(GlanceModifier.fillMaxSize().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        assets.forEachIndexed { i, asset ->
            if (i > 0) Spacer(GlanceModifier.height(6.dp))
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Coin(asset, 14.dp)
                Spacer(GlanceModifier.width(4.dp))
                Label(asset.compact(), 13.sp, priceColor, FontWeight.Bold)
                Spacer(GlanceModifier.defaultWeight())
                Label(if (asset.up) "▲" else "▼", 10.sp, asset.changeColor)
            }
        }
    }
}

// 2×1: side by side with percentage change.
@Composable
private fun Narrow(assets: List<Asset>, priceColor: Color) {
    Row(GlanceModifier.fillMaxSize().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        assets.forEachIndexed { i, asset ->
            if (i > 0) Spacer(GlanceModifier.width(8.dp))
            Column(GlanceModifier.defaultWeight()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Coin(asset, 14.dp)
                    Spacer(GlanceModifier.width(4.dp))
                    Label(asset.short, 11.sp, MUTED)
                }
                Label("$" + asset.compact(), 16.sp, priceColor, FontWeight.Bold)
                Label(asset.change(), 11.sp, asset.changeColor, FontWeight.Medium)
            }
        }
    }
}

// 2×2: stacked tiles with sparklines.
@Composable
private fun Small(assets: List<Asset>, priceColor: Color) {
    Column(GlanceModifier.fillMaxSize().padding(8.dp)) {
        assets.forEachIndexed { i, asset ->
            if (i > 0) Spacer(GlanceModifier.height(6.dp))
            Column(GlanceModifier.defaultWeight().fillMaxWidth().cornerRadius(14.dp).background(CARD).padding(10.dp)) {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Coin(asset, 16.dp)
                    Spacer(GlanceModifier.width(4.dp))
                    Label(asset.short, 11.sp, TEXT, FontWeight.Medium)
                    Spacer(GlanceModifier.defaultWeight())
                    Change(asset, 10.sp)
                }
                Label(asset.price(), 18.sp, priceColor, FontWeight.Bold)
                Sparkline(asset, GlanceModifier.defaultWeight().fillMaxWidth())
            }
        }
    }
}

// 4×1: one row, inline sparklines.
@Composable
private fun Wide(assets: List<Asset>, priceColor: Color) {
    Row(GlanceModifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        assets.forEachIndexed { i, asset ->
            if (i > 0) Spacer(GlanceModifier.width(12.dp))
            Row(GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
                Coin(asset, 20.dp)
                Spacer(GlanceModifier.width(6.dp))
                Column(GlanceModifier.defaultWeight()) {
                    Label(asset.name, 11.sp, MUTED)
                    Label(asset.price(full = false), 17.sp, priceColor, FontWeight.Bold)
                    Label(asset.change(), 11.sp, asset.changeColor, FontWeight.Medium)
                }
                Sparkline(asset, GlanceModifier.width(36.dp).height(24.dp))
            }
        }
    }
}

// 4×2: header, two cards with charts.
@Composable
private fun Medium(assets: List<Asset>, priceColor: Color, status: Status, stale: Boolean, updatedAt: Long) {
    Column(GlanceModifier.fillMaxSize().padding(12.dp)) {
        Row(GlanceModifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
            Label("Live prices", 13.sp, TEXT, FontWeight.Bold)
            Spacer(GlanceModifier.width(6.dp))
            StatusDot(status, stale)
            Spacer(GlanceModifier.width(6.dp))
            Label(updatedLabel(stale, updatedAt), 11.sp, MUTED)
            Spacer(GlanceModifier.defaultWeight())
            RefreshButton(20.dp)
        }
        Spacer(GlanceModifier.height(8.dp))
        Row(GlanceModifier.defaultWeight().fillMaxWidth()) {
            assets.forEachIndexed { i, asset ->
                if (i > 0) Spacer(GlanceModifier.width(8.dp))
                Column(GlanceModifier.defaultWeight().fillMaxHeight().cornerRadius(14.dp).background(CARD).padding(10.dp)) {
                    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Coin(asset, 18.dp)
                        Spacer(GlanceModifier.width(6.dp))
                        Label(asset.name, 12.sp, TEXT, FontWeight.Medium)
                        Spacer(GlanceModifier.defaultWeight())
                        Label(status.range.label, 11.sp, MUTED)
                    }
                    Label(asset.price(), 20.sp, priceColor, FontWeight.Bold)
                    Change(asset, 11.sp)
                    Sparkline(asset, GlanceModifier.defaultWeight().fillMaxWidth().padding(top = 4.dp))
                }
            }
        }
    }
}

// 4×3 and up: range picker, high/low, footer.
@Composable
private fun Large(assets: List<Asset>, priceColor: Color, status: Status, stale: Boolean, updatedAt: Long) {
    Column(GlanceModifier.fillMaxSize().padding(12.dp)) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label("Live prices", 13.sp, TEXT, FontWeight.Bold)
            Spacer(GlanceModifier.width(6.dp))
            StatusDot(status, stale)
            Spacer(GlanceModifier.defaultWeight())
            RangePicker(status.range)
        }
        assets.forEach { asset ->
            Spacer(GlanceModifier.height(8.dp))
            Row(GlanceModifier.defaultWeight().fillMaxWidth().cornerRadius(14.dp).background(CARD).padding(10.dp)) {
                Column(GlanceModifier.width(120.dp).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Coin(asset, 18.dp)
                        Spacer(GlanceModifier.width(6.dp))
                        Label(asset.name, 12.sp, TEXT, FontWeight.Medium)
                    }
                    Label(asset.price(), 22.sp, priceColor, FontWeight.Bold)
                    Change(asset, 11.sp)
                }
                Spacer(GlanceModifier.width(8.dp))
                Column(GlanceModifier.defaultWeight().fillMaxHeight(), horizontalAlignment = Alignment.End) {
                    Label("H " + String.format(Locale.US, "%,.${asset.decimals}f", asset.quote.high), 10.sp, MUTED)
                    Sparkline(asset, GlanceModifier.defaultWeight().fillMaxWidth())
                    Label("L " + String.format(Locale.US, "%,.${asset.decimals}f", asset.quote.low), 10.sp, MUTED)
                }
            }
        }
        Spacer(GlanceModifier.height(6.dp))
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label(updatedLabel(stale, updatedAt) + " · USD · Binance (gold = PAXG)", 10.sp, MUTED, modifier = GlanceModifier.defaultWeight())
            RefreshButton(18.dp)
        }
    }
}

@Composable
private fun Label(
    text: String,
    size: TextUnit,
    color: Color,
    weight: FontWeight = FontWeight.Normal,
    modifier: GlanceModifier = GlanceModifier,
) {
    Text(text, modifier, TextStyle(color = ColorProvider(color), fontSize = size, fontWeight = weight), maxLines = 1)
}

@Composable
private fun Coin(asset: Asset, size: Dp) {
    Box(
        GlanceModifier.size(size).cornerRadius(size / 2).background(asset.color),
        contentAlignment = Alignment.Center,
    ) {
        Label(asset.glyph, (size.value * 0.45f).sp, COIN_INK, FontWeight.Bold)
    }
}

@Composable
private fun Change(asset: Asset, size: TextUnit) {
    Label(
        asset.change(),
        size,
        asset.changeColor,
        FontWeight.Medium,
        GlanceModifier.cornerRadius(50.dp).background(asset.changeColor.copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

@Composable
private fun Sparkline(asset: Asset, modifier: GlanceModifier) {
    Image(ImageProvider(asset.sparkline), contentDescription = null, modifier = modifier, contentScale = ContentScale.FillBounds)
}

// Glance has no animations: a spinner stands in for the pulsing dot while refreshing.
@Composable
private fun StatusDot(status: Status, stale: Boolean) {
    if (status.refreshing) {
        CircularProgressIndicator(GlanceModifier.size(12.dp), ColorProvider(TEXT))
    } else {
        Box(GlanceModifier.size(8.dp).cornerRadius(4.dp).background(if (stale) OFFLINE else UP)) {}
    }
}

@Composable
private fun RefreshButton(size: Dp) {
    Image(
        ImageProvider(R.drawable.ic_refresh),
        contentDescription = "Refresh",
        modifier = GlanceModifier.size(size).clickable(actionRunCallback<RefreshAction>()),
    )
}

@Composable
private fun RangePicker(selected: Range) {
    Row(GlanceModifier.cornerRadius(14.dp).background(CARD).padding(2.dp)) {
        Range.entries.forEach { range ->
            val on = range == selected
            Box(
                GlanceModifier.width(32.dp).height(24.dp).cornerRadius(12.dp)
                    .background(if (on) TEXT else CARD)
                    .clickable(actionRunCallback<RangeAction>(actionParametersOf(RangeParam to range.name))),
                contentAlignment = Alignment.Center,
            ) {
                Label(range.label, 11.sp, if (on) SURFACE else MUTED, FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun updatedLabel(stale: Boolean, updatedAt: Long): String {
    val time = DateFormat.getTimeFormat(LocalContext.current).format(Date(updatedAt))
    return if (stale) "Offline · last $time" else "Updated $time"
}

// Responsive mode sends every layout in one update, so each asset's chart is drawn once and shared.
private val sparklineCache = mutableMapOf<Pair<List<Double>, Color>, Bitmap>()

private fun cachedSparkline(closes: List<Double>, color: Color): Bitmap = synchronized(sparklineCache) {
    if (sparklineCache.size > 8) sparklineCache.clear()
    sparklineCache.getOrPut(closes to color) { drawSparkline(closes, color.toArgb()) }
}

private fun drawSparkline(closes: List<Double>, color: Int): Bitmap {
    val width = 240
    val height = 72
    val stroke = 4f
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    if (closes.size < 2) return bitmap
    val min = closes.min()
    val span = (closes.max() - min).takeIf { it > 0 } ?: 1.0
    val line = Path()
    closes.forEachIndexed { i, value ->
        val x = i * width.toFloat() / (closes.size - 1)
        val y = stroke + (1 - ((value - min) / span).toFloat()) * (height - 2 * stroke)
        if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
    }
    val area = Path(line).apply {
        lineTo(width.toFloat(), height.toFloat())
        lineTo(0f, height.toFloat())
        close()
    }
    val canvas = Canvas(bitmap)
    canvas.drawPath(area, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; alpha = 30 })
    canvas.drawPath(line, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = stroke
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    })
    return bitmap
}
