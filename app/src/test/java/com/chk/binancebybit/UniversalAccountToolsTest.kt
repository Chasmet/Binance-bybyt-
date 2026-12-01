package com.chk.binancebybit

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class UniversalAccountToolsTest {
    @Test fun noTradingOrCredentialRoutes() {
        for (action in listOf("create_order","cancel_order","withdraw","transfer","sign","api_secret"))
            assertFalse(UniversalAccountTools.supports(action))
        assertTrue(UniversalAccountTools.supports("bybit_live_executions"))
        assertTrue(UniversalAccountTools.supports("binance_live_wallet"))
    }
    @Test fun exactExecutionFieldsButNoSecrets() {
        val row = JSONObject().put("execId","trade1").put("orderId","order1").put("execFee","0.001")
            .put("apiKey","do-not-export").put("secret","do-not-export")
        val sanitized = UniversalAccountTools.sanitizeBybit("bybit_live_executions",
            JSONObject().put("list",JSONArray().put(row)).put("nextPageCursor","next"))
        assertEquals("0.001",sanitized.getJSONArray("items").getJSONObject(0).getString("execFee"))
        assertFalse(sanitized.toString().contains("do-not-export"))
        assertTrue(sanitized.getBoolean("hasMore"))
    }
    @Test fun permissionResponseNeverReturnsKeys() {
        val raw = JSONObject().put("apiKey","private").put("secret","private")
            .put("readOnly",0).put("permissions",JSONObject().put("Spot",JSONArray().put("SpotTrade")))
        val sanitized = UniversalAccountTools.sanitizeBybit("bybit_live_permissions",raw)
        assertFalse(sanitized.toString().contains("private"))
        assertEquals("SpotTrade",sanitized.getJSONArray("spotPermissions").getString(0))
    }
    @Test(expected = IllegalArgumentException::class) fun rejectInjectedSymbol() {
        UniversalAccountTools.optionalSymbol(JSONObject().put("symbol","BTCUSDC&x=1"))
    }
    @Test(expected = IllegalArgumentException::class) fun rejectOversizeHistoryWindow() {
        UniversalAccountTools.historyWindow(JSONObject().put("startTime",1L).put("endTime",8L*86400000L))
    }
}
