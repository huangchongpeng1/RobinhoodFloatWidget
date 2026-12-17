package com.rhwidget.floatquote

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.CookieHandler
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime

data class QuoteData(
    val symbol: String,
    val price: Double?,
    val prevClose: Double?,
    val bid: Double?,
    val ask: Double?,
    val session: MarketSession,
    val source: String,
    val priceTimeEt: ZonedDateTime?,
    val staleSec: Long?
) {
    val change: Double?
        get() = if (price != null && prevClose != null && prevClose != 0.0) price - prevClose else null

    val changePct: Double?
        get() = if (change != null && prevClose != null && prevClose != 0.0) (change!! / prevClose) * 100.0 else null
}

object QuoteFetcher {
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    private const val QUOTE_URL = "https://api.robinhood.com/marketdata/quotes/?symbols=%s&bounds=24_5"
    private const val HIST_URL =
        "https://api.robinhood.com/marketdata/historicals/%s/?interval=5minute&span=day&bounds=24_5"
    private const val YF_CRUMB_URL = "https://query1.finance.yahoo.com/v1/test/getcrumb"
    private const val YF_QUOTE_URL =
        "https://query1.finance.yahoo.com/v7/finance/quote?symbols=%s&crumb=%s"

    private val cookieManager = CookieManager().apply {
        setCookiePolicy(CookiePolicy.ACCEPT_ALL)
    }

    @Volatile
    private var yfCrumb: String? = null

    init {
        if (CookieHandler.getDefault() == null) {
            CookieHandler.setDefault(cookieManager)
        }
    }

    fun fetchQuote(symbolRaw: String): QuoteData {
        val symbol = symbolRaw.uppercase().trim()
        val encoded = URLEncoder.encode(symbol, "UTF-8")
        val body = httpGet(QUOTE_URL.format(encoded), timeoutMs = 8000)
        val json = JSONObject(body)
        val results = json.optJSONArray("results")
            ?: throw IllegalStateException("该代码没有报价")
        if (results.length() == 0) {
            throw IllegalStateException("未找到 $symbol 的报价")
        }
        val q = results.getJSONObject(0)

        fun num(key: String): Double? {
            if (q.isNull(key)) return null
            val v = q.optString(key, "")
            return v.toDoubleOrNull()
        }

        val regPrice = num("last_trade_price")
        val regTime = MarketSessionUtil.parseTimestamp(q.optString("venue_last_trade_time", ""))
        val extPrice = num("last_non_reg_trade_price") ?: num("last_extended_hours_trade_price")
        val extTime = MarketSessionUtil.parseTimestamp(q.optString("venue_last_non_reg_trade_time", ""))
        var prev = num("adjusted_previous_close") ?: num("previous_close")
        val bid = num("bid_price")
        val ask = num("ask_price")

        val nowEt = MarketSessionUtil.etNow()
        val nowInstant = Instant.now()
        val session = MarketSessionUtil.currentSession(nowEt)

        var price = regPrice
        var priceTime = regTime
        var source = "RH"

        if (session in listOf(MarketSession.PRE, MarketSession.POST, MarketSession.OVER) && extPrice != null) {
            if (regTime == null || (extTime != null && !extTime.isBefore(regTime))) {
                price = extPrice
                priceTime = extTime
                source = "RH 盘外"
            }
        }

        if (session == MarketSession.OVER) {
            prev = resolveOvernightPrev(q, regPrice, regTime, prev, nowEt)
            val rhStale = priceTime?.let { Duration.between(it.toInstant(), nowInstant).seconds } ?: Long.MAX_VALUE
            if (price != null && rhStale <= 180) {
                source = "RH 24H"
            } else {
                data class Candidate(
                    val instant: Instant,
                    val p: Double,
                    val t: ZonedDateTime,
                    val src: String
                )

                val candidates = mutableListOf<Candidate>()
                if (price != null && priceTime != null) {
                    candidates.add(Candidate(priceTime.toInstant(), price, priceTime, source))
                }

                fetchYahooOvernight(symbol)?.let { yf ->
                    candidates.add(Candidate(yf.timeEt.toInstant(), yf.price, yf.timeEt, yf.source))
                    if (prev == null && yf.prevClose != null) {
                        prev = yf.prevClose
                    }
                }

                fetchRhOvernightHist(symbol)?.let { rh ->
                    candidates.add(Candidate(rh.timeEt.toInstant(), rh.price, rh.timeEt, rh.source))
                }

                candidates.maxByOrNull { it.instant }?.let { best ->
                    price = best.p
                    priceTime = best.t
                    source = best.src
                }
            }
        }

        val staleSec = priceTime?.let { Duration.between(it.toInstant(), nowInstant).seconds }

        return QuoteData(
            symbol = q.optString("symbol", symbol).ifBlank { symbol },
            price = price,
            prevClose = prev,
            bid = bid,
            ask = ask,
            session = session,
            source = source,
            priceTimeEt = priceTime,
            staleSec = staleSec
        )
    }

    private fun resolveOvernightPrev(
        q: JSONObject,
        regPrice: Double?,
        regTime: ZonedDateTime?,
        prev: Double?,
        nowEt: ZonedDateTime
    ): Double? {
        if (regPrice == null || regTime == null) return prev
        val prevDate = q.optString("previous_close_date", "")
        if (prevDate.isNotBlank()) {
            val regDateStr = regTime.toLocalDate().toString()
            if (regDateStr > prevDate) return regPrice
        } else if (nowEt.hour >= 20 && nowEt.dayOfWeek.value <= 4 && regTime.toLocalDate() == nowEt.toLocalDate()) {
            return regPrice
        }
        return prev
    }

    private data class OvernightCandidate(
        val price: Double,
        val timeEt: ZonedDateTime,
        val prevClose: Double?,
        val source: String
    )

    private fun fetchYahooOvernight(symbol: String): OvernightCandidate? {
        return try {
            var crumb = yfCrumb
            if (crumb.isNullOrBlank()) {
                refreshYahooCrumb()
                crumb = yfCrumb
            }
            if (crumb.isNullOrBlank()) return null

            val url = YF_QUOTE_URL.format(
                URLEncoder.encode(symbol, "UTF-8"),
                URLEncoder.encode(crumb, "UTF-8")
            )
            val resp = try {
                httpGet(url, timeoutMs = 6000)
            } catch (_: Exception) {
                refreshYahooCrumb()
                val newCrumb = yfCrumb ?: return null
                httpGet(
                    YF_QUOTE_URL.format(
                        URLEncoder.encode(symbol, "UTF-8"),
                        URLEncoder.encode(newCrumb, "UTF-8")
                    ),
                    timeoutMs = 6000
                )
            }
            val root = JSONObject(resp)
            val result = root.optJSONObject("quoteResponse")?.optJSONArray("result") ?: return null
            if (result.length() == 0) return null
            val row = result.getJSONObject(0)
            val ovPrice = row.optDouble("overnightMarketPrice", Double.NaN)
            val ovTs = row.optLong("overnightMarketTime", 0L)
            val regPrice = row.optDouble("regularMarketPrice", Double.NaN)
            val regPrev = row.optDouble("regularMarketPreviousClose", Double.NaN)
            val marketState = row.optString("marketState", "")
            val prev = if (marketState == "OVERNIGHT" && !regPrice.isNaN()) regPrice
            else if (!regPrev.isNaN()) regPrev else null

            if (!ovPrice.isNaN() && ovTs > 0L) {
                val dt = Instant.ofEpochSecond(ovTs).atZone(MarketSessionUtil.ET_ZONE)
                return OvernightCandidate(ovPrice, dt, prev, "YH 夜盘")
            }
            if (marketState == "OVERNIGHT") {
                val fd = row.optDouble("fulldayPrice", Double.NaN)
                if (!fd.isNaN()) {
                    return OvernightCandidate(fd, MarketSessionUtil.etNow(), prev, "YH 23H")
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun refreshYahooCrumb() {
        try {
            try {
                httpGet("https://fc.yahoo.com", timeoutMs = 4000)
            } catch (_: Exception) {
                // fc.yahoo.com returns 404 with Set-Cookie, which is expected
            }
            val crumb = httpGet(YF_CRUMB_URL, timeoutMs = 5000).trim()
            if (crumb.isNotEmpty()) {
                yfCrumb = crumb
            }
        } catch (_: Exception) {
        }
    }

    private fun fetchRhOvernightHist(symbol: String): OvernightCandidate? {
        return try {
            val url = HIST_URL.format(URLEncoder.encode(symbol, "UTF-8"))
            val body = httpGet(url, timeoutMs = 6000)
            val hist = JSONObject(body).optJSONArray("historicals") ?: return null
            var lastBar: JSONObject? = null
            for (i in hist.length() - 1 downTo 0) {
                val bar = hist.getJSONObject(i)
                if (bar.optString("session") == "overnight" && !bar.optBoolean("interpolated", false)) {
                    lastBar = bar
                    break
                }
            }
            val bar = lastBar ?: return null
            val closePrice = bar.optString("close_price", "").toDoubleOrNull() ?: return null
            val begins = MarketSessionUtil.parseTimestamp(bar.optString("begins_at", "")) ?: return null
            val nowUtc = Instant.now()
            val endUtc = minOf(begins.toInstant().plusSeconds(300), nowUtc)
            val endEt = endUtc.atZone(ZoneOffset.UTC).withZoneSameInstant(MarketSessionUtil.ET_ZONE)
            OvernightCandidate(closePrice, endEt, null, "RH 5分")
        } catch (_: Exception) {
            null
        }
    }

    private fun httpGet(urlStr: String, timeoutMs: Int): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "application/json")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { s ->
                BufferedReader(InputStreamReader(s, Charsets.UTF_8)).readText()
            } ?: ""
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            text
        } finally {
            conn.disconnect()
        }
    }
}
