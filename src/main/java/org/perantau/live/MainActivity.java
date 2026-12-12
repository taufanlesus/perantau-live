package org.perantau.live;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.View;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final String HOME_URL = "https://live.perantau.org";
    private static final int REQ_PERM = 1;
    private static final int REQ_FILE = 2;
    private static final String CHANNEL_ID = "perantau_live";

    private WebView web;
    private ProgressBar bar;
    private FrameLayout root;
    private boolean loaded = false;
    private String startUrl = HOME_URL;

    private PermissionRequest pendingReq;
    private String geoOrigin;
    private GeolocationPermissions.Callback geoCb;
    private ValueCallback<Uri[]> fileCb;
    private View fullView;
    private WebChromeClient.CustomViewCallback fullCb;

    private TextToSpeech tts;
    private boolean ttsReady = false;
    private int notifId = 1;

    // Menghubungkan speechSynthesis & Notification di web ke Android
    private static final String BRIDGE_JS =
        "(function(){" +
        "if(window.__perantauBridge)return;window.__perantauBridge=true;" +
        "var A=window.AndroidBridge;if(!A)return;" +
        "var q={},n=0;" +
        "function U(t){this.text=t||'';this.lang='';this.rate=1;this.pitch=1;this.volume=1;this.voice=null;" +
        "this.onstart=null;this.onend=null;this.onerror=null;this._l={};}" +
        "U.prototype.addEventListener=function(e,f){(this._l[e]=this._l[e]||[]).push(f);};" +
        "U.prototype.removeEventListener=function(e,f){var a=this._l[e]||[];var i=a.indexOf(f);if(i>=0)a.splice(i,1);};" +
        "function fire(u,e){var ev={type:e,utterance:u,target:u,charIndex:0,elapsedTime:0};" +
        "try{if(u['on'+e])u['on'+e](ev);}catch(x){}" +
        "(u._l[e]||[]).forEach(function(f){try{f(ev);}catch(x){}});}" +
        "var S={speaking:false,pending:false,paused:false,onvoiceschanged:null," +
        "speak:function(u){var id='u'+(++n);q[id]=u;S.speaking=true;" +
        "A.speak(String(u.text||''),String(u.lang||(u.voice&&u.voice.lang)||''),Number(u.rate)||1,Number(u.pitch)||1,id);}," +
        "cancel:function(){A.stop();q={};S.speaking=false;}," +
        "pause:function(){},resume:function(){}," +
        "getVoices:function(){return [{name:'Android TTS',lang:'id-ID','default':true,localService:true,voiceURI:'android'}];}," +
        "addEventListener:function(){},removeEventListener:function(){}};" +
        "window.__ttsEvent=function(id,e){var u=q[id];if(!u)return;" +
        "if(e==='start'){fire(u,'start');}" +
        "else{delete q[id];if(Object.keys(q).length===0)S.speaking=false;fire(u,e==='error'?'error':'end');}};" +
        "try{Object.defineProperty(window,'speechSynthesis',{value:S,configurable:true,writable:true});}catch(e){window.speechSynthesis=S;}" +
        "window.SpeechSynthesisUtterance=U;" +
        "function N(title,o){o=o||{};A.notify(String(title||''),String(o.body||''));" +
        "this.title=title;this.body=o.body||'';this.close=function(){};" +
        "var self=this;setTimeout(function(){if(self.onshow)self.onshow();},0);}" +
        "N.permission='granted';" +
        "N.requestPermission=function(cb){if(cb)cb('granted');return Promise.resolve('granted');};" +
        "try{Object.defineProperty(window,'Notification',{value:N,configurable:true,writable:true});}catch(e){window.Notification=N;}" +
        "})();";

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);

        createNotificationChannel();
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true;
                int r = tts.setLanguage(new Locale("id", "ID"));
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setLanguage(Locale.getDefault());
                }
            }
        });
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { sendTtsEvent(id, "start"); }
            @Override public void onDone(String id) { sendTtsEvent(id, "end"); }
            @Override public void onError(String id) { sendTtsEvent(id, "error"); }
        });

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.WHITE);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        root.addView(bar, new FrameLayout.LayoutParams(-1, 8));
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setGeolocationEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.addJavascriptInterface(new Bridge(), "AndroidBridge");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return openExternal(r.getUrl());
            }

            @Override
            public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) {
                v.evaluateJavascript(BRIDGE_JS, null);
            }

            @Override
            public void onPageCommitVisible(WebView v, String url) {
                v.evaluateJavascript(BRIDGE_JS, null);
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                v.evaluateJavascript(BRIDGE_JS, null);
                CookieManager.getInstance().flush();
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest r) {
                runOnUiThread(() -> handleWebPermission(r));
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String origin,
                    GeolocationPermissions.Callback cb) {
                if (hasLocation()) {
                    cb.invoke(origin, true, true);
                } else {
                    geoOrigin = origin;
                    geoCb = cb;
                    requestPermissions(new String[]{
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_PERM);
                }
            }

            @Override
            public void onProgressChanged(WebView v, int p) {
                bar.setProgress(p);
                bar.setVisibility(p < 100 ? View.VISIBLE : View.GONE);
                if (p > 10) v.evaluateJavascript(BRIDGE_JS, null);
            }

            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb,
                    FileChooserParams params) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                Intent i = params.createIntent();
                if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                try {
                    startActivityForResult(Intent.createChooser(i, "Pilih file"), REQ_FILE);
                } catch (ActivityNotFoundException e) {
                    fileCb = null;
                    return false;
                }
                return true;
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback cb) {
                if (fullView != null) { cb.onCustomViewHidden(); return; }
                fullView = view;
                fullCb = cb;
                root.addView(view, new FrameLayout.LayoutParams(-1, -1));
                web.setVisibility(View.GONE);
            }

            @Override
            public void onHideCustomView() {
                hideFull();
            }
        });

        Uri data = getIntent().getData();
        if (data != null && "live.perantau.org".equalsIgnoreCase(data.getHost())) {
            startUrl = data.toString();
        }

        requestPermissions(allPermissions(), REQ_PERM);
    }

    /** Dipanggil dari JavaScript situs. */
    private class Bridge {
        @JavascriptInterface
        public void speak(String text, String lang, float rate, float pitch, String id) {
            if (tts == null || !ttsReady) { sendTtsEvent(id, "error"); return; }
            if (lang != null && !lang.isEmpty()) {
                int r = tts.setLanguage(Locale.forLanguageTag(lang));
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setLanguage(new Locale("id", "ID"));
                }
            }
            tts.setSpeechRate(rate);
            tts.setPitch(pitch);
            Bundle b = new Bundle();
            b.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC);
            int res = tts.speak(text, TextToSpeech.QUEUE_ADD, b, id);
            if (res == TextToSpeech.ERROR) sendTtsEvent(id, "error");
        }

        @JavascriptInterface
        public void stop() {
            if (tts != null) tts.stop();
        }

        @JavascriptInterface
        public void notify(String title, String body) {
            showNotification(title, body);
        }
    }

    private void sendTtsEvent(String id, String type) {
        if (id == null || web == null) return;
        web.post(() -> web.evaluateJavascript(
                "window.__ttsEvent&&window.__ttsEvent('" + id + "','" + type + "')", null));
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Perantau Live",
                    NotificationManager.IMPORTANCE_HIGH);
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            nm.createNotificationChannel(ch);
        }
    }

    private void showNotification(String title, String body) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setContentIntent(pi);
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.notify(notifId++, b.build());
    }

    private String[] allPermissions() {
        List<String> p = new ArrayList<>();
        p.add(Manifest.permission.CAMERA);
        p.add(Manifest.permission.RECORD_AUDIO);
        p.add(Manifest.permission.MODIFY_AUDIO_SETTINGS);
        p.add(Manifest.permission.CALL_PHONE);
        p.add(Manifest.permission.READ_PHONE_STATE);
        p.add(Manifest.permission.ACCESS_FINE_LOCATION);
        p.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS);
        return p.toArray(new String[0]);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (!loaded) {
            loaded = true;
            web.loadUrl(startUrl);
        }
        if (pendingReq != null) {
            grant(pendingReq);
            pendingReq = null;
        }
        if (geoCb != null) {
            geoCb.invoke(geoOrigin, hasLocation(), true);
            geoCb = null;
            geoOrigin = null;
        }
    }

    private void handleWebPermission(PermissionRequest r) {
        List<String> need = new ArrayList<>();
        for (String res : r.getResources()) {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)
                    && !has(Manifest.permission.CAMERA)) {
                need.add(Manifest.permission.CAMERA);
            }
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)
                    && !has(Manifest.permission.RECORD_AUDIO)) {
                need.add(Manifest.permission.RECORD_AUDIO);
            }
        }
        if (need.isEmpty()) {
            grant(r);
        } else {
            if (pendingReq != null) pendingReq.deny();
            pendingReq = r;
            requestPermissions(need.toArray(new String[0]), REQ_PERM);
        }
    }

    private void grant(PermissionRequest r) {
        List<String> ok = new ArrayList<>();
        for (String res : r.getResources()) {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)) {
                if (has(Manifest.permission.CAMERA)) ok.add(res);
            } else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) {
                if (has(Manifest.permission.RECORD_AUDIO)) ok.add(res);
            } else {
                ok.add(res);
            }
        }
        if (ok.isEmpty()) r.deny();
        else r.grant(ok.toArray(new String[0]));
    }

    private boolean openExternal(Uri uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (scheme.equals("http") || scheme.equals("https")) return false;
        try {
            if (scheme.equals("tel")) {
                boolean canCall = has(Manifest.permission.CALL_PHONE);
                startActivity(new Intent(canCall ? Intent.ACTION_CALL : Intent.ACTION_DIAL, uri));
            } else if (scheme.equals("intent")) {
                Intent i = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME);
                i.addCategory(Intent.CATEGORY_BROWSABLE);
                i.setComponent(null);
                i.setSelector(null);
                try {
                    startActivity(i);
                } catch (ActivityNotFoundException e) {
                    String fb = i.getStringExtra("browser_fallback_url");
                    if (fb != null) web.loadUrl(fb);
                }
            } else {
                startActivity(new Intent(Intent.ACTION_VIEW, uri));
            }
        } catch (Exception e) {
            Toast.makeText(this, "Tidak ada aplikasi untuk membuka tautan ini",
                    Toast.LENGTH_SHORT).show();
        }
        return true;
    }

    @Override
    protected void onActivityResult(int req, int code, Intent data) {
        super.onActivityResult(req, code, data);
        if (req != REQ_FILE || fileCb == null) return;
        Uri[] result = null;
        if (code == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                int n = data.getClipData().getItemCount();
                result = new Uri[n];
                for (int i = 0; i < n; i++) result[i] = data.getClipData().getItemAt(i).getUri();
            } else if (data.getData() != null) {
                result = new Uri[]{data.getData()};
            }
        }
        fileCb.onReceiveValue(result);
        fileCb = null;
    }

    private void hideFull() {
        if (fullView == null) return;
        root.removeView(fullView);
        fullView = null;
        web.setVisibility(View.VISIBLE);
        if (fullCb != null) fullCb.onCustomViewHidden();
        fullCb = null;
    }

    @Override
    public void onBackPressed() {
        if (fullView != null) hideFull();
        else if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        Uri d = intent.getData();
        if (d != null && "live.perantau.org".equalsIgnoreCase(d.getHost())) {
            web.loadUrl(d.toString());
        }
    }

    private boolean has(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasLocation() {
        return has(Manifest.permission.ACCESS_FINE_LOCATION)
                || has(Manifest.permission.ACCESS_COARSE_LOCATION);
    }

    @Override
    protected void onPause() {
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (tts != null) tts.shutdown();
        web.destroy();
        super.onDestroy();
    }
                    }
