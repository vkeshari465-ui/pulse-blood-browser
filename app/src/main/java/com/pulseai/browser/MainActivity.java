package com.pulseai.browser;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Message;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceResponse;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private static final String PRIVATE_PROFILE = "incognito";
    private static final int FILE_REQUEST = 1;

    private static final class Tab {
        WebView web;
        boolean incognito, home, desktop;
    }

    private final List<Tab> tabs = new ArrayList<>();
    private Tab current;
    private Store store;
    private LinearLayout root, findBar;
    private FrameLayout content;
    private EditText address, findField;
    private TextView tabCount;
    private ProgressBar progress;
    private View fullscreen;
    private WebChromeClient.CustomViewCallback fullscreenCallback;
    private ValueCallback<Uri[]> fileCallback;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new Store(this);
        deletePrivateProfile();
        CrawlIndex.open(getFilesDir());
        buildUi();

        List<Store.Page> saved = store.list("tabs");
        int selected = store.get("selected");
        for (Store.Page p : saved) newTab(p.url, false);
        if (selected >= 0 && selected < tabs.size()) show(tabs.get(selected));
        String incoming = intentUrl(getIntent());
        if (incoming != null || tabs.isEmpty()) newTab(incoming, false);
    }

    // ---------- Screen ----------

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView button(String label, String description, View.OnClickListener action) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTypeface(Typeface.MONOSPACE);
        b.setContentDescription(description);
        b.setTextSize(20);
        b.setTextColor(getColor(R.color.text));
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(dp(44));
        b.setMinHeight(dp(48));
        b.setFocusable(true);
        b.setOnClickListener(action);
        return b;
    }

    private EditText field(String hint, int action) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setTextSize(16);
        e.setTextColor(getColor(R.color.text));
        e.setHintTextColor(getColor(R.color.hint));
        e.setTypeface(Typeface.MONOSPACE);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        e.setImeOptions(action);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(getColor(R.color.field));
        shape.setCornerRadius(dp(22));
        e.setBackground(shape);
        e.setPadding(dp(16), dp(8), dp(16), dp(8));
        return e;
    }

    private void buildUi() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.bar));
        // Keep the bars clear of the status bar, navigation bar and keyboard (Android 15+).
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                                | WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            }
            v.setFitsSystemWindows(true);
            return insets;
        });

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(button("⌂", "Home", v -> loadHome(current)));

        address = field("Search or type web address", EditorInfo.IME_ACTION_GO);
        address.setSelectAllOnFocus(true);
        address.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO
                    && (event == null || event.getAction() != KeyEvent.ACTION_DOWN)) return false;
            String text = address.getText().toString().trim();
            if (!text.isEmpty()) {
                String target = Core.run(Core.RESOLVE, PulseSearch.PREFIX + "\n" + text.replace('\n', ' '));
                load(target != null ? target : PulseSearch.PREFIX + UrlUtil.encode(text));
            }
            return true;
        });
        bar.addView(address, new LinearLayout.LayoutParams(0, dp(44), 1));

        bar.addView(button("✦", "Deep search", v -> deepSearch()));
        tabCount = button("1", "Tabs", v -> showTabs());
        tabCount.setTextSize(15);
        bar.addView(tabCount);
        bar.addView(button("⋮", "Menu", this::showMenu));
        root.addView(bar);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setProgressTintList(ColorStateList.valueOf(getColor(R.color.accent)));
        root.addView(progress, new LinearLayout.LayoutParams(-1, dp(3)));

        findBar = new LinearLayout(this);
        findBar.setVisibility(View.GONE);
        findField = field("Find in page", EditorInfo.IME_ACTION_SEARCH);
        findField.setOnEditorActionListener((v, a, e) -> {
            current.web.findAllAsync(findField.getText().toString());
            return true;
        });
        findBar.addView(findField, new LinearLayout.LayoutParams(0, dp(44), 1));
        findBar.addView(button("↑", "Previous match", v -> current.web.findNext(false)));
        findBar.addView(button("↓", "Next match", v -> current.web.findNext(true)));
        findBar.addView(button("✕", "Close find", v -> closeFind()));
        root.addView(findBar);

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    // ---------- Tabs ----------

    private boolean privateSupported() {
        return WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private Tab createTab(boolean incognito) {
        Tab tab = new Tab();
        tab.incognito = incognito;
        tab.web = new WebView(this);
        // Must happen before the WebView is used for anything else.
        if (incognito) WebViewCompat.setProfile(tab.web, PRIVATE_PROFILE);

        WebSettings s = tab.web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportMultipleWindows(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(s, true);
        }
        tab.web.setWebViewClient(client(tab));
        tab.web.setWebChromeClient(chrome(tab));
        tab.web.setDownloadListener((url, agent, disposition, mime, length) ->
                confirmDownload(tab, url, agent, disposition, mime));
        return tab;
    }

    private Tab newTab(String url, boolean incognito) {
        Tab tab = createTab(incognito);
        tabs.add(tab);
        show(tab);
        if (url == null) loadHome(tab); else tab.web.loadUrl(url);
        return tab;
    }

    private void show(Tab tab) {
        if (findBar.getVisibility() == View.VISIBLE) closeFind();
        current = tab;
        content.removeAllViews();
        content.addView(tab.web);
        // Block screenshots and recent-apps previews of private pages.
        if (tab.incognito) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        address.clearFocus();
        address.setHint(tab.incognito ? "Incognito: search or type address"
                : "Search or type web address");
        progress.setVisibility(View.INVISIBLE);
        updateBar();
    }

    private void close(Tab tab) {
        int i = tabs.indexOf(tab);
        tabs.remove(i);
        content.removeView(tab.web);
        tab.web.destroy();
        if (tab.incognito && tabs.stream().noneMatch(t -> t.incognito)) clearPrivateData();
        if (tabs.isEmpty()) newTab(null, false);
        else if (tab == current) {
            String next = Core.run(Core.NEXT_TAB, i + "\n" + tabs.size());
            show(tabs.get(next == null ? 0 : Integer.parseInt(next)));
        }
        else updateBar();
    }

    private void updateBar() {
        tabCount.setText("[" + tabs.size() + "]");
        if (address.hasFocus()) return;
        String url = current.web.getUrl();
        String query = searchQuery(url);
        address.setText(current.home || url == null ? "" : query != null ? query : url);
    }

    private void showTabs() {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(list);
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("Tabs")
                .setView(scroll)
                .setPositiveButton("New tab", (d, w) -> newTab(null, false));
        if (privateSupported()) {
            builder.setNeutralButton("New incognito", (d, w) -> newTab(null, true));
        }
        AlertDialog dialog = builder.create();
        for (Tab tab : tabs) {
            LinearLayout row = new LinearLayout(this);
            String title = tab.home ? "New tab" : String.valueOf(tab.web.getTitle());
            TextView name = button((tab == current ? "• " : "") + (tab.incognito ? "🕶 " : "")
                    + title, title, v -> { show(tab); dialog.dismiss(); });
            name.setTextSize(16);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setGravity(Gravity.CENTER_VERTICAL);
            name.setPadding(dp(24), 0, 0, 0);
            row.addView(name, new LinearLayout.LayoutParams(0, dp(52), 1));
            row.addView(button("✕", "Close tab", v -> { close(tab); dialog.dismiss(); showTabs(); }));
            list.addView(row);
        }
        dialog.show();
    }

    private void deletePrivateProfile() {
        // Removes anything left behind if the app was killed with incognito tabs open.
        if (!privateSupported()) return;
        try {
            ProfileStore.getInstance().deleteProfile(PRIVATE_PROFILE);
        } catch (IllegalStateException inUse) {
            clearPrivateData();
        }
    }

    private void clearPrivateData() {
        Profile p = ProfileStore.getInstance().getProfile(PRIVATE_PROFILE);
        if (p == null) return;
        p.getCookieManager().removeAllCookies(null);
        p.getWebStorage().deleteAllData();
    }

    // ---------- Loading ----------

    private void load(String url) {
        address.clearFocus();
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(address.getWindowToken(), 0);
        current.web.loadUrl(url);
        current.web.requestFocus();
    }

    private void loadHome(Tab tab) {
        StringBuilder links = new StringBuilder();
        if (!tab.incognito) {
            for (Store.Page p : store.list("bookmarks")) {
                links.append("<a href=\"").append(UrlUtil.escapeHtml(p.url)).append("\">")
                        .append(UrlUtil.escapeHtml(p.title)).append("</a>");
            }
        }
        String html = "<!doctype html><meta name=viewport content='width=device-width'>"
                + "<style>:root{color-scheme:dark}body{font-family:monospace;text-align:center;"
                + "padding:12vh 20px;background:#0b0507;color:#3dff8b}h1{color:#ff2b33;font:bold 44px serif;letter-spacing:2px;text-shadow:0 0 18px #ff2b33}"
                + "a{display:block;padding:12px;color:#3dff8b}input{background:#2a0e14;color:#3dff8b;"
                + "border:1px solid #e0334c;font-family:monospace}</style>"
                + "<h1>PULSE AI</h1><p>" + (tab.incognito
                ? "Incognito: history is not saved. Websites and your network can still see you. "
                + "Downloaded files stay on the phone."
                : "Your own search engine.") + "</p><form action='https://pulse.invalid/search'>"
                + "<input name=q placeholder='Pulse Search' style='width:90%;padding:12px;border-radius:22px'>"
                + "</form>" + links;
        tab.home = true;
        tab.web.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
        if (tab == current) { address.clearFocus(); updateBar(); }
    }

    private String intentUrl(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) return null;
        String url = intent.getDataString();
        return UrlUtil.isWeb(url) ? url : null;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String url = intentUrl(intent);
        if (url != null) newTab(url, false);
    }

    private WebViewClient client(Tab tab) {
        return new WebViewClient() {
            private String retried;

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (!"pulse.invalid".equals(uri.getHost())) return null;
                String query = uri.getQueryParameter("q");
                String html = "";
                if (request.isForMainFrame() && query != null && !query.trim().isEmpty()) {
                    List<Store.Page> visited = new ArrayList<>();
                    if (!tab.incognito) {
                        visited.addAll(store.list("bookmarks"));
                        visited.addAll(store.list("history"));
                    }
                    html = PulseSearch.page(query.trim(), "1".equals(uri.getQueryParameter("deep")),
                            visited, tab.incognito);
                }
                return new WebResourceResponse("text/html", "utf-8",
                        new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (UrlUtil.isWeb(uri.toString())) return false;
                // tel:, mailto:, upi:, intent: and similar open in other apps, only on a tap.
                if (request.hasGesture() && "1".equals(Core.run(Core.EXTERNAL, uri.toString()))) {
                    openExternal(view, uri.toString());
                }
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap icon) {
                tab.home = !UrlUtil.isWeb(url);
                if (tab == current) updateBar();
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
                if (tab == current) updateBar();
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (!tab.incognito && UrlUtil.isWeb(url) && searchQuery(url) == null) {
                    store.add("history", new Store.Page(String.valueOf(view.getTitle()), url), 500);
                }
                if (tab == current) updateBar();
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                handler.cancel();
                toast("Blocked: this site's security certificate is not valid");
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                if (!tabs.contains(tab)) return true;
                String url = view.getUrl();
                boolean incognito = tab.incognito;
                // Heal: reopen a crashed page once.
                boolean again = UrlUtil.isWeb(url) && !url.equals(retried);
                close(tab);
                if (again) newTab(url, incognito);
                toast(again ? "Page crashed, reopened" : "The page crashed and was closed");
                return true;
            }
        };
    }

    private void openExternal(WebView view, String url) {
        try {
            Intent intent = url.startsWith("intent:")
                    ? Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                    : new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            String scheme = String.valueOf(intent.getScheme());
            if (scheme.equals("file") || scheme.equals("content")) return;
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            intent.setComponent(null);
            intent.setSelector(null);
            try {
                startActivity(intent);
            } catch (ActivityNotFoundException e) {
                String fallback = intent.getStringExtra("browser_fallback_url");
                if (UrlUtil.isWeb(fallback)) view.loadUrl(fallback);
                else toast("No app can open this link");
            }
        } catch (Exception e) {
            toast("Cannot open this link");
        }
    }

    private WebChromeClient chrome(Tab tab) {
        return new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int value) {
                if (tab != current) return;
                progress.setProgress(value);
                progress.setVisibility(value < 100 ? View.VISIBLE : View.INVISIBLE);
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean dialog, boolean gesture, Message msg) {
                if (!gesture) return false; // pop-up blocker
                Tab child = createTab(tab.incognito);
                tabs.add(child);
                show(child);
                ((WebView.WebViewTransport) msg.obj).setWebView(child.web);
                msg.sendToTarget();
                return true;
            }

            @Override
            public void onCloseWindow(WebView window) {
                if (tabs.contains(tab)) close(tab);
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                try {
                    startActivityForResult(params.createIntent(), FILE_REQUEST);
                } catch (ActivityNotFoundException e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (fullscreen != null) { callback.onCustomViewHidden(); return; }
                fullscreen = view;
                fullscreenCallback = callback;
                ((ViewGroup) getWindow().getDecorView()).addView(view,
                        new ViewGroup.LayoutParams(-1, -1));
                view.setBackgroundColor(0xFF000000);
                root.setVisibility(View.GONE);
            }

            @Override
            public void onHideCustomView() { exitFullscreen(); }
        };
    }

    private void exitFullscreen() {
        if (fullscreen == null) return;
        ((ViewGroup) getWindow().getDecorView()).removeView(fullscreen);
        fullscreen = null;
        root.setVisibility(View.VISIBLE);
        fullscreenCallback.onCustomViewHidden();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != FILE_REQUEST || fileCallback == null) return;
        fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
        fileCallback = null;
    }

    // ---------- Downloads ----------

    private void confirmDownload(Tab tab, String url, String agent, String disposition, String mime) {
        if (!UrlUtil.isWeb(url)) { toast("This kind of download is not supported yet"); return; }
        String name = URLUtil.guessFileName(url, disposition, mime);
        new AlertDialog.Builder(this)
                .setTitle("Download file?")
                .setMessage(name)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Download", (d, w) -> {
                    DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
                    CookieManager cookies = tab.incognito
                            ? ProfileStore.getInstance().getOrCreateProfile(PRIVATE_PROFILE).getCookieManager()
                            : CookieManager.getInstance();
                    String cookie = cookies.getCookie(url);
                    if (cookie != null) r.addRequestHeader("Cookie", cookie);
                    r.addRequestHeader("User-Agent", agent);
                    r.setNotificationVisibility(
                            DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    if (Build.VERSION.SDK_INT >= 29) {
                        r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
                    } else {
                        r.setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, name);
                    }
                    ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(r);
                    toast("Downloading " + name);
                })
                .show();
    }

    // ---------- Menu ----------

    private void showMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        List<String> items = new ArrayList<>();
        items.add("New tab");
        if (privateSupported()) items.add("New incognito tab");
        if (current.web.canGoForward()) items.add("Forward");
        items.add("Reload");
        if (!current.home) {
            items.add("Bookmark this page");
            items.add("Share");
            items.add("Find in page");
            items.add(current.desktop ? "Mobile site" : "Desktop site");
        }
        if (!current.home && !current.incognito) items.add("Index this site");
        items.add("My index");
        items.add("Bookmarks");
        items.add("History");
        items.add("Downloads");
        items.add("Clear browsing data");
        items.add("Blood Lab");
        items.add("Check for update");
        items.add("About Pulse AI");
        for (String item : items) menu.getMenu().add(item);
        menu.setOnMenuItemClickListener(item -> {
            onMenu(item.getTitle().toString());
            return true;
        });
        menu.show();
    }

    private void onMenu(String item) {
        WebView web = current.web;
        switch (item) {
            case "New tab": newTab(null, false); break;
            case "New incognito tab": newTab(null, true); break;
            case "Forward": web.goForward(); break;
            case "Reload": if (current.home) loadHome(current); else web.reload(); break;
            case "Bookmark this page":
                store.add("bookmarks",
                        new Store.Page(String.valueOf(web.getTitle()), web.getUrl()), 200);
                toast("Bookmarked");
                break;
            case "Share":
                startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, web.getUrl()), "Share link"));
                break;
            case "Find in page":
                findBar.setVisibility(View.VISIBLE);
                findField.requestFocus();
                break;
            case "Desktop site":
            case "Mobile site":
                toggleDesktop();
                break;
            case "Index this site": indexSite(web.getUrl()); break;
            case "My index":
                toast(CrawlIndex.size() + " pages in your index");
                break;
            case "Bookmarks": showPages("Bookmarks", "bookmarks"); break;
            case "History": showPages("History", "history"); break;
            case "Downloads":
                startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS));
                break;
            case "Clear browsing data": confirmClear(); break;
            case "Blood Lab": bloodLab(); break;
            case "Check for update": checkUpdate(); break;
            case "About Pulse AI": showAbout(); break;
            default: break;
        }
    }

    private static String searchQuery(String url) {
        if (url == null || !url.startsWith("https://pulse.invalid/search?")) return null;
        return Uri.parse(url).getQueryParameter("q");
    }

    private void deepSearch() {
        String text = address.getText().toString().trim();
        if (text.isEmpty() || UrlUtil.isWeb(text)) {
            address.requestFocus();
            toast("Type a question, then tap ✦");
            return;
        }
        load(PulseSearch.PREFIX + UrlUtil.encode(text) + "&deep=1");
    }

    private void toggleDesktop() {
        current.desktop = !current.desktop;
        WebSettings s = current.web.getSettings();
        s.setUserAgentString(current.desktop
                ? WebSettings.getDefaultUserAgent(this)
                .replaceFirst("\\(Linux; Android[^)]*\\)", "(X11; Linux x86_64)")
                .replace(" Mobile", "")
                : null);
        current.web.reload();
    }

    private void closeFind() {
        findBar.setVisibility(View.GONE);
        findField.setText("");
        current.web.clearMatches();
    }

    private void showPages(String title, String key) {
        List<Store.Page> pages = store.list(key);
        if (pages.isEmpty()) { toast("Nothing here yet"); return; }
        CharSequence[] labels = new CharSequence[pages.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = pages.get(i).title + "\n" + pages.get(i).url;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(title + " (hold to delete)")
                .setItems(labels, (d, i) -> load(pages.get(i).url))
                .create();
        dialog.show();
        dialog.getListView().setOnItemLongClickListener((list, view, i, id) -> {
            pages.remove(i);
            store.save(key, pages);
            dialog.dismiss();
            showPages(title, key);
            return true;
        });
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setTitle("Clear history, index, cookies and cache?")
                .setMessage("Bookmarks are kept. You will be signed out of websites.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear", (d, w) -> {
                    store.save("history", new ArrayList<>());
                    CrawlIndex.clear();
                    CookieManager.getInstance().removeAllCookies(null);
                    WebStorage.getInstance().deleteAllData();
                    for (Tab t : tabs) t.web.clearHistory();
                    current.web.clearCache(true);
                    toast("Cleared");
                })
                .show();
    }

    private void indexSite(String url) {
        if (url == null || !url.startsWith("https://") || searchQuery(url) != null) {
            toast("Open an https website first");
            return;
        }
        toast("Indexing up to 60 pages. Keep the app open.");
        new Thread(() -> {
            int read;
            try {
                read = CrawlIndex.crawl(url);
            } catch (Exception e) {
                read = -2;
            }
            String message = read == -1 ? "Already indexing a site"
                    : read < 0 ? "Could not index this site"
                    : read + " pages added. Index: " + CrawlIndex.size();
            runOnUiThread(() -> toast(message));
        }).start();
    }

    // ---------- About and updates ----------

    private long buildNumber() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode();
        } catch (PackageManager.NameNotFoundException e) {
            throw new AssertionError(e);
        }
    }

    /** Runs the Blood core on this phone and shows real numbers. */
    private void bloodLab() {
        String[][] checks = {
                {"Ranking", "" + Core.RANK, "cat\nw\tdog\tu1\tx\nw\tcat\tu2\tx", "w\tcat\tu2\tx\nw\tdog\tu1\tx\n"},
                {"Query repair", "" + Core.SIMPLIFY, "what is the blood", "blood"},
                {"Address bar", "" + Core.RESOLVE, "s?q=\nexample.com", "https://example.com"},
                {"Link safety", "" + Core.EXTERNAL, "file:///sdcard", "0"},
                {"Self-healing", "" + Core.HEALTH, "1000\n2\n0", "0\t301000"},
                {"Update check", "" + Core.UPDATE, "3\nbuild-4", "1"},
                {"Crawler rules", "" + Core.ROBOTS, "/private\nUser-agent: *\nDisallow: /private", "0"},
        };
        StringBuilder report = new StringBuilder();
        int passed = 0;
        for (String[] c : checks) {
            long start = System.nanoTime();
            boolean ok = c[3].equals(Core.run(Integer.parseInt(c[1]), c[2]));
            long micros = (System.nanoTime() - start) / 1000;
            if (ok) passed++;
            report.append(ok ? "PASS  " : "FAIL  ").append(c[0]).append("  ").append(micros).append(" µs\n");
        }
        long apk = new java.io.File(getApplicationInfo().sourceDir).length();
        report.append('\n').append(passed).append('/').append(checks.length).append(" checks passed")
                .append("\nApp size: ").append(apk / 1024).append(" KB")
                .append("\nPages in my index: ").append(CrawlIndex.size())
                .append("\n\nWhat Pulse uses:\nNetwork: pages and search\nFiles: history, bookmarks, "
                        + "index, downloads\nNot given: location, camera, microphone");
        new AlertDialog.Builder(this)
                .setTitle("BLOOD LAB")
                .setMessage(report)
                .setPositiveButton("Run again", (d, w) -> bloodLab())
                .setNegativeButton("Close", null)
                .show();
    }

    private void showAbout() {
        new AlertDialog.Builder(this)
                .setTitle("About Pulse AI")
                .setMessage("Build " + buildNumber()
                        + "\n\nBlood core: " + (Core.working() ? "working" : "not working")
                        + "\nBlood does: address bar, result ranking and pages, deep search, query repair, "
                        + "self-healing rules, link safety, tab choice, update check."
                        + "\nJava and Android WebView do: screen, web pages, network, storage."
                        + "\n\nMy index: " + CrawlIndex.size() + " pages crawled by Pulse (menu: Index this site). "
                        + "Pulse Search also collects from Marginalia (web), Wikipedia, Stack Overflow, "
                        + "Hacker News and your history. Each results page shows "
                        + "how many came from each.")
                .setPositiveButton("Check for update", (d, w) -> checkUpdate())
                .setNegativeButton("Close", null)
                .show();
    }

    private void checkUpdate() {
        toast("Checking for update...");
        new Thread(() -> {
            String tag = "";
            String apk = null;
            try {
                JSONObject release = new JSONObject(PulseSearch.get(
                        "https://api.github.com/repos/vkeshari465-ui/pulse-blood-browser/releases/latest",
                        null));
                tag = release.getString("tag_name");
                apk = release.getJSONArray("assets").getJSONObject(0).getString("browser_download_url");
            } catch (Exception e) {
                apk = null;
            }
            String found = tag;
            String link = apk;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (link == null) toast("Could not check. Try again later.");
                else if (!"1".equals(Core.run(Core.UPDATE, buildNumber() + "\n" + found))) toast("You have the latest version");
                else new AlertDialog.Builder(this)
                        .setTitle("Update available: " + found)
                        .setMessage("Download it, then open the file to install.")
                        .setPositiveButton("Download", (d, w) -> load(link))
                        .setNegativeButton("Later", null)
                        .show();
            });
        }).start();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    // ---------- Lifecycle ----------

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (fullscreen != null) exitFullscreen();
        else if (findBar.getVisibility() == View.VISIBLE) closeFind();
        else if (current.web.canGoBack()) current.web.goBack();
        else if (tabs.size() > 1) close(current);
        else super.onBackPressed();
    }

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        root.requestApplyInsets();
    }

    @Override
    protected void onPause() {
        super.onPause();
        List<Store.Page> open = new ArrayList<>();
        int selected = 0;
        for (Tab t : tabs) {
            String url = t.web.getUrl();
            if (t.incognito || t.home || !UrlUtil.isWeb(url)) continue;
            if (t == current) selected = open.size();
            open.add(new Store.Page(String.valueOf(t.web.getTitle()), url));
        }
        store.save("tabs", open);
        store.set("selected", selected);
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onDestroy() {
        for (Tab t : tabs) {
            content.removeView(t.web);
            t.web.destroy();
        }
        tabs.clear();
        super.onDestroy();
    }
}
