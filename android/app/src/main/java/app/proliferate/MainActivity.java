// Proliferate for Android. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package app.proliferate;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.json.JSONObject;

/**
 * The one window (docs/ANDROID-PLAN.md 3.2-3.4, 3.10): a native "getting ready" screen while Engine unpacks and starts,
 * then a WebView with the bundled web app from the in-process server. Links to other sites open in the browser; the
 * file picker, the share sheet (in and out), Back and the app going to the background are handled here.
 */
public class MainActivity extends Activity implements Engine.Listener {
    private static final int PICK_FILE = 41;
    /** The most text a shared / opened deck file may have (a 100-card list is ~3 KB). */
    private static final int MAX_IMPORT = 1 << 20;

    private Engine engine;
    private WebView web;
    private FrameLayout root;
    private TextView status;
    private ProgressBar bar;
    private ValueCallback<Uri[]> pickCallback;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Object backCallback;
    private boolean pageLoaded;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(6, 8, 15));
        // R22 coordinator (from r22-mobileux U1): Android 15+ draws the app edge to edge (targetSdk 36): keep the page clear
        // of the status bar, the gesture bar, a camera cutout and the keyboard (adjustResize no longer resizes such a window)
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = insets.getInsets(android.view.WindowInsets.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
                return android.view.WindowInsets.CONSUMED;   // the WebView then reports 0 safe-area insets: no double padding
            });
        }
        setContentView(root);
        showSplash();
        engine = Engine.get(this);
        engine.setExitHook(code -> finishAndRemoveTask());
        engine.addListener(this);
        engine.start();
        registerBack();
        handleIntent(getIntent());
    }

    // ------------------------------------------------------------------ start-up screen

    private void showSplash() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextColor(Color.rgb(232, 196, 106));
        title.setTextSize(28);
        title.setGravity(Gravity.CENTER);
        status = new TextView(this);
        status.setText(R.string.loading);
        status.setTextColor(Color.rgb(221, 227, 240));
        status.setTextSize(15);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, pad / 2, 0, pad / 2);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setIndeterminate(true);
        box.addView(title);
        box.addView(status);
        box.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    @Override
    public void onEngineState(Engine.State state, String detail) {
        if (isFinishing() || isDestroyed()) return;
        switch (state) {
            case STARTING -> { /* splash as is */ }
            case UNPACKING -> {
                status.setText(getString(R.string.unpacking));
                try {
                    bar.setIndeterminate(false);
                    bar.setProgress(Integer.parseInt(detail));
                } catch (NumberFormatException ignored) { /* keep */ }
            }
            case READY -> { if (web == null) openWeb(); }
            case FAILED -> {
                bar.setVisibility(View.GONE);
                status.setText(getString(R.string.start_failed, detail));
            }
        }
    }

    // ------------------------------------------------------------------ the web app

    @SuppressLint({ "SetJavaScriptEnabled", "AddJavascriptInterface" })
    private void openWeb() {
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        // the launch secret (AndroidHttpFront refuses /api/ without it); cookies are per host, not per port
        cm.setCookie("http://127.0.0.1:" + engine.port(), "pl_key=" + engine.secret + "; Path=/; SameSite=Strict");
        cm.flush();
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        web = new WebView(this);
        web.setBackgroundColor(Color.rgb(6, 8, 15));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);   // the table's sounds follow the player's own settings
        s.setSupportMultipleWindows(true);              // target=_blank / window.open -> onCreateWindow -> the browser
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(100);                             // the web app scales itself; the system font size would break it
        s.setUserAgentString(s.getUserAgentString() + " Proliferate-Android/" + BuildConfig.VERSION_NAME);
        web.addJavascriptInterface(new HostBridge(), "ProliferateHost");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (isReport(request.getUrl())) {   // R24 final: a report link without a new window: the report view too
                    openReport(request.getUrl().toString());
                    return true;
                }
                return openOutside(request.getUrl());
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                if (immersive) {   // R28: a reload / another page never stays fullscreen (the table turns it on again)
                    immersive = false;
                    applyImmersive();
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                pageLoaded = true;
                deliverPendingImport();
                deliverPendingJoin();   // R22 p2p
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean dialog, boolean userGesture, Message resultMsg) {
                // a link with target=_blank or window.open: catch the URL with a throw-away WebView, open it in the browser;
                // R24 final: the app's own pages ("Full report" of a Test vs AI run, /results/...) open INSIDE the app (the
                // phone's browser has no pl_key cookie for the app's server and showed an error page)
                WebView probe = new WebView(MainActivity.this);
                probe.setWebViewClient(new WebViewClient() {
                    private boolean routed;

                    private void route(WebView v, Uri u) {
                        if (routed) return;
                        routed = true;
                        v.stopLoading();
                        if (isLocal(u)) openReport(u.toString());
                        else browse(u);
                        main.post(v::destroy);
                    }

                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                        route(v, r.getUrl());
                        return true;
                    }

                    @Override
                    public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) {
                        // some WebView versions load a new window's first URL without asking shouldOverrideUrlLoading
                        if (url != null && !url.equals("about:blank")) route(v, Uri.parse(url));
                    }
                });
                WebView.WebViewTransport t = (WebView.WebViewTransport) resultMsg.obj;
                t.setWebView(probe);
                resultMsg.sendToTarget();
                return true;
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (pickCallback != null) pickCallback.onReceiveValue(null);
                pickCallback = callback;
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");   // .txt / .dck / .dec: phones label deck files differently
                i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] { "text/*", "application/octet-stream" });
                try {
                    startActivityForResult(i, PICK_FILE);
                } catch (ActivityNotFoundException e) {
                    pickCallback = null;
                    callback.onReceiveValue(null);
                    return false;
                }
                return true;
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                if (BuildConfig.DEBUG) Log.d(Engine.TAG, "web: " + m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
                return true;
            }
        });
        root.removeAllViews();
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        web.loadUrl(engine.appUrl());
    }

    /** True = the URL is not the app's own page: open it in the browser instead. */
    private boolean openOutside(Uri u) {
        if (isLocal(u)) return false;
        browse(u);
        return true;
    }

    /** The app's own server (same origin as the page: the pl_key cookie applies). */
    private boolean isLocal(Uri u) {
        String host = u.getHost();
        return ("http".equals(u.getScheme()) || "https".equals(u.getScheme()))
                && ("127.0.0.1".equals(host) || "localhost".equals(host)) && u.getPort() == engine.port();
    }

    /** R24 final: a Test vs AI result file (TesterServer /results/...), e.g. "Full report". */
    private boolean isReport(Uri u) {
        return isLocal(u) && u.getPath() != null && u.getPath().startsWith("/results/");
    }

    // ------------------------------------------------------------------ R24 final: report view

    private LinearLayout reportBox;
    private WebView report;

    /**
     * Shows one of the app's own pages (a Test vs AI report) in a second WebView over the app, with a "Back to
     * Proliferate" bar; Android Back goes back inside it, then closes it. The app's page underneath stays as it was (its
     * screen, a running game). Same cookie jar as the app (pl_key). Links to other sites go to the browser.
     */
    private void openReport(String url) {
        if (isFinishing() || isDestroyed()) return;
        if (report != null) {
            report.loadUrl(url);
            return;
        }
        float dp = getResources().getDisplayMetrics().density;
        reportBox = new LinearLayout(this);
        reportBox.setOrientation(LinearLayout.VERTICAL);
        reportBox.setBackgroundColor(Color.rgb(6, 8, 15));
        reportBox.setClickable(true);   // touches never reach the app underneath
        TextView back = new TextView(this);
        back.setText("\u2039  Back to Proliferate");
        back.setTextColor(Color.rgb(232, 196, 106));
        back.setTextSize(16);
        back.setGravity(Gravity.CENTER_VERTICAL);
        back.setMinHeight((int) (48 * dp));
        back.setPadding((int) (16 * dp), 0, (int) (16 * dp), 0);
        back.setContentDescription("Back to Proliferate");
        back.setOnClickListener(v -> closeReport());
        report = new WebView(this);
        report.setBackgroundColor(Color.WHITE);
        WebSettings s = report.getSettings();
        s.setJavaScriptEnabled(false);   // the report is a plain page
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setBuiltInZoomControls(true);  // pinch to zoom the wide tables
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        report.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return openOutside(request.getUrl());
            }
        });
        reportBox.addView(back, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        reportBox.addView(report, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(reportBox, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        report.loadUrl(url);
    }

    private void closeReport() {
        if (report == null) return;
        root.removeView(reportBox);
        report.destroy();
        report = null;
        reportBox = null;
        if (web != null) web.requestFocus();
    }

    private void browse(Uri u) {
        String scheme = u.getScheme() == null ? "" : u.getScheme();
        if (!scheme.equals("http") && !scheme.equals("https") && !scheme.equals("mailto")) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException e) {
            Log.w(Engine.TAG, "no app opens " + u);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_FILE) return;
        ValueCallback<Uri[]> cb = pickCallback;
        pickCallback = null;
        if (cb == null) return;
        Uri u = resultCode == RESULT_OK && data != null ? data.getData() : null;
        cb.onReceiveValue(u == null ? null : new Uri[] { u });
    }

    /** The page's window.ProliferateHost: only share-out and open-a-link (nothing that reads files). */
    private final class HostBridge {
        @JavascriptInterface
        public void share(String name, String text) {
            if (text == null) return;
            main.post(() -> {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_SUBJECT, name == null ? "Deck" : name);
                send.putExtra(Intent.EXTRA_TEXT, text);
                try {
                    startActivity(Intent.createChooser(send, name == null ? "Share deck" : name));
                } catch (ActivityNotFoundException ignored) { /* nothing to share with */ }
            });
        }

        @JavascriptInterface
        public void openUrl(String url) {
            if (url == null) return;
            main.post(() -> browse(Uri.parse(url)));
        }

        @JavascriptInterface
        public String platform() {
            return "android";
        }

        /** R28 phone table: the game table hides the status and navigation bars while it is open (a swipe shows them). */
        @JavascriptInterface
        public void setImmersive(boolean on) {
            main.post(() -> {
                immersive = on;
                applyImmersive();
            });
        }
    }

    // ------------------------------------------------------------------ R28: sticky immersive during a game

    /** True while the page's game table is open (HostBridge.setImmersive); a new page load turns it off. */
    private boolean immersive;

    /**
     * Sticky immersive: the status and navigation bars hide; a swipe from an edge shows them for a moment, over the page.
     * Display cutouts stay respected: on Android 15+ the root keeps its cutout padding (onCreate's insets listener: the
     * hidden bars report 0, the cutout does not), and on older versions the default cutout mode keeps the page out of a
     * cutout on the short edges.
     */
    @SuppressWarnings("deprecation")
    private void applyImmersive() {
        android.view.Window w = getWindow();
        if (w == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController c = w.getInsetsController();
            if (c == null) return;
            if (immersive) {
                c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                c.hide(android.view.WindowInsets.Type.systemBars());
            } else {
                c.show(android.view.WindowInsets.Type.systemBars());
            }
        } else {
            w.getDecorView().setSystemUiVisibility(immersive
                    ? View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    : 0);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && immersive) applyImmersive();   // back from a dialog / the share sheet: hide the bars again
    }

    // ------------------------------------------------------------------ share sheet / open with (deck lists in)

    private String pendingText, pendingName;

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent i) {
        if (i == null) return;
        String action = i.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            CharSequence text = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
            Uri stream = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (text != null) importText(text.toString(), i.getStringExtra(Intent.EXTRA_SUBJECT));
            else if (stream != null) readAndImport(stream);
        } else if (Intent.ACTION_VIEW.equals(action) && i.getData() != null) {
            String invite = inviteOf(i.getData());   // R22 p2p: a friend's invite link / "Open in the Proliferate app"
            if (invite != null) openJoin(invite);
            else if (!"http".equals(i.getData().getScheme()) && !"proliferate".equals(i.getData().getScheme())) readAndImport(i.getData());
        }
    }

    // ------------------------------------------------------------------ R22 p2p: invite links open Join

    private String pendingJoin;

    /**
     * "address:port/CODE" from http://address:port/r/CODE (the host's QR code / shared link) or
     * proliferate://join/address:port/CODE (join.html's "Open in the Proliferate app"); null = not an invite.
     */
    static String inviteOf(Uri u) {
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(java.util.Locale.ROOT);
        String host, code;
        if (scheme.equals("http") || scheme.equals("https")) {
            java.util.List<String> seg = u.getPathSegments();
            if (seg.size() != 2 || !"r".equals(seg.get(0))) return null;
            host = u.getHost() == null ? "" : u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "");
            code = seg.get(1);
        } else if (scheme.equals("proliferate") && "join".equals(u.getHost())) {
            java.util.List<String> seg = u.getPathSegments();
            if (seg.size() != 2) return null;
            host = seg.get(0);
            code = seg.get(1);
        } else {
            return null;
        }
        code = code.toUpperCase(java.util.Locale.ROOT);
        if (!host.matches("[A-Za-z0-9.\\-]{1,253}(:\\d{1,5})?") ||!code.matches("[A-HJ-NP-Z2-9]{6}")) return null;
        return host + "/" + code;
    }

    private void openJoin(String invite) {
        pendingJoin = invite;
        deliverPendingJoin();
    }

    /** Play with friends > Join with the invite filled in (views/online.js reads #/online?join=...). */
    private void deliverPendingJoin() {
        if (pendingJoin == null || web == null || !pageLoaded) return;
        String inv = pendingJoin;
        pendingJoin = null;
        // 2026-12-17: the public build has no Join screen (online play off): Play with friends shows "Coming soon"
        if (!BuildConfig.ONLINE) { web.evaluateJavascript("location.hash='#/online'", null); return; }
        web.evaluateJavascript("location.hash='#/online?join='+encodeURIComponent(" + JSONObject.quote(inv) + ")", null);
    }

    private void readAndImport(Uri u) {
        new Thread(() -> {
            try (InputStream in = getContentResolver().openInputStream(u)) {
                if (in == null) return;
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int k; (k = in.read(buf)) > 0; ) {
                    o.write(buf, 0, k);
                    if (o.size() > MAX_IMPORT) return;   // not a deck list
                }
                String name = u.getLastPathSegment();
                if (name != null && name.contains("/")) name = name.substring(name.lastIndexOf('/') + 1);
                String n = name;
                String text = o.toString(StandardCharsets.UTF_8.name());
                main.post(() -> importText(text, n));
            } catch (Exception e) {
                Log.w(Engine.TAG, "could not read " + u, e);
            }
        }, "import-read").start();
    }

    private void importText(String text, String name) {
        if (text.length() > MAX_IMPORT) return;
        pendingText = text;
        pendingName = name;
        deliverPendingImport();
    }

    /** Hands the text to the web app (window.proliferateImportText, common/mobile.js) once it is there. */
    private void deliverPendingImport() {
        if (pendingText == null || web == null || !pageLoaded) return;
        String js = "(function(){if(typeof window.proliferateImportText!=='function')return false;window.proliferateImportText("
                + JSONObject.quote(pendingText) + "," + (pendingName == null ? "null" : JSONObject.quote(pendingName)) + ");return true;})()";
        web.evaluateJavascript(js, r -> {
            if ("true".equals(r)) {
                pendingText = null;
                pendingName = null;
            } else {
                main.postDelayed(this::deliverPendingImport, 500);   // the web app is still starting
            }
        });
    }

    // ------------------------------------------------------------------ Back, background

    private void registerBack() {
        if (Build.VERSION.SDK_INT >= 33) {
            android.window.OnBackInvokedCallback cb = this::onBack;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
            backCallback = cb;
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {   // Android 12 and older (13+ use the callback above)
        onBack();
    }

    /** Back: the web app first (close a dialog, go up one screen: window.proliferateBack), else the app goes to the background. */
    private void onBack() {
        if (report != null) {   // R24 final: the report view first
            if (report.canGoBack()) report.goBack();
            else closeReport();
            return;
        }
        if (web == null) {
            moveTaskToBack(true);
            return;
        }
        web.evaluateJavascript("(function(){try{return !!(window.proliferateBack&&window.proliferateBack());}catch(e){return false;}})()", r -> {
            if ("true".equals(r)) return;
            if (web.canGoBack()) web.goBack();
            else moveTaskToBack(true);
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        // the page sees visibilityState "hidden": the table pauses a game against the AI (R19 GamePause, plan 3.10)
        if (web != null) web.onPause();
        if (report != null) report.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
        if (report != null) report.onResume();
    }

    @Override
    protected void onDestroy() {
        engine.removeListener(this);
        engine.setExitHook(null);
        if (Build.VERSION.SDK_INT >= 33 && backCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((android.window.OnBackInvokedCallback) backCallback);
        }
        closeReport();
        if (web != null) {
            root.removeView(web);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
