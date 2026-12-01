package com.chk.binancebybit

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Personal PC relay: authenticated, bounded, read-only exchange calls on Android.
 * Never export credentials, raw account identifiers, or a generic signing endpoint.
 */
object UniversalAccountTools {
    private val descriptions = linkedMapOf(
        "bybit_live_wallet" to "Bybit EU: soldes UNIFIED et montants bloqués réels",
        "bybit_live_permissions" to "Permissions Bybit sans identifiants ni secret",
        "bybit_live_orders" to "Ordres Spot ouverts réels; symbol facultatif, limit 1-50, cursor",
        "bybit_order_history" to "Historique des ordres Spot; symbol, limit, cursor, startTime/endTime ms (7j max)",
        "bybit_live_executions" to "Exécutions Spot individuelles: execId, orderId, frais; symbol, limit, cursor, startTime/endTime ms (7j max)",
        "binance_live_wallet" to "Binance Spot: soldes libres et bloqués réels",
        "binance_live_orders" to "Binance Spot: ordres ouverts, symbol obligatoire",
        "binance_live_executions" to "Binance Spot: transactions, commissions, symbol obligatoire, limit, fromId",
        "local_accounting_snapshot" to "Dernier portefeuille et historique texte local, PRU/P&L estimés, exchange bybit ou binance",
        "local_alerts" to "Alarmes locales et état du suivi, sans modification",
        "local_bot_details" to "Règles et journal du Bot, plafonds Auto-Trade; lecture seule",
        "local_chart_state" to "Configuration enregistrée du graphique et dessins",
        "local_tracking_walls" to "Murs actifs locaux, limit 1-30",
        "local_tracking_history" to "Événements et rapprochements probabilistes, interruptions; limit 1-30",
        "local_tracking_notes" to "Carnet Tracking local, limit 1-30",
        "bybit_instrument_rules" to "Règles publiques Spot USDC: minimum, tickSize, précision; symbol"
    )
    @JvmStatic fun addCapabilities(out: JSONArray) {
        descriptions.forEach { (name, description) ->
            out.put(JSONObject().put("name", name).put("readOnly", true).put("description", description))
        }
    }
    @JvmStatic fun supports(action: String): Boolean = action in descriptions && action != "bybit_instrument_rules"

    internal fun optionalSymbol(args: JSONObject): String? {
        val symbol = args.optString("symbol").trim().uppercase(Locale.US)
        if (symbol.isEmpty()) return null
        require(symbol.matches(Regex("[A-Z0-9]{2,32}"))) { "invalid_symbol" }
        return symbol
    }
    internal fun cursor(args: JSONObject): String? {
        val value = args.optString("cursor")
        require(value.length <= 2048 && value.none { it.isISOControl() }) { "invalid_cursor" }
        return value.takeIf { it.isNotBlank() }
    }
    internal fun historyWindow(args: JSONObject): Map<String, String> {
        if (!args.has("startTime") && !args.has("endTime")) return emptyMap()
        require(args.has("startTime") && args.has("endTime")) { "both_history_dates_required" }
        val start = args.optLong("startTime", -1)
        val end = args.optLong("endTime", -1)
        require(start > 0 && end >= start && end - start <= 7L * 24 * 60 * 60 * 1000) { "invalid_history_window" }
        return mapOf("startTime" to start.toString(), "endTime" to end.toString())
    }

    internal fun select(source: JSONObject, fields: String): JSONObject = JSONObject().apply {
        fields.split(' ').filter { it.isNotBlank() }.forEach { key ->
            if (source.has(key) && !source.isNull(key)) {
                val value = source.get(key)
                if (value is String || value is Number || value is Boolean) put(key, value)
            }
        }
    }
    private fun rows(source: JSONArray?, fields: String, limit: Int = 1000): JSONArray = JSONArray().apply {
        if (source != null) for (i in 0 until minOf(source.length(), limit)) {
            source.optJSONObject(i)?.let { put(select(it, fields)) }
        }
    }
    internal fun sanitizeBybit(action: String, result: JSONObject): JSONObject {
        val out = JSONObject()
        when (action) {
            "bybit_live_permissions" -> {
                val spot = result.optJSONObject("permissions")?.let { it.optJSONArray("Spot") ?: it.optJSONArray("spot") }
                out.put("readOnly", result.opt("readOnly") ?: JSONObject.NULL)
                out.put("spotPermissions", JSONArray().apply {
                    if (spot != null) for (i in 0 until spot.length()) {
                        val value = spot.optString(i)
                        if (value.matches(Regex("[A-Za-z0-9_]{1,60}"))) put(value)
                    }
                })
                out.put("deadlineDay", result.opt("deadlineDay") ?: JSONObject.NULL)
            }
            "bybit_live_wallet" -> {
                val accounts = result.optJSONArray("list") ?: JSONArray()
                out.put("accounts", JSONArray().apply {
                    for (i in 0 until accounts.length()) {
                        val account = accounts.optJSONObject(i) ?: continue
                        put(select(account,"accountType totalEquity totalWalletBalance totalAvailableBalance totalMarginBalance")
                            .put("coins",rows(account.optJSONArray("coin"), "coin walletBalance equity usdValue locked free availableToWithdraw borrowAmount")))
                    }
                })
            }
            else -> {
                val fields = if (action == "bybit_live_executions")
                    "symbol execId orderId orderLinkId side orderType execType execQty execPrice execValue execFee feeCurrency feeRate execTime isMaker leavesQty"
                else "symbol orderId orderLinkId side orderType orderStatus price qty leavesQty leavesValue cumExecQty cumExecValue cumExecFee avgPrice createdTime updatedTime timeInForce cancelType rejectReason"
                val list = result.optJSONArray("list") ?: JSONArray()
                out.put("items",rows(list, fields)).put("count",list.length())
                val next = result.optString("nextPageCursor")
                out.put("nextPageCursor",next).put("hasMore",next.isNotBlank())
            }
        }
        return out
    }
    private fun sanitizeBinance(action: String, result: Any): JSONObject {
        return when (action) {
            "binance_live_wallet" -> {
                val account = result as JSONObject
                select(account, "canTrade accountType updateTime").put("balances",
                    rows(account.optJSONArray("balances"),"asset free locked"))
            }
            "binance_live_orders" -> {
                val list = result as JSONArray
                JSONObject().put("items",rows(list,"symbol orderId clientOrderId price origQty executedQty cummulativeQuoteQty status timeInForce type side time updateTime isWorking"))
                    .put("count",list.length())
            }
            else -> {
                val list = result as JSONArray
                JSONObject().put("items",rows(list,"symbol id orderId price qty quoteQty commission commissionAsset time isBuyer isMaker isBestMatch"))
                    .put("count",list.length())
            }
        }
    }
    private var binanceLastMs = 0L
    private var bybitLastMs = 0L
    private var binanceBlockedUntil = 0L
    private fun readExchange(context: Context, action: String, args: JSONObject): JSONObject {
        val bybit = action.startsWith("bybit_")
        val prefix = if (bybit) "bybit" else "binance"
        val store = SecureStore(context)
        val key = store.get(prefix + "_api_key")
        val secret = store.get(prefix + "_api_secret")
        if (key.isBlank() || secret.isBlank()) return error("exchange_not_configured")
        val now = android.os.SystemClock.elapsedRealtime()
        if (!bybit && now < binanceBlockedUntil) return error("binance_rate_limit_cooldown")
        val last = if (bybit) bybitLastMs else binanceLastMs
        if (last > 0 && now - last < 1800) return error("exchange_read_rate_limited")
        if (bybit) bybitLastMs = now else binanceLastMs = now
        return try {
            val result = if (bybit) sanitizeBybit(action, BybitClient(key,secret).universalRead(action,args))
                else sanitizeBinance(action,BinanceClient(key,secret).universalRead(action,args))
            result.put("ok",true).put("readOnly",true).put("live",true)
                .put("source",if (bybit) "android_direct_bybit_eu" else "android_direct_binance")
                .put("retrievedAt",System.currentTimeMillis())
        } catch (e: Exception) {
            // Exchange responses can contain private identifiers. Return only known safe error codes.
            val msg = e.message.orEmpty()
            val code = Regex("^(?:Bybit (?:HTTP )?|Binance HTTP )([0-9]+)").find(msg)?.groupValues?.get(1)
            if (!bybit && (code == "418" || code == "429")) binanceBlockedUntil = now + 30 * 60_000L
            error("exchange_read_failed").put("exchange",prefix).put("exchangeCode",code ?: JSONObject.NULL)
        }
    }
    private fun error(code: String) = JSONObject().put("ok",false).put("error",code).put("readOnly",true)
    private fun local(context: Context, action: String, args: JSONObject): JSONObject {
        val limit = args.optInt("limit",20).coerceIn(1,30)
        val out = JSONObject().put("ok",true).put("readOnly",true).put("live",false)
            .put("source","android_local").put("observedAt",System.currentTimeMillis())
        when (action) {
            "local_accounting_snapshot" -> {
                val exchange = args.optString("exchange","bybit").lowercase(Locale.US)
                if (exchange !in setOf("bybit","binance")) return error("invalid_exchange")
                val prefs = context.getSharedPreferences("chk_workspace",Context.MODE_PRIVATE)
                val raw = prefs.getString("v4_snapshot_"+exchange,null) ?: return error("local_snapshot_missing")
                val snapshot = JSONObject(raw)
                out.put("exchange",exchange).put("portfolio",select(snapshot,"capturedAt totalUsdt totalEur eurUsdt")
                    .put("holdings",rows(snapshot.optJSONArray("holdings"),"asset amount priceUsdt valueUsdt")))
                    .put("historyText",prefs.getString(exchange+"_history","").orEmpty().take(24000))
                    .put("accountingStatus","estimated_from_available_history_not_full_cost_basis")
            }
            "local_alerts" -> {
                val store = LocalAlertStore(context)
                out.put("monitoringEnabled",store.monitoringEnabled()).put("alerts",JSONArray().apply {
                    store.list().take(100).forEach { r -> put(JSONObject().put("id",r.id).put("symbol",r.symbol)
                        .put("condition",r.condition).put("targetPrice",r.targetPrice).put("label",r.label)
                        .put("enabled",r.enabled).put("createdAt",r.createdAt).put("lastTriggeredAt",r.lastTriggeredAt)) }
                })
            }
            "local_bot_details" -> {
                val bot = BotRuleStore(context)
                val policy = AutoTradePolicyStore(context)
                out.put("botEnabled",bot.enabled()).put("autoTradeEnabled",policy.enabled())
                    .put("allowChatGptProposals",policy.allowChatGptProposals()).put("allowCancelReplace",policy.allowCancelReplace())
                    .put("maxOrderUsdc",policy.maxOrderUsdc()).put("dailyCapUsdc",policy.dailyCapUsdc())
                    .put("todayNotional",policy.todayNotional()).put("todayOrders",policy.todayOrders())
                    .put("rules",JSONArray().apply { bot.list().take(50).forEach { r ->
                        put(JSONObject().put("id",r.id).put("name",r.name).put("symbol",r.symbol)
                            .put("action",r.action).put("amountUsdc",r.amountUsdc).put("enabled",r.enabled)
                            .put("priceCondition",r.priceCondition).put("targetPrice",r.targetPrice)
                            .put("rsiEnabled",r.rsiEnabled).put("rsiTimeframe",r.rsiTimeframe)
                            .put("rsiCondition",r.rsiCondition).put("rsiThreshold",r.rsiThreshold)
                            .put("lastTriggeredAt",r.lastTriggeredAt))
                    } }).put("journal",JSONArray().apply { bot.logs().take(limit).forEach { l ->
                        put(JSONObject().put("id",l.id).put("at",l.at).put("level",l.level)
                            .put("category",l.category).put("title",l.title).put("symbol",l.symbol))
                    } })
            }
            "local_chart_state" -> out.put("chart",ChartStateStore(context).loadCurrent().toJson())
            "local_tracking_walls","local_tracking_history","local_tracking_notes" -> {
                val tracking = TrackingStore(context)
                try {
                    when (action) {
                        "local_tracking_walls" -> out.put("walls",JSONArray().apply {
                            tracking.activeWalls(limit).forEach { put(it.toJson()) }
                        })
                        "local_tracking_history" -> out.put("events",tracking.recentEvents(limit))
                            .put("matches",tracking.recentMatches(limit)).put("gaps",tracking.recentGaps(limit))
                            .put("identityAttribution","probabilistic_only")
                        else -> out.put("notes",JSONArray().apply { tracking.notes(limit).forEach { put(it.toJson()) } })
                    }
                } finally { tracking.close() }
            }
            else -> return error("unsupported_local_read")
        }
        return out
    }
    @JvmStatic @Synchronized fun execute(context: Context, action: String, rawArgs: JSONObject?): JSONObject {
        val args = rawArgs ?: JSONObject()
        if (!supports(action)) return error("crypto_action_forbidden")
        return if (action.startsWith("bybit_live_") || action == "bybit_order_history" || action.startsWith("binance_live_"))
            readExchange(context.applicationContext,action,args)
        else local(context.applicationContext,action,args)
    }
}
