package com.chk.binancebybit;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Isolated, opt-in CHK Crypto agent for the user's own universal MCP PC.
 * Private Binance/Bybit API keys NEVER leave SecureStore.
 * Supported remote actions are strictly read-only; orders, cancellation,
 * transfer, withdrawal, and signing are impossible through this agent.
 */
public final class CryptoUniversalAgent {
    public static final String BASE_URL = ServerDirectory.PERSONAL;
    public static final String MCP_URL = BASE_URL + "/mcp";
    public static final String APP_NAME = "CHK Crypto Analyse 2";
    private static final String PREFS = "chk_universal_crypto";
    private static final String SECRET_KEY = "universal_crypto_app_secret";
    private static final String IDENTITY_KEY = "universal_crypto_identity_v2";
    static final long CONTACT_FRESH_MS = 45_000L;

    private static final class Identity {
        final String id, secret;
        Identity(String id, String secret) { this.id = id; this.secret = secret; }
    }

    private static boolean validIdentity(String id, String secret) {
        return id != null && id.matches("^[a-f0-9-]{36}$")
                && secret != null && secret.startsWith("chkapp_");
    }

    /** Prefer one encrypted atomic record; legacy data is retained for migration. */
    private static Identity identity(Context context) {
        SecureStore store = new SecureStore(context.getApplicationContext());
        String packed = store.get(IDENTITY_KEY);
        if (!packed.isEmpty()) {
            try {
                JSONObject o = new JSONObject(packed);
                String id = o.optString("id"), secret = o.optString("secret");
                if (validIdentity(id, secret)) return new Identity(id, secret);
            } catch (Exception ignored) { }
        }
        String id = prefs(context).getString("app_id", "");
        String secret = store.get(SECRET_KEY);
        return validIdentity(id, secret) ? new Identity(id, secret) : null;
    }

    private static void saveIdentity(Context context, Identity id) throws Exception {
        SecureStore store = new SecureStore(context.getApplicationContext());
        String encoded = new JSONObject().put("id", id.id).put("secret", id.secret).toString();
        store.putDurable(IDENTITY_KEY, encoded);
        if (!encoded.equals(store.get(IDENTITY_KEY)))
            throw new java.io.IOException("L'identité locale n'a pas été sauvegardée.");
    }

    static boolean isContactFresh(long seen, long now) {
        return seen > 0 && now >= seen && now - seen <= CONTACT_FRESH_MS;
    }

    static boolean isPairingRejected(int status) {
        return status == 401 || status == 403 || status == 404;
    }

    public static boolean needsRePair(Context context) {
        return prefs(context).getBoolean("pairing_rejected", false);
    }

    private static final class ServerHttpException extends java.io.IOException {
        final int status;
        ServerHttpException(int status) {
            super("Serveur universel : HTTP " + status);
            this.status = status;
        }
    }
    private static final int MAX_HOLDINGS = 35;

    private CryptoUniversalAgent() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isPaired(Context context) {
        return identity(context) != null;
    }

    public static boolean isEnabled(Context context) {
        return prefs(context).getBoolean("enabled", false) && isPaired(context);
    }

    public static String status(Context context) {
        SharedPreferences p = prefs(context);
        if (!isPaired(context)) return "Non appairé • mot de passe du serveur PC requis une seule fois";
        long seen = p.getLong("last_poll_ms", 0);
        String state;
        if (needsRePair(context)) state = "Association refusée par le serveur • réappairage nécessaire";
        else if (!isEnabled(context)) state = "Surveillance arrêtée • identité conservée";
        else if (p.getString("last_error", "").isEmpty() && isContactFresh(seen, System.currentTimeMillis()))
            state = "Connecté • liaison MCP authentifiée";
        else state = "Surveillance activée • reconnexion en cours";
        if (seen > 0) state += " • Dernier contact : " + new java.text.SimpleDateFormat(
                "dd/MM HH:mm", java.util.Locale.FRANCE).format(new java.util.Date(seen));
        String error = p.getString("last_error", "");
        if (error != null && !error.isEmpty()) state += "\nDernière erreur : " + error;
        String caps = p.getString("visual_caps_error", "");
        if (caps != null && !caps.isEmpty()) state += "\n" + caps;
        return state;
    }

    /** Password is used transiently; only the app-scoped secret is stored. */
    public static synchronized void pair(Context context, String password) throws Exception {
        // Do not register another device for a normal reconnect or temporary outage.
        if (isPaired(context) && !needsRePair(context)) return;
        if (password == null || password.length() < 16)
            throw new IllegalArgumentException("Copie le mot de passe administrateur depuis CHK SERVEUR PC UNIVERSEL.");
        JSONObject login = request("POST", "/api/login",
                new JSONObject().put("password", password), null);
        String ownerToken = login.optString("access_token");
        if (ownerToken.isEmpty()) throw new IllegalStateException("Authentification PC refusée.");
        JSONArray abilities = capabilities();
        JSONObject registration = request("POST", "/api/apps",
                new JSONObject().put("name", APP_NAME).put("capabilities", abilities), ownerToken);
        String id = registration.getString("id");
        String secret = registration.getString("secret");
        if (!validIdentity(id, secret))
            throw new IllegalStateException("L'identité Android fournie par le serveur est invalide.");
        saveIdentity(context, new Identity(id, secret));
        if (!prefs(context).edit().putBoolean("enabled", true).putLong("last_poll_ms", 0)
                .remove("pairing_rejected").remove("last_error").remove("visual_caps_error")
                .putBoolean("caps_universal_v0118", true).commit())
            throw new java.io.IOException("Les réglages de connexion n'ont pas été enregistrés.");
    }

    private static JSONArray capabilities() throws Exception {
        JSONArray abilities = new JSONArray()
                .put(new JSONObject().put("name", "portfolio_snapshot").put("readOnly", true)
                        .put("description", "Lecture des derniers portefeuilles locaux, sans clés API"))
                .put(new JSONObject().put("name", "tracking_status").put("readOnly", true)
                        .put("description", "État du Tracking local Binance et Bybit, sans trading"))
                .put(new JSONObject().put("name", "app_diagnostics").put("readOnly", true)
                        .put("description", "Version Android, liaison MCP, état réseau"))
                .put(new JSONObject().put("name", "market_watch_status").put("readOnly", true)
                        .put("description", "État des alertes, du Bot et de la surveillance"))
                .put(new JSONObject().put("name", "bot_rules_summary").put("readOnly", true)
                        .put("description", "Comptage des règles Bot CHK, sans exécution"))
                .put(new JSONObject().put("name", "bybit_spot_universe").put("readOnly", true)
                        .put("description", "Toutes les paires Bybit EU Spot USDC actives, sans pagination Spot"))
                .put(new JSONObject().put("name", "bybit_spot_tickers").put("readOnly", true)
                        .put("description", "Prix, volume, spread et variations des paires Spot USDC"))
                .put(new JSONObject().put("name", "bybit_market_scan").put("readOnly", true)
                        .put("description", "Scanner toutes les paires Bybit EU Spot USDC classées par volume 24h"))
                .put(new JSONObject().put("name", "bybit_kline").put("readOnly", true)
                        .put("description", "Bougies Spot USDC; args symbol, interval=1/5/15/60/240/D/W, limit<=200"))
                .put(new JSONObject().put("name", "bybit_orderbook").put("readOnly", true)
                        .put("description", "Carnet Bybit EU Spot USDC top 25; args symbol"))
                .put(new JSONObject().put("name", "bybit_indicators").put("readOnly", true)
                        .put("description", "RSI, EMA, MACD, ATR, Bollinger depuis bougies clôturées; args symbol, interval"))
                .put(new JSONObject().put("name", "bybit_exchange_time").put("readOnly", true)
                        .put("description", "Horloge publique de la plateforme Bybit EU"));
        addVisualCapabilities(abilities);
        UniversalAccountTools.addCapabilities(abilities);
        return abilities;
    }

    /** Uses original app-scoped token. No administrator password or new registration needed. */
    private static void refreshCapabilitiesIfNeeded(Context context, String id, String secret) {
        SharedPreferences p = prefs(context);
        if (p.getBoolean("caps_universal_v0118", false)) return;
        long now = System.currentTimeMillis();
        if (now - p.getLong("last_universal_caps_attempt_v0118", 0) < 30_000L) return;
        p.edit().putLong("last_universal_caps_attempt_v0118", now).apply();
        try {
            JSONArray abilities = capabilities();
            request("PUT", "/api/agent/" + id + "/capabilities",
                    new JSONObject().put("capabilities", abilities), secret);
            p.edit().putBoolean("caps_universal_v0118", true).remove("visual_caps_error").apply();
        } catch (Exception e) {
            // An older PC server will return 404 until updated; existing tools keep working.
            p.edit().putString("visual_caps_error", "Serveur PC à mettre à jour : " +
                    String.valueOf(e.getMessage()).substring(0, Math.min(80, String.valueOf(e.getMessage()).length()))).apply();
        }
    }
    private static void addVisualCapabilities(JSONArray abilities) throws Exception {
        for (String name : new String[]{"ui_status","ui_inspect","ui_capture","ui_click",
                "ui_tap","ui_long_press","ui_swipe","ui_type","ui_back"}) {
            boolean read = name.equals("ui_status") || name.equals("ui_inspect") || name.equals("ui_capture");
            abilities.put(new JSONObject().put("name", name).put("readOnly", read)
                    .put("description", read
                            ? "Lecture écran CHK Crypto seulement, autorisation Accessibilité obligatoire"
                            : "Commande CHK Crypto seulement; approbation MCP et contrôle actif requis"));
        }
    }

    public static void enable(Context context, boolean enabled) {
        if (enabled && !isPaired(context)) throw new IllegalStateException("Appairage nécessaire.");
        SharedPreferences p = prefs(context);
        SharedPreferences.Editor change = p.edit().putBoolean("enabled", enabled);
        if (enabled && !p.getBoolean("enabled", false)) change.remove("last_poll_ms").remove("last_error");
        if (!change.commit())
            throw new IllegalStateException("Impossible de sauvegarder le réglage de connexion.");
    }

    /** Runs from the service's dedicated background worker, never UI thread. */
    public static synchronized void pollOnce(Context context) throws Exception {
        if (!isEnabled(context)) return;
        Identity credentials = identity(context);
        if (credentials == null) throw new IllegalStateException("Identité Android non appairée.");
        String id = credentials.id, secret = credentials.secret;
        // Migrate on the worker, never ask for the administrator password again.
        if (new SecureStore(context.getApplicationContext()).get(IDENTITY_KEY).isEmpty())
            saveIdentity(context, credentials);
        refreshCapabilitiesIfNeeded(context, id, secret);
        JSONObject received;
        try {
            received = request("GET", "/api/agent/" + id + "/poll", null, secret);
        } catch (ServerHttpException e) {
            if (isPairingRejected(e.status)) prefs(context).edit().putBoolean("pairing_rejected", true).apply();
            throw e;
        }
        if (received.has("error") || (received.has("ok") && !received.optBoolean("ok", false)))
            throw new java.io.IOException("Le serveur a refusé la liaison MCP.");
        prefs(context).edit().putLong("last_poll_ms", System.currentTimeMillis())
                .remove("pairing_rejected").remove("last_error").apply();
        if (!isEnabled(context)) return; // A stop can race an in-flight poll.
        JSONObject task = received.optJSONObject("task");
        if (task == null) return;
        String taskId = task.optString("id");
        if (!taskId.matches("^[a-f0-9-]{36}$")) throw new IllegalStateException("Identifiant de tâche invalide.");
        String action = task.optString("action");
        JSONObject result;
        try {
            JSONObject taskArgs = task.optJSONObject("args");
            if (taskArgs == null) taskArgs = task.optJSONObject("arguments");
            switch (action) {
                case "ui_status":
                case "ui_inspect":
                case "ui_capture":
                case "ui_click":
                case "ui_tap":
                case "ui_long_press":
                case "ui_swipe":
                case "ui_type":
                case "ui_back":
                    result = CryptoVisualAccessibilityService.execute(context, action, taskArgs);
                    break;
                case "bybit_spot_universe":
                case "bybit_spot_tickers":
                case "bybit_market_scan":
                case "bybit_kline":
                case "bybit_orderbook":
                case "bybit_indicators":
                case "bybit_exchange_time":
                case "bybit_instrument_rules":
                    result = CryptoMarketMcpTools.execute(action, taskArgs);
                    break;
                case "portfolio_snapshot":
                    result = portfolioSnapshot(context);
                    break;
                case "tracking_status":
                    result = trackingStatus(context);
                    break;
                case "app_diagnostics":
                    result = appDiagnostics(context);
                    break;
                case "market_watch_status":
                    result = marketWatchStatus(context);
                    break;
                case "bot_rules_summary":
                    result = botRulesSummary(context);
                    break;
                default:
                    result = UniversalAccountTools.supports(action)
                            ? UniversalAccountTools.execute(context, action, taskArgs)
                            : new JSONObject().put("ok", false).put("error", "crypto_action_forbidden");
            }
        } catch (Exception error) {
            result = new JSONObject().put("ok", false).put("error", "crypto_read_failed");
        }
        // Account tools are GET-only; no exchange credentials or trading actions are exposed.
        request("POST", "/api/agent/" + id + "/result",
                new JSONObject().put("task_id", taskId).put("result", result), secret);
    }

    static JSONObject portfolioSnapshot(Context context) throws Exception {
        SharedPreferences p = context.getSharedPreferences("chk_workspace", Context.MODE_PRIVATE);
        JSONObject response = new JSONObject().put("ok", true)
                .put("kind", "cached_portfolio_snapshot")
                .put("readOnly", true)
                .put("capturedAt", System.currentTimeMillis())
                .put("note", "Dernières données enregistrées sur Android, pas un portefeuille live. Aucun secret API transmis.");
        for (String exchange : new String[]{"binance", "bybit"}) {
            String raw = p.getString("v4_snapshot_" + exchange, "");
            JSONObject summary = new JSONObject().put("available", false);
            if (raw != null && !raw.isEmpty()) {
                JSONObject local = new JSONObject(raw);
                JSONArray original = local.optJSONArray("holdings");
                JSONArray items = new JSONArray();
                int count = original == null ? 0 : original.length();
                for (int i = 0; i < count && i < MAX_HOLDINGS; i++) {
                    JSONObject h = original.optJSONObject(i);
                    if (h == null) continue;
                    items.put(new JSONObject().put("asset", h.optString("asset"))
                            .put("amount", h.optDouble("amount"))
                            .put("priceUsdt", h.optDouble("priceUsdt"))
                            .put("valueUsdt", h.optDouble("valueUsdt")));
                }
                summary = new JSONObject().put("available", true)
                        .put("capturedAt", local.optLong("capturedAt"))
                        .put("totalUsdt", local.optDouble("totalUsdt"))
                        .put("totalEur", local.optDouble("totalEur"))
                        .put("holdingsTotal", count)
                        .put("holdingsIncluded", items.length())
                        .put("holdingsTruncated", count > MAX_HOLDINGS)
                        .put("holdings", items);
            }
            response.put(exchange, summary);
        }
        return response;
    }

    static JSONObject trackingStatus(Context context) throws Exception {
        SharedPreferences runtime = context.getSharedPreferences("chk_tracking_runtime", Context.MODE_PRIVATE);
        boolean enabled;
        TrackingStore store = new TrackingStore(context);
        try { enabled = store.enabled(); }
        finally { store.close(); }
        return new JSONObject().put("ok", true).put("readOnly", true)
                .put("kind", "tracking_status")
                .put("trackingEnabled", enabled)
                .put("trackedAssetCount", runtime.getInt("tracked_asset_count", 0))
                .put("binanceConnected", runtime.getBoolean("binance_connected", false))
                .put("bybitConnected", runtime.getBoolean("bybit_connected", false))
                .put("observedAt", System.currentTimeMillis());
    }

    public static void testConnection(Context context) throws Exception {
        if (!isEnabled(context))
            throw new IllegalStateException("Active le suivi permanent pour vérifier la liaison authentifiée.");
        pollOnce(context);
        if (!isEnabled(context) || !isContactFresh(prefs(context).getLong("last_poll_ms", 0), System.currentTimeMillis()))
            throw new java.io.IOException("Connexion MCP non confirmée.");
        prefs(context).edit().putLong("last_check_ms", System.currentTimeMillis()).apply();
    }

    private static JSONObject appDiagnostics(Context context) throws Exception {
        String version;
        try {
            version = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Exception e) {version="unknown";}
        return new JSONObject().put("ok", true).put("readOnly", true)
                .put("application", "CHK Crypto").put("packageName", context.getPackageName())
                .put("version", version).put("androidApi", android.os.Build.VERSION.SDK_INT)
                .put("paired", isPaired(context)).put("workerEnabled", isEnabled(context))
                .put("lastPollAt", prefs(context).getLong("last_poll_ms", 0))
                .put("observedAt", System.currentTimeMillis());
    }

    private static JSONObject marketWatchStatus(Context context) throws Exception {
        LocalAlertStore alerts = new LocalAlertStore(context);
        BotRuleStore bot = new BotRuleStore(context);
        AutoTradePolicyStore trade = new AutoTradePolicyStore(context);
        return new JSONObject().put("ok", true).put("readOnly", true)
                .put("alertMonitorEnabled", alerts.monitoringEnabled())
                .put("activeAlertCount", alerts.activeCount())
                .put("botEnabled", bot.enabled())
                .put("activeBotRuleCount", bot.activeCount())
                .put("autoTradeEnabled", trade.enabled())
                .put("universalMcpWorkerEnabled", isEnabled(context))
                .put("lastObservedAt", System.currentTimeMillis());
    }

    private static JSONObject botRulesSummary(Context context) throws Exception {
        BotRuleStore bot = new BotRuleStore(context);
        return new JSONObject().put("ok", true).put("readOnly", true)
                .put("botEnabled", bot.enabled()).put("activeRuleCount", bot.activeCount())
                .put("totalRules", bot.list().size())
                .put("tradingActionsPermitted", false)
                .put("observedAt", System.currentTimeMillis());
    }

    private static JSONObject request(String method, String path, JSONObject body, String bearer) throws Exception {
        if (!(path.equals("/health") || path.startsWith("/api/")) || path.contains("..") || path.contains("?"))
            throw new SecurityException("Chemin MCP Android interdit.");
        HttpURLConnection conn = (HttpURLConnection) new URL(BASE_URL + path).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(15_000);
        conn.setInstanceFollowRedirects(false);
        conn.setRequestProperty("Accept", "application/json");
        if (bearer != null && !bearer.isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + bearer);
        try {
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(bytes.length);
                try (java.io.OutputStream out = conn.getOutputStream()) { out.write(bytes); }
            }
            int status = conn.getResponseCode();
            if (status < 200 || status >= 300)
                throw new ServerHttpException(status);
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (out.size() + n > 1_000_000) throw new java.io.IOException("Réponse trop volumineuse.");
                    out.write(buf, 0, n);
                }
                return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally { conn.disconnect(); }
    }

    public static void recordFailure(Context context, Throwable error) {
        String detail = error.getMessage() == null ? "Échec réseau" : error.getMessage();
        prefs(context).edit().putString("last_error", detail.length() > 120 ? detail.substring(0, 120) : detail).apply();
    }
}
