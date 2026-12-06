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
private val SMALL = DpSize(130.dp, 160.dp)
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
private val ETH = Color(0xFF8A9EF0)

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

/** Everything a layout needs. `dense` is true when Ethereum is shown as a third asset. */
private class Ui(val assets: List<Asset>, val priceColor: Color, val status: Status, val stale: Boolean, val updatedAt: Long) {
    val dense = assets.size > 2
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
        val assets = buildList {
            add(Asset("Bitcoin", "BTC", "₿", BTC, 0, snapshot.btc))
            add(Asset("Gold · oz", "Gold", "Au", GOLD, 2, snapshot.gold))
            snapshot.eth?.let { add(Asset("Ethereum", "ETH", "Ξ", ETH, 2, it)) }
        }
        val ui = Ui(assets, if (stale) MUTED else TEXT, status, stale, snapshot.updatedAt)
        when (LocalSize.current) {
            TINY -> Tiny(ui)
            NARROW -> Narrow(ui)
            SMALL -> Small(ui)
            WIDE -> Wide(ui)
            MEDIUM -> Medium(ui)
            else -> Large(ui)
        }
    }
}

// 1×1: one row per asset, compact numbers and direction. The whole widget is the refresh button.
@Composable
private fun Tiny(ui: Ui) {
    Column(GlanceModifier.fillMaxSize().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
        ui.assets.forEachIndexed { i, asset ->
            if (i > 0) Spacer(GlanceModifier.height(3.dp))
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Coin(asset, 12.dp)
                Spacer(GlanceModifier.width(4.dp))
                Label(asset.compact(), 12.sp, ui.priceColor, FontWeight.Bold)
                Spacer(GlanceModifier.defaultWeight())
                Label(if (asset.up) "▲" else "▼", 9.sp, asset.changeColor)
            }
        }
    }
}

// 2×1: one column per asset, refresh on the right.
@Composable
private fun Narrow(ui: Ui) {
    Row(GlanceModifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        ui.assets.forEach { asset ->
            Column(GlanceModifier.defaultWeight()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Coin(asset, 12.dp)
                    Spacer(GlanceModifier.width(3.dp))
                    Label(asset.compact(), if (ui.dense) 12.sp else 14.sp, ui.priceColor, FontWeight.Bold)
                }
                Label(asset.change(), 10.sp, asset.changeColor, FontWeight.Medium)
            }
            Spacer(GlanceModifier.width(4.dp))
        }
        RefreshSlot(ui.status, 24.dp)
    }
}

// 2×2: status row with refresh, then one card per asset.
@Composable
private fun Small(ui: Ui) {
    Column(GlanceModifier.fillMaxSize().padding(6.dp)) {
        Row(GlanceModifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusDot(ui.stale)
            Spacer(GlanceModifier.width(4.dp))
            Label(updatedLabel(ui), 10.sp, MUTED, modifier = GlanceModifier.defaultWeight())
            RefreshSlot(ui.status, 24.dp)
        }
        ui.assets.forEach { asset ->
            Spacer(GlanceModifier.height(4.dp))
            Row(
                GlanceModifier.defaultWeight().fillMaxWidth().cornerRadius(12.dp).background(CARD).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Coin(asset, 16.dp)
                Spacer(GlanceModifier.width(6.dp))
                Column(GlanceModifier.defaultWeight()) {
                    Label(asset.short, 10.sp, MUTED)
                    Label(asset.price(), 14.sp, ui.priceColor, FontWeight.Bold)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Label(asset.change(), 10.sp, asset.changeColor, FontWeight.Medium)
                    Sparkline(asset, GlanceModifier.width(44.dp).height(14.dp))
                }
            }
        }
    }
}

// 4×1: one segment per asset, refresh on the right.
@Composable
private fun Wide(ui: Ui) {
    Row(GlanceModifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        ui.assets.forEach { asset ->
            Row(GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
                Coin(asset, 18.dp)
                Spacer(GlanceModifier.width(6.dp))
                Column(GlanceModifier.defaultWeight()) {
                    Label(asset.price(full = false), if (ui.dense) 14.sp else 16.sp, ui.priceColor, FontWeight.Bold)
                    Label(asset.change(), 10.sp, asset.changeColor, FontWeight.Medium)
                }
                if (!ui.dense) Sparkline(asset, GlanceModifier.width(32.dp).height(20.dp))
            }
            Spacer(GlanceModifier.width(8.dp))
        }
        RefreshSlot(ui.status, 28.dp)
    }
}

// 4×2: header with refresh, one card per asset with a chart.
@Composable
private fun Medium(ui: Ui) {
    Column(GlanceModifier.fillMaxSize().padding(12.dp)) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label("Live prices", 13.sp, TEXT, FontWeight.Bold)
            Spacer(GlanceModifier.width(6.dp))
            StatusDot(ui.stale)
            Spacer(GlanceModifier.width(6.dp))
            Label(updatedLabel(ui), 11.sp, MUTED, modifier = GlanceModifier.defaultWeight())
            RefreshSlot(ui.status, 28.dp)
        }
        Spacer(GlanceModifier.height(6.dp))
        Row(GlanceModifier.defaultWeight().fillMaxWidth()) {
            ui.assets.forEachIndexed { i, asset ->
                if (i > 0) Spacer(GlanceModifier.width(6.dp))
                Column(GlanceModifier.defaultWeight().fillMaxHeight().cornerRadius(14.dp).background(CARD).padding(8.dp)) {
                    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Coin(asset, 16.dp)
                        Spacer(GlanceModifier.width(5.dp))
                        Label(if (ui.dense) asset.short else asset.name, 11.sp, TEXT, FontWeight.Medium, GlanceModifier.defaultWeight())
                        if (!ui.dense) Label(ui.status.range.label, 11.sp, MUTED)
                    }
                    Label(asset.price(full = !ui.dense), if (ui.dense) 15.sp else 19.sp, ui.priceColor, FontWeight.Bold)
                    Change(asset, 10.sp)
                    Sparkline(asset, GlanceModifier.defaultWeight().fillMaxWidth().padding(top = 2.dp))
                }
            }
        }
    }
}

// 4×3 and up: range picker, one card per asset with high/low, footer with refresh.
@Composable
private fun Large(ui: Ui) {
    Column(GlanceModifier.fillMaxSize().padding(12.dp)) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label("Live prices", 13.sp, TEXT, FontWeight.Bold)
            Spacer(GlanceModifier.width(6.dp))
            StatusDot(ui.stale)
            Spacer(GlanceModifier.defaultWeight())
            RangePicker(ui.status.range)
        }
        ui.assets.forEach { asset ->
            Spacer(GlanceModifier.height(6.dp))
            Row(
                GlanceModifier.defaultWeight().fillMaxWidth().cornerRadius(14.dp).background(CARD)
                    .padding(horizontal = 10.dp, vertical = if (ui.dense) 6.dp else 10.dp),
            ) {
                Column(GlanceModifier.width(116.dp).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                    if (ui.dense) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Coin(asset, 16.dp)
                            Spacer(GlanceModifier.width(5.dp))
                            Label(asset.price(), 17.sp, ui.priceColor, FontWeight.Bold)
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Coin(asset, 18.dp)
                            Spacer(GlanceModifier.width(6.dp))
                            Label(asset.name, 12.sp, TEXT, FontWeight.Medium)
                        }
                        Label(asset.price(), 21.sp, ui.priceColor, FontWeight.Bold)
                    }
                    Change(asset, 10.sp)
                }
                Spacer(GlanceModifier.width(8.dp))
                Column(GlanceModifier.defaultWeight().fillMaxHeight(), horizontalAlignment = Alignment.End) {
                    Label("H " + String.format(Locale.US, "%,.${asset.decimals}f", asset.quote.high), 9.sp, MUTED)
                    Sparkline(asset, GlanceModifier.defaultWeight().fillMaxWidth())
                    Label("L " + String.format(Locale.US, "%,.${asset.decimals}f", asset.quote.low), 9.sp, MUTED)
                }
            }
        }
        Spacer(GlanceModifier.height(4.dp))
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label(updatedLabel(ui) + " · USD · Binance (gold = PAXG)", 10.sp, MUTED, modifier = GlanceModifier.defaultWeight())
            RefreshSlot(ui.status, 28.dp)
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

@Composable
private fun StatusDot(stale: Boolean) {
    Box(GlanceModifier.size(8.dp).cornerRadius(4.dp).background(if (stale) OFFLINE else UP)) {}
}

// Refresh button that turns into a spinner while a refresh runs. `size` is the touch area.
@Composable
private fun RefreshSlot(status: Status, size: Dp) {
    Box(
        GlanceModifier.size(size).cornerRadius(size / 2).clickable(actionRunCallback<RefreshAction>()),
        contentAlignment = Alignment.Center,
    ) {
        val icon = GlanceModifier.size(size * 0.7f)
        if (status.refreshing) {
            CircularProgressIndicator(icon, ColorProvider(TEXT))
        } else {
            Image(ImageProvider(R.drawable.ic_refresh), contentDescription = "Refresh", modifier = icon)
        }
    }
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
private fun updatedLabel(ui: Ui): String {
    val time = DateFormat.getTimeFormat(LocalContext.current).format(Date(ui.updatedAt))
    return if (ui.stale) "Offline · last $time" else "Updated $time"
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
