package com.pulseai.browser;

import android.text.Html;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The pages Pulse has crawled itself, stored on the phone. Blood picks links and searches. */
final class CrawlIndex {
    private static final int MAX_PAGES = 1500, PER_CRAWL = 60;
    private static final Pattern TITLE = Pattern.compile("(?is)<title[^>]*>(.*?)</title>");
    private static final Pattern HIDDEN =
            Pattern.compile("(?is)<(script|style|noscript|svg|nav|header|footer)\\b.*?</\\1>");
    private static final Map<String, String> PAGES = new LinkedHashMap<>();
    private static AtomicFile file;
    private static volatile boolean crawling;

    private CrawlIndex() {}

    static synchronized void open(File directory) {
        if (file != null) return;
        file = new AtomicFile(new File(directory, "index.tsv"));
        try {
            for (String line : new String(file.readFully(), StandardCharsets.UTF_8).split("\n")) {
                int tab = line.indexOf('\t');
                if (tab > 0) PAGES.put(line.substring(0, tab), line);
            }
        } catch (IOException empty) {
            // No index yet.
        }
    }

    static synchronized int size() { return PAGES.size(); }

    static synchronized void clear() {
        PAGES.clear();
        if (file != null) file.delete();
    }

    static synchronized void add(String url, String html) {
        Matcher m = TITLE.matcher(html);
        String title = m.find() ? clean(m.group(1), 200) : url;
        String text = clean(HIDDEN.matcher(html).replaceAll(" "), 2000);
        if (text.isEmpty()) return;
        PAGES.remove(url);
        PAGES.put(url, url + "\t" + title + "\t" + text);
        for (Iterator<String> it = PAGES.keySet().iterator(); PAGES.size() > MAX_PAGES; ) {
            it.next();
            it.remove();
        }
    }

    private static String clean(String html, int max) {
        String s = Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY).toString()
                .replaceAll("[\\s\uFFFC]+", " ").trim();
        return s.length() > max ? s.substring(0, max) : s;
    }

    static synchronized void save() {
        if (file == null) return;
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(String.join("\n", PAGES.values()).getBytes(StandardCharsets.UTF_8));
            file.finishWrite(out);
        } catch (IOException e) {
            if (out != null) file.failWrite(out);
        }
    }

    /** Result rows for the query, or an empty string. */
    static String find(String query) {
        String all;
        synchronized (CrawlIndex.class) {
            all = query + "\n" + String.join("\n", PAGES.values());
        }
        String found = Core.run(Core.FIND, all);
        return found == null ? "" : found;
    }

    /**
     * Reads up to 60 pages of one site, one per second, obeying robots.txt.
     * Returns the number read, or -1 if a crawl is already running. Background thread only.
     */
    static int crawl(String start) throws Exception {
        synchronized (CrawlIndex.class) {
            if (crawling) return -1;
            crawling = true;
        }
        try {
            URL first = new URL(start);
            String site = "https://" + first.getAuthority();
            String robots;
            try {
                robots = PulseSearch.get(site + "/robots.txt", null);
            } catch (IOException none) {
                if (!"HTTP 404".equals(none.getMessage())) throw none;
                robots = "";
            }
            ArrayDeque<String> queue = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            queue.add(start);
            seen.add(start);
            int read = 0;
            for (int tried = 0; !queue.isEmpty() && tried < PER_CRAWL; tried++) {
                String url = queue.poll();
                if (!"1".equals(Core.run(Core.ROBOTS, new URL(url).getFile() + "\n" + robots))) continue;
                try {
                    String html = PulseSearch.get(url, null);
                    add(url, html);
                    read++;
                    String links = Core.run(Core.LINKS, site + "\n" + url + "\n" + html);
                    if (links != null) {
                        for (String next : links.split("\n")) {
                            if (!next.isEmpty() && seen.add(next)) queue.add(next);
                        }
                    }
                } catch (IOException skipped) {
                    // A broken page does not stop the crawl.
                }
                Thread.sleep(1000);
            }
            save();
            return read;
        } finally {
            crawling = false;
        }
    }
}
