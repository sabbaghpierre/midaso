package com.pierre.midaso

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

enum class Range(val label: String, val interval: String, val limit: Int) {
    D1("1D", "1h", 24),
    W1("1W", "4h", 42),
    M1("1M", "1d", 30),
    Y1("1Y", "1w", 52),
}

data class Quote(
    val price: Double,
    val change: Double,
    val high: Double,
    val low: Double,
    val closes: List<Double>,
) {
    val changePercent get() = change / (price - change) * 100
}

data class Snapshot(val btc: Quote, val gold: Quote, val eth: Quote?, val updatedAt: Long)

/** Public Binance market data. Gold is PAX Gold (PAXG), a token backed by one troy ounce. */
object Binance {
    private const val KLINES = "https://data-api.binance.vision/api/v3/klines"

    suspend fun fetch(range: Range, withEth: Boolean): Snapshot = withContext(Dispatchers.IO) {
        Snapshot(
            btc = quote("BTCUSDT", range),
            gold = quote("PAXGUSDT", range),
            eth = if (withEth) quote("ETHUSDT", range) else null,
            updatedAt = System.currentTimeMillis(),
        )
    }

    private fun quote(symbol: String, range: Range): Quote {
        val url = URL("$KLINES?symbol=$symbol&interval=${range.interval}&limit=${range.limit}")
        val connection = url.openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        val body = try {
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
        // Each kline: [openTime, open, high, low, close, ...] with prices as strings.
        val klines = JSONArray(body)
        val candles = List(klines.length()) { klines.getJSONArray(it) }
        val closes = candles.map { it.getString(4).toDouble() }
        return Quote(
            price = closes.last(),
            change = closes.last() - candles.first().getString(1).toDouble(),
            high = candles.maxOf { it.getString(2).toDouble() },
            low = candles.minOf { it.getString(3).toDouble() },
            closes = closes,
        )
    }
}

fun Snapshot.toJson(): String = JSONObject()
    .put("btc", btc.toJson())
    .put("gold", gold.toJson())
    .put("eth", eth?.toJson())
    .put("updatedAt", updatedAt)
    .toString()

fun snapshotFromJson(json: String): Snapshot {
    val o = JSONObject(json)
    return Snapshot(
        btc = quoteFromJson(o.getJSONObject("btc")),
        gold = quoteFromJson(o.getJSONObject("gold")),
        eth = o.optJSONObject("eth")?.let(::quoteFromJson),
        updatedAt = o.getLong("updatedAt"),
    )
}

private fun Quote.toJson() = JSONObject()
    .put("price", price)
    .put("change", change)
    .put("high", high)
    .put("low", low)
    .put("closes", JSONArray(closes))

private fun quoteFromJson(o: JSONObject): Quote {
    val closes = o.getJSONArray("closes")
    return Quote(
        price = o.getDouble("price"),
        change = o.getDouble("change"),
        high = o.getDouble("high"),
        low = o.getDouble("low"),
        closes = List(closes.length()) { closes.getDouble(it) },
    )
}
