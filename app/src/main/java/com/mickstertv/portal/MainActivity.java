package com.mickstertv.portal;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_PERMS = 1001;
    private static final String CHANNEL_ID = "mickster_vault_channel";
    private static final String MEDIA_CHANNEL_ID = "mickster_media_channel";
    private static final int MEDIA_NOTIF_ID = 777;
    private static final String ACT_PREV = "com.mickstertv.portal.MEDIA_PREV";
    private static final String ACT_TOGGLE = "com.mickstertv.portal.MEDIA_TOGGLE";
    private static final String ACT_NEXT = "com.mickstertv.portal.MEDIA_NEXT";

    private WebView webView;
    private MediaSession mediaSession;
    private int notifId = 10;

    private String curTitle = "MICKSTER VAULT";
    private String curArtist = "MICKSTER VAULT";
    private boolean curPlaying = false;
    private Bitmap curArt = null;
    private static final String ACT_OPEN = "MV_OPEN_PLAYER";
    private boolean pendingOpenPlayer = false;
    private Bitmap appIconBmp = null;

    private final BroadcastReceiver mediaReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            String a = i == null ? null : i.getAction();
            if (a == null || webView == null) return;
            String js = null;
            if (ACT_PREV.equals(a)) js = "if(typeof stepA==='function')stepA(-1);";
            else if (ACT_NEXT.equals(a)) js = "if(typeof stepA==='function')stepA(1);";
            else if (ACT_TOGGLE.equals(a)) js = "if(typeof mickyTogglePlay==='function')mickyTogglePlay();";
            else if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(a)) js = "if(typeof mickyBluetoothOff==='function')mickyBluetoothOff();";
            else if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(a)) {
                int st = i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1);
                if (st == BluetoothAdapter.STATE_TURNING_OFF || st == BluetoothAdapter.STATE_OFF) {
                    js = "if(typeof mickyBluetoothOff==='function')mickyBluetoothOff();";
                }
            }
            if (js != null) {
                final String code = js;
                webView.post(() -> webView.evaluateJavascript(code, null));
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        createNotificationChannels();
        initMediaSession();

        IntentFilter f = new IntentFilter();
        f.addAction(ACT_PREV);
        f.addAction(ACT_TOGGLE);
        f.addAction(ACT_NEXT);
        f.addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(mediaReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(mediaReceiver, f);
        }

        pendingOpenPlayer = ACT_OPEN.equals(getIntent().getAction());
        webView = new WebView(this);
        setContentView(webView);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (pendingOpenPlayer) {
                    pendingOpenPlayer = false;
                    view.postDelayed(() -> view.evaluateJavascript("if(typeof openPop==='function')openPop();", null), 900);
                }
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> request.grant(request.getResources()));
            }
        });

        webView.addJavascriptInterface(new AndroidBridge(this), "AndroidBridge");
        webView.addJavascriptInterface(new AndroidBridge(this), "Android");

        requestAllPermissionsInternal();

        try {
            String[] assetList = getAssets().list("www");
            boolean hasLocalIndex = false;
            if (assetList != null) {
                for (String name : assetList) {
                    if ("index.html".equals(name)) {
                        hasLocalIndex = true;
                        break;
                    }
                }
            }
            if (hasLocalIndex) {
                webView.loadUrl("file:///android_asset/www/index.html");
            } else {
                webView.loadUrl("https://mickster19.github.io/mickster-tv/www/index.html");
            }
        } catch (Exception e) {
            webView.loadUrl("https://mickster19.github.io/mickster-tv/www/index.html");
        }
    }

    private void initMediaSession() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            mediaSession = new MediaSession(this, "MicksterVaultMediaSession");
            mediaSession.setCallback(new MediaSession.Callback() {
                @Override
                public void onPlay() {
                    if (webView != null) {
                        runOnUiThread(() -> webView.evaluateJavascript(
                            "if(typeof aud!=='undefined' && aud.src){aud.play().catch(()=>{});}", null));
                    }
                }

                @Override
                public void onPause() {
                    if (webView != null) {
                        runOnUiThread(() -> webView.evaluateJavascript(
                            "if(typeof aud!=='undefined' && !aud.paused){aud.pause();}", null));
                    }
                }

                @Override
                public void onSkipToNext() {
                    if (webView != null) {
                        runOnUiThread(() -> webView.evaluateJavascript("if(typeof stepA==='function')stepA(1);", null));
                    }
                }

                @Override
                public void onSkipToPrevious() {
                    if (webView != null) {
                        runOnUiThread(() -> webView.evaluateJavascript("if(typeof stepA==='function')stepA(-1);", null));
                    }
                }
            });
            mediaSession.setActive(true);
        }
    }

    private PendingIntent mediaPi(String action, int code) {
        Intent i = new Intent(action).setPackage(getPackageName());
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(this, code, i, flags);
    }

    private Bitmap decodeBitmap(String src) {
        try {
            if (src == null || src.isEmpty()) return null;
            if (src.startsWith("data:")) {
                byte[] b = Base64.decode(src.substring(src.indexOf(",") + 1), Base64.DEFAULT);
                return BitmapFactory.decodeByteArray(b, 0, b.length);
            }
            if (src.startsWith("http")) {
                InputStream is = new URL(src).openStream();
                Bitmap bmp = BitmapFactory.decodeStream(is);
                is.close();
                return bmp;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private Bitmap appIcon() {
        if (appIconBmp != null) return appIconBmp;
        try {
            android.graphics.drawable.Drawable d = getPackageManager().getApplicationIcon(getPackageName());
            int w = d.getIntrinsicWidth(), h = d.getIntrinsicHeight();
            if (w <= 0 || h <= 0) { w = 192; h = 192; }
            int m = Math.max(w, h);
            if (m > 256) { w = w * 256 / m; h = h * 256 / m; }
            Bitmap b = Bitmap.createBitmap(Math.max(1, w), Math.max(1, h), Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(b);
            d.setBounds(0, 0, b.getWidth(), b.getHeight());
            d.draw(c);
            appIconBmp = b;
        } catch (Exception ignored) {
        }
        return appIconBmp;
    }

    private int smallIcon() {
        int id = getResources().getIdentifier("ic_stat_micky", "drawable", getPackageName());
        return id != 0 ? id : getApplicationInfo().icon;
    }

    private void showMediaNotification() {
        String safeTitle = (curTitle == null || curTitle.isEmpty()) ? "MICKSTER VAULT" : curTitle;
        String safeArtist = (curArtist == null || curArtist.isEmpty()) ? "MICKSTER VAULT" : curArtist;
        boolean playing = curPlaying;

        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setAction(ACT_OPEN);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) piFlags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent contentPi = PendingIntent.getActivity(this, MEDIA_NOTIF_ID, openIntent, piFlags);

        PendingIntent prevPi = mediaPi(ACT_PREV, MEDIA_NOTIF_ID + 1);
        PendingIntent togglePi = mediaPi(ACT_TOGGLE, MEDIA_NOTIF_ID + 2);
        PendingIntent nextPi = mediaPi(ACT_NEXT, MEDIA_NOTIF_ID + 3);

        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && mediaSession != null) {
            MediaMetadata.Builder mb = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, safeTitle)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, safeArtist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "MICKSTER VAULT");
            Bitmap ai = appIcon();
            if (ai != null) mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, ai);
            mediaSession.setMetadata(mb.build());
            long actions = PlaybackState.ACTION_PLAY |
                PlaybackState.ACTION_PAUSE |
                PlaybackState.ACTION_PLAY_PAUSE |
                PlaybackState.ACTION_SKIP_TO_NEXT |
                PlaybackState.ACTION_SKIP_TO_PREVIOUS;
            int state = playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
            mediaSession.setPlaybackState(
                new PlaybackState.Builder()
                    .setActions(actions)
                    .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, playing ? 1.0f : 0.0f)
                    .build()
            );
            mediaSession.setActive(true);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder nb = new Notification.Builder(this, MEDIA_CHANNEL_ID)
                .setSmallIcon(smallIcon())
                .setColor(0xFFFF5A3C)
                .setContentTitle(safeTitle)
                .setContentText(safeArtist)
                .setSubText("MICKSTER VAULT")
                .setContentIntent(contentPi)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                .setOngoing(playing)
                .addAction(android.R.drawable.ic_media_previous, "Prev", prevPi)
                .addAction(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play, playing ? "Pause" : "Play", togglePi)
                .addAction(android.R.drawable.ic_media_next, "Next", nextPi);
            Bitmap li = appIcon();
            if (li != null) nb.setLargeIcon(li);
            if (mediaSession != null) {
                nb.setStyle(
                    new Notification.MediaStyle()
                        .setMediaSession(mediaSession.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2)
                );
            }
            nm.notify(MEDIA_NOTIF_ID, nb.build());
        } else {
            NotificationCompat.Builder cnb = new NotificationCompat.Builder(this, MEDIA_CHANNEL_ID)
                .setSmallIcon(smallIcon())
                .setColor(0xFFFF5A3C)
                .setContentTitle(safeTitle)
                .setContentText(safeArtist)
                .setContentIntent(contentPi)
                .setOngoing(playing)
                .addAction(android.R.drawable.ic_media_previous, "Prev", prevPi)
                .addAction(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play, playing ? "Pause" : "Play", togglePi)
                .addAction(android.R.drawable.ic_media_next, "Next", nextPi);
            Bitmap li2 = appIcon();
            if (li2 != null) cnb.setLargeIcon(li2);
            nm.notify(MEDIA_NOTIF_ID, cnb.build());
        }
    }

    private void handleMediaIntentAction(Intent intent) {
        if (intent == null || webView == null) return;
        String act = intent.getAction();
        if ("MV_MEDIA_PREV".equals(act)) {
            webView.evaluateJavascript("if(typeof stepA==='function')stepA(-1);", null);
        } else if ("MV_MEDIA_NEXT".equals(act)) {
            webView.evaluateJavascript("if(typeof stepA==='function')stepA(1);", null);
        } else if ("MV_MEDIA_PAUSE".equals(act)) {
            webView.evaluateJavascript("if(typeof aud!=='undefined' && !aud.paused){aud.pause();}", null);
        } else if ("MV_MEDIA_PLAY".equals(act)) {
            webView.evaluateJavascript("if(typeof aud!=='undefined' && aud.src){aud.play().catch(()=>{});}", null);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleMediaIntentAction(intent);
        if (intent != null && ACT_OPEN.equals(intent.getAction())) {
            if (webView != null) webView.evaluateJavascript("if(typeof openPop==='function')openPop();", null);
            return;
        }
        if (webView != null && (intent == null || intent.getAction() == null || !intent.getAction().startsWith("MV_MEDIA_"))) {
            webView.evaluateJavascript("if(typeof showPage==='function')showPage('home');", null);
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null) {
            webView.evaluateJavascript(
                "(function(){ if(typeof handleNativeBack==='function') return handleNativeBack(); return false; })()",
                value -> {
                    if (!"true".equals(value)) {
                        MainActivity.super.onBackPressed();
                    }
                }
            );
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.evaluateJavascript(
                "if(typeof loadStatus==='function')loadStatus(false);" +
                "if(typeof loadA==='function')loadA(false);" +
                "if(typeof loadV==='function')loadV(false);",
                null
            );
        }
    }

    @Override
    protected void onDestroy() {
        try {
            unregisterReceiver(mediaReceiver);
        } catch (Exception ignored) {
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && mediaSession != null) {
            mediaSession.setActive(false);
            mediaSession.release();
        }
        super.onDestroy();
    }

    private void createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    "MICKSTER VAULT",
                    NotificationManager.IMPORTANCE_HIGH
                );
                nm.createNotificationChannel(ch);

                NotificationChannel mch = new NotificationChannel(
                    MEDIA_CHANNEL_ID,
                    "MICKSTER VAULT Player",
                    NotificationManager.IMPORTANCE_LOW
                );
                nm.createNotificationChannel(mch);
            }
        }
    }

    private String[] neededPermissions() {
        List<String> perms = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.READ_MEDIA_IMAGES);
            perms.add(Manifest.permission.READ_MEDIA_AUDIO);
            perms.add(Manifest.permission.READ_MEDIA_VIDEO);
            perms.add(Manifest.permission.POST_NOTIFICATIONS);
        } else {
            perms.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        return perms.toArray(new String[0]);
    }

    private void requestAllPermissionsInternal() {
        List<String> missing = new ArrayList<>();
        for (String p : neededPermissions()) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                missing.add(p);
            }
        }
        if (!missing.isEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toArray(new String[0]), REQ_PERMS);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            } catch (Exception ignored) {
            }
        }
    }

    public class AndroidBridge {
        private final Context ctx;

        AndroidBridge(Context ctx) {
            this.ctx = ctx;
        }

        /* JS inatuma vigezo 4: title, artist, playing, logo */
        @JavascriptInterface
        public void updateMediaState(String title, String artist, boolean playing, String logo) {
            runOnUiThread(() -> {
                if (title != null && !title.equals(curTitle)) curArt = null;
                curTitle = title;
                curArtist = artist;
                curPlaying = playing;
                showMediaNotification();
            });
        }

        /* picha ya album (data URL) */
        @JavascriptInterface
        public void updateMediaArt(String dataUrl) {
            /* picha ya album haitumiki tena: notification inatumia icon ya app */
        }

        @JavascriptInterface
        public void watchBluetooth() {
            /* receiver tayari imesajiliwa kwenye onCreate */
        }

        @JavascriptInterface
        public void requestAllPermissions() {
            runOnUiThread(MainActivity.this::requestAllPermissionsInternal);
        }

        @JavascriptInterface
        public void setScreenBrightness(float value) {
            final float clamped = Math.max(0.05f, Math.min(1.0f, value));
            runOnUiThread(() -> {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.screenBrightness = clamped;
                getWindow().setAttributes(lp);
            });
        }

        @JavascriptInterface
        public boolean saveImageBase64(String dataUrl, String fileName) {
            if (dataUrl == null || !dataUrl.contains(",")) return false;
            try {
                String base64 = dataUrl.substring(dataUrl.indexOf(",") + 1);
                byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
                String name = (fileName == null || fileName.isEmpty())
                    ? ("mickster_popup_" + System.currentTimeMillis() + ".png")
                    : fileName;
                String lower = name.toLowerCase();
                String mime = (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) ? "image/jpeg" : "image/png";

                ContentResolver cr = ctx.getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/MicksterVault");
                }
                Uri outUri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (outUri == null) return false;
                OutputStream out = cr.openOutputStream(outUri);
                if (out == null) return false;
                out.write(bytes);
                out.flush();
                out.close();
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        /* video / sauti zilizotengenezwa kwenye Studio */
        @JavascriptInterface
        public boolean saveFileBase64(String dataUrl, String fileName) {
            if (dataUrl == null || !dataUrl.contains(",")) return false;
            try {
                byte[] bytes = Base64.decode(dataUrl.substring(dataUrl.indexOf(",") + 1), Base64.DEFAULT);
                String name = (fileName == null || fileName.isEmpty()) ? ("micky_" + System.currentTimeMillis()) : fileName;
                String lower = name.toLowerCase();
                boolean audio = lower.endsWith(".wav") || lower.endsWith(".mp3") || lower.endsWith(".m4a");
                String mime = audio ? "audio/wav" : (lower.endsWith(".webm") ? "video/webm" : "video/mp4");

                ContentResolver cr = ctx.getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        (audio ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_MOVIES) + "/MicksterVault");
                }
                Uri collection = audio ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
                Uri outUri = cr.insert(collection, values);
                if (outUri == null) return false;
                OutputStream out = cr.openOutputStream(outUri);
                if (out == null) return false;
                out.write(bytes);
                out.flush();
                out.close();
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public String getStorageMusic() {
            JSONArray arr = new JSONArray();
            try {
                ContentResolver cr = ctx.getContentResolver();
                Uri uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
                String[] proj = {
                    MediaStore.Audio.Media._ID,
                    MediaStore.Audio.Media.DISPLAY_NAME,
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.SIZE,
                    MediaStore.Audio.Media.DATE_MODIFIED
                };
                Cursor c = cr.query(uri, proj, null, null, MediaStore.Audio.Media.TITLE + " ASC");
                if (c != null) {
                    int idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID);
                    int nameCol = c.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME);
                    int titleCol = c.getColumnIndex(MediaStore.Audio.Media.TITLE);
                    int sizeCol = c.getColumnIndex(MediaStore.Audio.Media.SIZE);
                    int dateCol = c.getColumnIndex(MediaStore.Audio.Media.DATE_MODIFIED);
                    while (c.moveToNext()) {
                        long id = c.getLong(idCol);
                        Uri itemUri = Uri.withAppendedPath(uri, String.valueOf(id));
                        String name = nameCol >= 0 ? c.getString(nameCol) : null;
                        if ((name == null || name.isEmpty()) && titleCol >= 0) {
                            name = c.getString(titleCol);
                        }
                        if (name == null || name.isEmpty()) name = "Audio " + id;
                        long size = sizeCol >= 0 ? c.getLong(sizeCol) : 0L;
                        long mod = dateCol >= 0 ? c.getLong(dateCol) * 1000L : 0L;

                        JSONObject o = new JSONObject();
                        o.put("name", name);
                        o.put("url", itemUri.toString());
                        o.put("size", size);
                        o.put("lastModified", mod);
                        arr.put(o);
                    }
                    c.close();
                }
            } catch (Exception ignored) {
            }
            return arr.toString();
        }

        @JavascriptInterface
        public String getStorageVideos() {
            JSONArray arr = new JSONArray();
            try {
                ContentResolver cr = ctx.getContentResolver();
                Uri uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
                String[] proj = {
                    MediaStore.Video.Media._ID,
                    MediaStore.Video.Media.DISPLAY_NAME,
                    MediaStore.Video.Media.SIZE,
                    MediaStore.Video.Media.DATE_MODIFIED
                };
                Cursor c = cr.query(uri, proj, null, null, MediaStore.Video.Media.DATE_ADDED + " DESC");
                if (c != null) {
                    int idCol = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID);
                    int nameCol = c.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME);
                    int sizeCol = c.getColumnIndex(MediaStore.Video.Media.SIZE);
                    int dateCol = c.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED);
                    while (c.moveToNext()) {
                        long id = c.getLong(idCol);
                        Uri itemUri = Uri.withAppendedPath(uri, String.valueOf(id));
                        String name = nameCol >= 0 ? c.getString(nameCol) : null;
                        if (name == null || name.isEmpty()) name = "Video " + id;
                        long size = sizeCol >= 0 ? c.getLong(sizeCol) : 0L;
                        long mod = dateCol >= 0 ? c.getLong(dateCol) * 1000L : 0L;

                        JSONObject o = new JSONObject();
                        o.put("name", name);
                        o.put("url", itemUri.toString());
                        o.put("size", size);
                        o.put("lastModified", mod);
                        arr.put(o);
                    }
                    c.close();
                }
            } catch (Exception ignored) {
            }
            return arr.toString();
        }

        @JavascriptInterface
        public String getAllWhatsAppStatuses() {
            JSONArray arr = new JSONArray();
            try {
                File root = Environment.getExternalStorageDirectory();
                String[] statusDirs = {
                    "Android/media/com.whatsapp/WhatsApp/Media/.Statuses",
                    "WhatsApp/Media/.Statuses",
                    "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/.Statuses",
                    "WhatsApp Business/Media/.Statuses"
                };

                List<File> found = new ArrayList<>();
                for (String rel : statusDirs) {
                    File dir = new File(root, rel);
                    if (dir.exists() && dir.isDirectory()) {
                        File[] files = dir.listFiles();
                        if (files != null) {
                            for (File f : files) {
                                if (f.isFile() && !f.getName().startsWith(".")) {
                                    String lower = f.getName().toLowerCase();
                                    if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                                        lower.endsWith(".png") || lower.endsWith(".webp") ||
                                        lower.endsWith(".mp4") || lower.endsWith(".3gp")) {
                                        found.add(f);
                                    }
                                }
                            }
                        }
                    }
                }

                Collections.sort(found, new Comparator<File>() {
                    @Override
                    public int compare(File a, File b) {
                        return Long.compare(b.lastModified(), a.lastModified());
                    }
                });

                for (File f : found) {
                    JSONObject o = new JSONObject();
                    o.put("name", f.getName());
                    o.put("path", f.getAbsolutePath());
                    o.put("url", Uri.fromFile(f).toString());
                    o.put("size", f.length());
                    o.put("lastModified", f.lastModified());
                    arr.put(o);
                }
            } catch (Exception ignored) {
            }
            return arr.toString();
        }

        @JavascriptInterface
        public void saveStatus(String pathOrUrl, String fileName) {
            if (pathOrUrl == null || pathOrUrl.isEmpty()) return;
            String cleanName = (fileName == null || fileName.isEmpty())
                ? ("status_" + System.currentTimeMillis() + ".jpg")
                : fileName;
            boolean isVideo = cleanName.toLowerCase().matches(".*\\.(mp4|3gp|mkv|webm|mov)$");
            try {
                ContentResolver cr = ctx.getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, cleanName);
                values.put(
                    MediaStore.MediaColumns.MIME_TYPE,
                    isVideo ? "video/mp4" : "image/jpeg"
                );
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        (isVideo ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES) + "/MicksterVaultStatuses"
                    );
                }

                Uri collection = isVideo
                    ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                Uri outUri = cr.insert(collection, values);
                if (outUri == null) return;

                InputStream in;
                if (pathOrUrl.startsWith("content://") || pathOrUrl.startsWith("file://")) {
                    in = cr.openInputStream(Uri.parse(pathOrUrl));
                } else {
                    in = new FileInputStream(new File(pathOrUrl));
                }

                if (in != null) {
                    OutputStream out = cr.openOutputStream(outUri);
                    if (out != null) {
                        byte[] buf = new byte[8192];
                        int len;
                        while ((len = in.read(buf)) != -1) {
                            out.write(buf, 0, len);
                        }
                        out.flush();
                        out.close();
                    }
                    in.close();
                }
            } catch (Exception ignored) {
            }
        }

        /* notification ya habari yenye picha kubwa */
        @JavascriptInterface
        public void notify(final String title, final String body, final String imgUrl) {
            new Thread(() -> {
                try {
                    Bitmap bmp = decodeBitmap(imgUrl);

                    Intent openIntent = new Intent(ctx, MainActivity.class);
                    openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        piFlags |= PendingIntent.FLAG_IMMUTABLE;
                    }
                    PendingIntent pendingIntent = PendingIntent.getActivity(ctx, notifId, openIntent, piFlags);

                    NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL_ID)
                        .setSmallIcon(smallIcon())
                        .setColor(0xFFFF5A3C)
                        .setContentTitle(title != null ? title : "MICKSTER VAULT")
                        .setContentText(body != null ? body : "")
                        .setContentIntent(pendingIntent)
                        .setPriority(NotificationCompat.PRIORITY_HIGH)
                        .setAutoCancel(true);

                    if (bmp != null) {
                        b.setStyle(new NotificationCompat.BigPictureStyle()
                            .bigPicture(bmp)
                            .setSummaryText(body != null ? body : ""));
                    } else {
                        b.setStyle(new NotificationCompat.BigTextStyle().bigText(body != null ? body : ""));
                    }

                    NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm != null) {
                        nm.notify(notifId++, b.build());
                    }
                } catch (Exception ignored) {
                }
            }).start();
        }
    }
}
