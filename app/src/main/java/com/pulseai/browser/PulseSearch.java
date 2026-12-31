package com.pulseai.browser;

import android.text.Html;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Pulse Search: asks several open indexes plus the pages you visited, then lets the Blood core
 * rank them. Heals itself by retrying, resting broken sources and falling back to saved results.
 * Call from a background thread only.
 */
final class PulseSearch {
    static final String PREFIX = "https://pulse.invalid/search?q=";

    private interface Source {
        List<String> find(String query) throws Exception;
    }

    private static final ExecutorService POOL = Executors.newCachedThreadPool();
    private static final Map<String, Integer> FAILURES = new ConcurrentHashMap<>();
    private static final Map<String, Long> RESTING = new ConcurrentHashMap<>();
    private static final Map<String, List<String>> CACHE = new LinkedHashMap<String, List<String>>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, List<String>> e) {
            return size() > 30;
        }
    };
    private static final Pattern HIDDEN =
            Pattern.compile("(?is)<(script|style|noscript|svg|nav|header|footer)\\b.*?</\\1>");

    private PulseSearch() {}

    /** Builds the whole results page. */
    static String page(String query, boolean deep, List<Store.Page> history, boolean incognito) {
        List<String> notes = new ArrayList<>();
        List<String> results = search(query, history, incognito, notes);
        if (results.isEmpty()) {
            String shorter = Core.run(Core.SIMPLIFY, query);
            if (shorter != null && !shorter.isEmpty() && !shorter.equalsIgnoreCase(query)) {
                notes.add("Nothing found, so also tried: " + shorter);
                results = search(shorter, history, incognito, notes);
            }
        }
        StringBuilder html = new StringBuilder("<!doctype html><meta charset=utf-8>"
                + "<meta name=viewport content='width=device-width'><title>")
                .append(esc(query)).append(" - Pulse Search</title><style>:root{color-scheme:dark}"
                + "body{font-family:monospace;margin:16px;overflow-wrap:anywhere;background:#0b0507;color:#b9ffd3}"
                + "a{text-decoration:none;color:#3dff8b}h3{margin:20px 0 4px;color:#e0334c}"
                + "small{color:#8f6a72}p{margin:4px 0}hr{border-color:#e0334c}</style>")
                .append("<b>Pulse Search</b> · <a href='").append(link(query, !deep)).append("'>")
                .append(deep ? "Normal search" : "✦ Deep search").append("</a>");
        html.append("<p><small>").append(esc(report(results))).append("</small></p>");
        for (String n : notes) html.append("<p><small>").append(esc(n)).append("</small></p>");
        if (deep) appendAnswers(html, query, results);
        if (results.isEmpty()) html.append("<p>No results. Check the internet and reload.</p>");
        for (String line : results) {
            String[] p = line.split("\t", -1);
            html.append("<h3><a href='").append(esc(p[2])).append("'>").append(esc(p[1]))
                    .append("</a></h3><small>").append(esc(p[0])).append(" · ").append(esc(p[2]))
                    .append("</small><p>").append(esc(p[3])).append("</p>");
        }
        return html.toString();
    }

    /** Says where the results came from and whether Blood ranked them. */
    private static String report(List<String> results) {
        Map<String, Integer> count = new LinkedHashMap<>();
        for (String name : new String[]{"web", "wikipedia", "stackoverflow", "hackernews", "history"}) {
            count.put(name, 0);
        }
        for (String line : results) count.merge(line.substring(0, line.indexOf('\t')), 1, Integer::sum);
        StringBuilder out = new StringBuilder("Sources:");
        for (Map.Entry<String, Integer> e : count.entrySet()) {
            out.append(' ').append(e.getKey()).append(' ').append(e.getValue()).append(" ·");
        }
        return out.append(Core.working() ? " Blood core: working" : " Blood core: not working").toString();
    }

    private static String link(String query, boolean deep) {
        return PREFIX + UrlUtil.encode(query) + (deep ? "&amp;deep=1" : "");
    }

    private static String esc(String s) {
        return UrlUtil.escapeHtml(s).replace("'", "&#39;");
    }

    private static List<String> search(String query, List<Store.Page> history, boolean incognito,
                                       List<String> notes) {
        Map<String, Source> sources = new LinkedHashMap<>();
        sources.put("web", PulseSearch::marginalia);
        sources.put("wikipedia", q -> wikipedia(q, q.matches(".*[\\u0900-\\u097F].*") ? "hi" : "en"));
        sources.put("stackoverflow", PulseSearch::stackOverflow);
        sources.put("hackernews", PulseSearch::hackerNews);

        Map<String, Future<List<String>>> running = new LinkedHashMap<>();
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Source> s : sources.entrySet()) {
            if (RESTING.getOrDefault(s.getKey(), 0L) > now) {
                notes.add(s.getKey() + " is resting after repeated errors");
                continue;
            }
            running.put(s.getKey(), POOL.submit(() -> {
                try {
                    return s.getValue().find(query);
                } catch (Exception first) {
                    return s.getValue().find(query); // one retry
                }
            }));
        }
        List<String> lines = new ArrayList<>();
        long deadline = now + 12000;
        for (Map.Entry<String, Future<List<String>>> r : running.entrySet()) {
            try {
                lines.addAll(r.getValue().get(
                        Math.max(1, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS));
                FAILURES.remove(r.getKey());
            } catch (Exception e) {
                r.getValue().cancel(true);
                notes.add(r.getKey() + " did not answer");
                if (FAILURES.merge(r.getKey(), 1, Integer::sum) >= 3) {
                    RESTING.put(r.getKey(), System.currentTimeMillis() + 300000);
                    FAILURES.remove(r.getKey());
                }
            }
        }
        String wanted = query.toLowerCase();
        for (Store.Page p : history) {
            if ((p.title + " " + p.url).toLowerCase().contains(wanted)) {
                lines.add(line("history", p.title, p.url, "From your history or bookmarks"));
            }
        }
        synchronized (CACHE) {
            if (lines.isEmpty() && CACHE.containsKey(query)) {
                notes.add("Showing saved results");
                return CACHE.get(query);
            }
        }
        String ranked = Core.run(Core.RANK, query + "\n" + String.join("\n", lines));
        if (ranked == null) {
            notes.add("Blood ranking is unavailable; results are unsorted");
        } else {
            lines = new ArrayList<>();
            for (String l : ranked.split("\n")) if (!l.isEmpty()) lines.add(l);
        }
        if (!incognito && !lines.isEmpty()) synchronized (CACHE) { CACHE.put(query, lines); }
        return lines;
    }

    private static String line(String source, String title, String url, String snippet) {
        return source + "\t" + clean(title) + "\t" + clean(url) + "\t" + clean(snippet);
    }

    private static String clean(String s) {
        String t = s.replaceAll("[\\t\\r\\n]+", " ").trim();
        return t.length() > 300 ? t.substring(0, 300) : t;
    }

    private static String plain(String html) {
        return Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY).toString();
    }

    static String get(String url, String apiKey) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(5000);
        c.setRequestProperty("User-Agent",
                "PulseAI/2.0 (https://github.com/vkeshari465-ui/pulse-blood-browser)");
        if (apiKey != null) c.setRequestProperty("API-Key", apiKey);
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int n; out.size() < 400000 && (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }

    private static List<String> marginalia(String q) throws Exception {
        JSONArray a = new JSONObject(get("https://api2.marginalia-search.com/search?count=15&query="
                + UrlUtil.encode(q), "public")).getJSONArray("results");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            out.add(line("web", o.optString("title"), o.getString("url"), o.optString("description")));
        }
        return out;
    }

    private static List<String> wikipedia(String q, String lang) throws Exception {
        String base = "https://" + lang + ".wikipedia.org";
        JSONArray a = new JSONObject(get(base + "/w/api.php?action=query&list=search&format=json"
                + "&srlimit=8&srsearch=" + UrlUtil.encode(q), null))
                .getJSONObject("query").getJSONArray("search");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            String title = o.getString("title");
            out.add(line("wikipedia", title, base + "/wiki/" + UrlUtil.encode(title.replace(' ', '_')),
                    plain(o.optString("snippet"))));
        }
        return out;
    }

    private static List<String> stackOverflow(String q) throws Exception {
        JSONArray a = new JSONObject(get("https://api.stackexchange.com/2.3/search/advanced?order=desc"
                + "&sort=relevance&site=stackoverflow&pagesize=5&q=" + UrlUtil.encode(q), null))
                .getJSONArray("items");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            out.add(line("stackoverflow", plain(o.getString("title")), o.getString("link"),
                    "Programming question, " + o.optInt("answer_count") + " answers"));
        }
        return out;
    }

    private static List<String> hackerNews(String q) throws Exception {
        JSONArray a = new JSONObject(get("https://hn.algolia.com/api/v1/search?tags=story&hitsPerPage=5"
                + "&query=" + UrlUtil.encode(q), null)).getJSONArray("hits");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            String url = o.optString("url");
            if (UrlUtil.isWeb(url)) {
                out.add(line("hackernews", o.optString("title"), url, o.optInt("points") + " points"));
            }
        }
        return out;
    }

    /** Deep search: reads the top pages and quotes the sentences that match best. */
    private static void appendAnswers(StringBuilder html, String query, List<String> results) {
        List<String[]> tops = new ArrayList<>();
        for (String l : results) {
            String[] p = l.split("\t", -1);
            if (!p[0].equals("history") && p[2].startsWith("https://")) tops.add(p);
            if (tops.size() == 5) break;
        }
        List<Future<String>> reading = new ArrayList<>();
        for (String[] p : tops) {
            reading.add(POOL.submit(() -> {
                String text = plain(HIDDEN.matcher(get(p[2], null)).replaceAll(" "));
                return Core.run(Core.PASSAGES,
                        query + "\n" + text.replaceAll("\\s+", " ").replaceAll("(?<=[.!?।]) ", "\n"));
            }));
        }
        html.append("<h3>✦ From the top pages</h3>");
        long deadline = System.currentTimeMillis() + 15000;
        for (int i = 0; i < reading.size(); i++) {
            try {
                String found = reading.get(i).get(
                        Math.max(1, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
                if (found == null || found.isEmpty()) continue;
                html.append("<p>").append(esc(found.trim())).append("<br><small><a href='")
                        .append(esc(tops.get(i)[2])).append("'>").append(esc(tops.get(i)[1]))
                        .append("</a></small></p>");
            } catch (Exception skipped) {
                reading.get(i).cancel(true);
            }
        }
        html.append("<hr>");
    }
}
