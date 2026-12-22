package zs.videosaver;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** HTTP helpers: GET with manual redirect following (incl. protocol switch). */
public final class HttpUtil {
    public static final String UA_MOBILE =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";
    public static final String UA_BOT = "TelegramBot (like TwitterBot)";

    // ================= UA pool (v3.3 anti-block gen 2) =================
    // Generic HTML scrapes rotate through a pool of realistic browser
    // identities so one frozen UA string never becomes a fingerprint. Delicate
    // endpoints (IG graphql, tt-web WAF, tikwm) keep their fixed identities —
    // only callers that explicitly ask for rotateUa() participate.

    private static final String[] UA_POOL = {
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
            "Mozilla/5.0 (Linux; Android 14; SM-S918B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/121.0.0.0 Mobile Safari/537.36",
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_3 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.3 Mobile/15E148 Safari/604.1",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/121.0.0.0 Safari/537.36"
    };
    private static final java.util.Map<String, Integer> UA_CURSOR = new java.util.HashMap<>();

    /**
     * Rotates the UA per host: every call to the same host advances the cursor,
     * so consecutive scrapes of one site look like different visitors.
     */
    public static synchronized String rotateUa(String hostKey) {
        Integer cur = UA_CURSOR.get(hostKey);
        int idx = cur == null ? 0 : (cur + 1) % UA_POOL.length;
        UA_CURSOR.put(hostKey, idx);
        return UA_POOL[idx];
    }

    /** Number of identities in the pool — the settings health card shows it. */
    public static int uaPoolSize() { return UA_POOL.length; }

    /** Result of a GET request: body bytes + final URL after redirects. */
    public static class FetchResult {
        public final byte[] body;
        public final String finalUrl;
        public FetchResult(byte[] body, String finalUrl) { this.body = body; this.finalUrl = finalUrl; }
        public String text() { return new String(body, java.nio.charset.StandardCharsets.UTF_8); }
    }

    private HttpUtil() {}

    // ================= session layer (v3.6 anti-block gen 3) =================
    // Per-host cookie jar: platforms that hand out a session cookie on the
    // first page keep receiving it on every later request — exactly like a
    // real browser, which is what passes many "are you a bot" gates. Cookies
    // never cross hosts, and the jar lives in memory only.
    private static final java.util.Map<String, java.util.Map<String, String>> SESSIONS =
            new java.util.HashMap<>();

    private static String hostKey(String urlStr) {
        try { return new URL(urlStr).getHost(); } catch (Exception e) { return ""; }
    }

    /** Merges every Set-Cookie header from a response into that host's jar. */
    public static void storeCookies(String urlStr, HttpURLConnection c) {
        try {
            String host = hostKey(urlStr);
            if (host.length() == 0) return;
            java.util.Map<String, String> jar = SESSIONS.get(host);
            if (jar == null) { jar = new java.util.HashMap<>(); SESSIONS.put(host, jar); }
            for (java.util.Map.Entry<String, java.util.List<String>> e
                    : c.getHeaderFields().entrySet()) {
                String name = e.getKey() == null ? "" : e.getKey();
                if (!"set-cookie".equalsIgnoreCase(name) || e.getValue() == null) continue;
                for (String raw : e.getValue()) {
                    if (raw == null) continue;
                    String pair = raw.split(";", 2)[0].trim();
                    int eq = pair.indexOf('=');
                    if (eq > 0) jar.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
                }
            }
        } catch (Exception ignored) {}
    }

    // ================= webview session bridge (v3.8) =================
    // The built-in browser keeps its own cookie store. When the user logs into
    // Instagram (or any platform) inside Boooo, those login cookies are now
    // merged into every extractor request for that host — private posts start
    // working with zero manual steps. Nothing is persisted anywhere new: the
    // cookies stay in the WebView's own store, exactly like a real browser.

    /** Flipped on by BrowserActivity — avoids waking the WebView provider from
     * a background thread when the browser was never opened. */
    public static volatile boolean webviewReady = false;

    /** The WebView's own cookie string for this URL, or null. */
    public static String webviewCookiesFor(String urlStr) {
        if (!webviewReady) return null;
        try {
            return android.webkit.CookieManager.getInstance().getCookie(urlStr);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void putPair(java.util.LinkedHashMap<String, String> into, String pair) {
        int eq = pair.indexOf('=');
        if (eq > 0 && eq < pair.length() - 1) {
            into.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
        }
    }

    private static String joinJar(java.util.Map<String, String> all) {
        StringBuilder b = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : all.entrySet()) {
            if (b.length() > 0) b.append("; ");
            b.append(e.getKey()).append('=').append(e.getValue());
        }
        return b.length() == 0 ? null : b.toString();
    }

    /**
     * Cookie header for this URL: per-host jar + WebView login cookies.
     * Login cookies win on conflicts — the session the user just created
     * inside the built-in browser is the freshest one.
     */
    public static String cookieHeader(String urlStr) {
        try {
            java.util.LinkedHashMap<String, String> all = new java.util.LinkedHashMap<>();
            java.util.Map<String, String> jar = SESSIONS.get(hostKey(urlStr));
            if (jar != null) all.putAll(jar);
            String wv = webviewCookiesFor(urlStr);
            if (wv != null) {
                for (String p : wv.split(";\\s*")) putPair(all, p);
            }
            return joinJar(all);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Adds WebView-only cookies to an explicit cookie header built by a
     * caller (challenge cookies, device ids). Existing pairs win — the
     * extractor's own session params are authoritative — the WebView only
     * contributes what is missing (sessionid, ds_user_id, …).
     */
    public static String mergeWebViewCookies(String urlStr, String existing) {
        String wv = webviewCookiesFor(urlStr);
        if (wv == null || wv.length() == 0) return existing;
        try {
            java.util.LinkedHashMap<String, String> have = new java.util.LinkedHashMap<>();
            if (existing != null) {
                for (String p : existing.split(";\\s*")) putPair(have, p);
            }
            StringBuilder b = new StringBuilder(existing == null ? "" : existing);
            for (String p : wv.split(";\\s*")) {
                int eq = p.indexOf('=');
                if (eq <= 0) continue;
                String name = p.substring(0, eq).trim();
                if (have.containsKey(name)) continue;
                if (b.length() > 0) b.append("; ");
                b.append(p.trim());
            }
            return b.length() == 0 ? existing : b.toString();
        } catch (Exception e) {
            return existing;
        }
    }

    public static HttpURLConnection open(String urlStr, String ua, int timeoutMs) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setInstanceFollowRedirects(false);
        if (ua != null) c.setRequestProperty("User-Agent", ua);
        c.setRequestProperty("Accept", "*/*");
        c.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
        String ck = cookieHeader(urlStr); // v3.6: session continuity per host
        if (ck != null) c.setRequestProperty("Cookie", ck);
        return c;
    }

    public static FetchResult get(String urlStr, String ua) throws Exception {
        String current = urlStr;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = open(current, ua, 15000);
            int code;
            try {
                code = c.getResponseCode();
            } catch (Exception e) {
                try { c.disconnect(); } catch (Exception ignored) {}
                throw new Exception("فشل الاتصال بالخادم");
            }
            storeCookies(current, c);
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new Exception("رد التوجيه بدون عنوان");
                current = new URL(new URL(current), loc).toString();
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new Exception("الخادم رد برمز HTTP " + code);
            }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            c.disconnect();
            return new FetchResult(bos.toByteArray(), current);
        }
        throw new Exception("عدد كبير من عمليات إعادة التوجيه");
    }

    public static String getString(String urlStr, String ua) throws Exception {
        return get(urlStr, ua).text();
    }

    // ================= relay layer (v3.0 anti-block) =================
    // Public relays swap the exit IP per request, so a hostile host can never
    // build a rate-limit profile on the device IP. They are opportunistic:
    // direct is always tried first (unless "quiet mode" is active), a relay
    // that fails cools down, and the last-good relay per host is remembered.

    public static volatile boolean relaysEnabled = true;
    public static volatile String lastRelayUsed = null;
    private static final String[] RELAYS = {
            "https://cors.eu.org/",                     // cors-anywhere style, forwards headers
            "https://test.cors.workers.dev/?",          // worker passthrough, forwards headers
            "https://api.allorigins.win/raw?url=",      // header-less, encoded url
            "https://api.codetabs.com/v1/proxy?quest=", // header-less, encoded url
            "https://r.jina.ai/"                        // reader; raw html via X-Return-Format
    };
    private static final java.util.Map<String, Long> RELAY_COOL = new java.util.HashMap<>();
    private static final java.util.Map<String, String> RELAY_LAST = new java.util.HashMap<>();
    private static int relayCursor = 0;

    /** GET with custom headers + manual redirects (public for Extractors). */
    public static FetchResult getWithHeaders(String urlStr, String ua,
                                             java.util.Map<String, String> headers) throws Exception {
        String current = urlStr;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = open(current, ua, 15000);
            if (headers != null) {
                for (java.util.Map.Entry<String, String> e : headers.entrySet()) {
                    c.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            int code;
            try { code = c.getResponseCode(); }
            catch (Exception e) {
                try { c.disconnect(); } catch (Exception ignored) {}
                throw new Exception("فشل الاتصال بالخادم");
            }
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new Exception("رد التوجيه بدون عنوان");
                current = new URL(new URL(current), loc).toString();
                continue;
            }
            if (code == 429) {
                String ra = c.getHeaderField("Retry-After");
                c.disconnect();
                throw new Exception("HTTP 429" + (ra != null ? " (بعد " + ra + " ثانية)" : ""));
            }
            if (code != 200) {
                c.disconnect();
                throw new Exception("HTTP " + code);
            }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            c.disconnect();
            return new FetchResult(bos.toByteArray(), current);
        }
        throw new Exception("عدد كبير من عمليات إعادة التوجيه");
    }

    /**
     * Blocking-proof GET: direct first; on failure the same request rotates
     * through the public relays. quietMode=true (403/429 storm) skips the
     * direct attempt entirely for a while.
     */
    public static FetchResult getRelayed(String urlStr, String ua,
                                         java.util.Map<String, String> headers, boolean quietMode) throws Exception {
        Exception directErr = null;
        if (!quietMode) {
            try {
                return getWithHeaders(urlStr, ua, headers);
            } catch (Exception e) {
                directErr = e;
                String m = e.getMessage() == null ? "" : e.getMessage();
                boolean blocked = m.contains("403") || m.contains("429")
                        || m.contains("فشل الاتصال") || m.startsWith("HTTP 5");
                if (!blocked) throw e; // not a block — relays will not help
            }
        }
        if (!relaysEnabled) {
            throw directErr != null ? directErr : new Exception("الاتصال مقطوع");
        }
        Exception last = directErr;
        String lastGood = RELAY_LAST.get(hostOf(urlStr));
        for (int k = 0; k < RELAYS.length; k++) {
            String relay = lastGood != null && k == 0 ? lastGood
                    : RELAYS[(relayCursor++ + (lastGood == null ? 0 : 1)) % RELAYS.length];
            Long until = RELAY_COOL.get(relay);
            if (until != null && until > System.currentTimeMillis()) continue;
            try {
                String ru = buildRelayUrl(relay, urlStr);
                java.util.Map<String, String> rh = new java.util.HashMap<>(headers == null
                        ? java.util.Collections.emptyMap() : headers);
                if (relay.startsWith("https://r.jina.ai")) rh.put("X-Return-Format", "html");
                FetchResult r = getWithHeaders(ru, ua, rh);
                RELAY_COOL.remove(relay);
                RELAY_LAST.put(hostOf(urlStr), relay);
                lastRelayUsed = relay;
                return r;
            } catch (Exception e) {
                RELAY_COOL.put(relay, System.currentTimeMillis() + 120_000);
                last = e;
            }
        }
        throw last != null ? last : new Exception("كل الطرق محجوبة مؤقتًا");
    }

    private static String buildRelayUrl(String relay, String target) throws Exception {
        if (relay.contains("allorigins") || relay.contains("codetabs")) {
            return relay + java.net.URLEncoder.encode(target, "UTF-8");
        }
        return relay + target;
    }

    private static String hostOf(String url) {
        try { return new URL(url).getHost(); } catch (Exception e) { return url; }
    }

    /** How many relays are currently cooling (for the sources-health card). */
    public static int coolingRelays() {
        int c = 0;
        long now = System.currentTimeMillis();
        synchronized (RELAY_COOL) {
            for (Long t : RELAY_COOL.values()) if (t > now) c++;
        }
        return c;
    }

    /** Result of a GET that also captured the cookies the server set. */
    public static class FetchResultEx {
        public final byte[] body;
        public final String finalUrl;
        public final String cookies; // "name=value; name2=value2"
        FetchResultEx(byte[] body, String finalUrl, String cookies) {
            this.body = body; this.finalUrl = finalUrl; this.cookies = cookies;
        }
        public String text() { return new String(body, java.nio.charset.StandardCharsets.UTF_8); }
    }

    /** GET with redirect following, merging every Set-Cookie pair along the way. */
    public static FetchResultEx getWithCookies(String urlStr, String ua) throws Exception {
        String current = urlStr;
        java.util.LinkedHashMap<String, String> jar = new java.util.LinkedHashMap<>();
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = open(current, ua, 15000);
            int code;
            try {
                code = c.getResponseCode();
            } catch (Exception e) {
                try { c.disconnect(); } catch (Exception ignored) {}
                throw new Exception("فشل الاتصال بالخادم");
            }
            // v3.7.1: read EVERY Set-Cookie header — getHeaderField(name)
            // always returns only the first one, dropping the rest of the jar
            for (java.util.Map.Entry<String, java.util.List<String>> e
                    : c.getHeaderFields().entrySet()) {
                if (!"set-cookie".equalsIgnoreCase(e.getKey()) || e.getValue() == null) continue;
                for (String raw : e.getValue()) {
                    if (raw == null) continue;
                    String pair = raw.split(";", 2)[0].trim();
                    int eq = pair.indexOf('=');
                    if (eq > 0 && eq < pair.length() - 1) {
                        jar.put(pair.substring(0, eq), pair.substring(eq + 1));
                    }
                }
            }
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new Exception("رد التوجيه بدون عنوان");
                current = new URL(new URL(current), loc).toString();
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new Exception("الخادم رد برمز HTTP " + code);
            }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            c.disconnect();
            StringBuilder cs = new StringBuilder();
            for (java.util.Map.Entry<String, String> e : jar.entrySet()) {
                if (cs.length() > 0) cs.append("; ");
                cs.append(e.getKey()).append('=').append(e.getValue());
            }
            return new FetchResultEx(bos.toByteArray(), current, cs.toString());
        }
        throw new Exception("عدد كبير من عمليات إعادة التوجيه");
    }

    /** POST a form body and return the response body (no redirect following). */
    public static String postForm(String urlStr, String ua, java.util.Map<String, String> headers,
                                  String formBody) throws Exception {
        HttpURLConnection c = open(urlStr, ua, 15000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        if (headers != null) {
            for (java.util.Map.Entry<String, String> e : headers.entrySet()) {
                c.setRequestProperty(e.getKey(), e.getValue());
            }
        }
        byte[] payload = formBody == null ? new byte[0]
                : formBody.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        try (java.io.OutputStream os = c.getOutputStream()) {
            os.write(payload);
        }
        int code;
        try {
            code = c.getResponseCode();
        } catch (Exception e) {
            c.disconnect();
            throw new Exception("فشل الاتصال بالخادم");
        }
        if (code != 200) {
            c.disconnect();
            throw new Exception("الخادم رد برمز HTTP " + code);
        }
        InputStream in = c.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        c.disconnect();
        return bos.toString("UTF-8");
    }
}
