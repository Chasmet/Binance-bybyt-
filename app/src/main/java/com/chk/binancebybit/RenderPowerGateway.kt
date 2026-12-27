package com.chk.binancebybit

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal enum class PowerState(val enabled: Boolean?, val label: String) {
    ON(true,"En marche"), OFF(false,"Suspendu"), IDLE(true,"En veille"),
    ENABLED(true,"Activé · activité non confirmée"), STARTING(null,"Démarrage en cours"),
    STOPPING(null,"Arrêt en cours"), ERROR(null,"État non confirmé");
    companion object {
        fun parse(json: JSONObject): PowerState {
            if (json.opt("dedicated") != true) return ERROR
            val state = entries.firstOrNull { it.name.equals(json.optString("state"), true) } ?: return ERROR
            // A transition is deliberately not clickable. Never infer OFF from a timeout.
            if (state.enabled != null && json.opt("enabled") != state.enabled) return ERROR
            return state
        }
    }
}
internal class PowerFailure(val status: Int) : IOException(when (status) {
    401,403 -> "Connexion administrateur refusée ou expirée"
    404 -> "Commande non installée sur le serveur personnel"
    409,423 -> "Action bloquée par le serveur ; actualise son état"
    429 -> "Trop de demandes ; réessaie plus tard"
    else -> "Contrôleur indisponible (HTTP $status)"
})
internal interface PowerGateway {
    fun login(password: String): String
    fun status(token: String): PowerState
    fun set(token: String, enabled: Boolean)
}
internal class RenderPowerGateway : PowerGateway {
    // All credentials stay on the original HTTPS origin. No redirects/retries of mutations.
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS).build()
    private fun call(path: String, token: String?, payload: JSONObject?): String {
        val req = Request.Builder().url(ServerDirectory.PERSONAL + path)
            .header("Accept", "application/json").header("Cache-Control", "no-store")
            .header("X-CHK-Power", "1")
        if (token != null) req.header("Authorization", "Bearer $token")
        if (payload != null) req.post(payload.toString().toRequestBody("application/json".toMediaType()))
        return http.newCall(req.build()).execute().use { r ->
            if (!r.isSuccessful) throw PowerFailure(r.code)
            val source = r.body?.source() ?: return@use ""
            if (source.request(64L * 1024 + 1)) throw IOException("Réponse trop longue")
            source.readUtf8()
        }
    }
    override fun login(password: String): String {
        val response = JSONObject(call("/api/login", null, JSONObject().put("password",password)))
        return response.getString("access_token").also { check(it.isNotBlank()) }
    }
    override fun status(token: String) = PowerState.parse(JSONObject(call(ServerDirectory.CONTROL_PATH, token, null)))
    override fun set(token: String, enabled: Boolean) {
        call(ServerDirectory.CONTROL_PATH, token, JSONObject().put("enabled", enabled))
    }
}
