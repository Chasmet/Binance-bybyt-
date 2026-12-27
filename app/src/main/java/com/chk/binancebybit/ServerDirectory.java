package com.chk.binancebybit;

/** Shipped in the signed APK. Changing origins requires a verified app update.
 * No mutable network manifest may redirect an owner or exchange credential. */
final class ServerDirectory {
    static final String PERSONAL = "https://chk-universal-1.taild9e4de.ts.net";
    static final String RENDER = "https://chk-binance-workspace-mcp.onrender.com";
    static final String CONTROL_PATH = "/chk-power/v1/render";
    private ServerDirectory() {}
    static String stableApk(String version) {
        if (version == null || !version.matches("[0-9]{1,6}(\\.[0-9]{1,6}){2}")) return "";
        return "https://github.com/Chasmet/Binance-bybyt-/releases/download/v" + version
                + "/CHK-Crypto-v" + version + "-stable.apk";
    }
    static boolean accepts(String version, String url) {
        String canonical = stableApk(version);
        return !canonical.isEmpty() && canonical.equals(url);
    }
}
