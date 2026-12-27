package com.chk.binancebybit

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Per Android package. No preference write ever suspends a shared Render host.
 * An operation already begun gets to finish, including an order whose claim was accepted.
 * Calls from other threads after OFF cannot obtain a lease. No alternate host is tried. */
internal object RenderRoute {
    private const val KEY="render_enabled"
    private const val PREFS="chk_crypto_routes"
    private val lock=Any()
    private val nested=ThreadLocal<Boolean>()
    private fun prefs(c:Context)=c.applicationContext.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
    fun enabled(c:Context)=prefs(c).getBoolean(KEY,true) // preserve the existing route on upgrade
    fun set(c:Context,on:Boolean) = synchronized(lock) {
        check(prefs(c).edit().putBoolean(KEY,on).commit()) { "Réglage non enregistré" }
    }
    fun <T> use(c:Context,block:()->T):T {
        if (nested.get()==true) return block()
        synchronized(lock) { check(enabled(c)) { "Liaison Render désactivée pour CHK Crypto" }; nested.set(true) }
        return try { block() } finally { nested.remove() }
    }
    fun probe(c:Context)=use(c) {
        val conn=URL(ServerDirectory.RENDER+"/health").openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects=false; conn.useCaches=false
            conn.connectTimeout=10000; conn.readTimeout=10000
            check(conn.responseCode==200) { "État non confirmé" }
            val body=conn.inputStream.bufferedReader().use { reader ->
                val out=StringBuilder(); val buf=CharArray(2048)
                while(true) { val n=reader.read(buf); if(n<0)break; check(out.length+n<=32768); out.append(buf,0,n) }
                out.toString()
            }
            check(JSONObject(body).optString("gatewayVersion").isNotBlank()) { "Passerelle non reconnue" }
        } finally { conn.disconnect() }
    }
}
