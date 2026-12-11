package com.mickstertv.portal;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_PERMS = 1001;
    private static final String CHANNEL_ID = "mickster_vault_channel";
    private static final String MEDIA_CHANNEL_ID = "mickster_media_channel";
    private static final int MEDIA_NOTIF_ID = 777;

    private WebView webView;
    private MediaSession mediaSession;
    private int notifId = 10;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        createNotificationChannels();
        initMediaSession();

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

        webView.setWebViewClient(new WebViewClient());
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
                            "if(typeof aud!=='undefined' && aud.src){aud.play().catch(()=>{});} if(typeof syncNativeMedia==='function')syncNativeMedia(true);",
                            null
                        ));
                    }
                }

                @Override
                public void onPause() {
                    if (webView != null) {
                        runOnUiThread(() -> webView.evaluateJavascript(
                            "if(typeof aud!=='undefined' && !aud.paused){aud.pause();} if(typeof syncNativeMedia==='function')syncNativeMedia(false);",
                            null
                        ));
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

    private void updateMediaNotification(String title, String artist, boolean playing) {
        String safeTitle = (title == null || title.isEmpty()) ? "MICKSTER VAULT" : title;
        String safeArtist = (artist == null || artist.isEmpty()) ? "MICKSTER VAULT" : artist;

        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent contentPi = PendingIntent.getActivity(this, MEDIA_NOTIF_ID, openIntent, piFlags);

        Intent prevIntent = new Intent(this, MainActivity.class).setAction("MV_MEDIA_PREV");
        Intent toggleIntent = new Intent(this, MainActivity.class).setAction(playing ? "MV_MEDIA_PAUSE" : "MV_MEDIA_PLAY");
        Intent nextIntent = new Intent(this, MainActivity.class).setAction("MV_MEDIA_NEXT");

        PendingIntent prevPi = PendingIntent.getActivity(this, MEDIA_NOTIF_ID + 1, prevIntent, piFlags);
        PendingIntent togglePi = PendingIntent.getActivity(this, MEDIA_NOTIF_ID + 2, toggleIntent, piFlags);
        PendingIntent nextPi = PendingIntent.getActivity(this, MEDIA_NOTIF_ID + 3, nextIntent, piFlags);

        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && mediaSession != null) {
            mediaSession.setMetadata(
                new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, safeTitle)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, safeArtist)
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, "MICKSTER VAULT")
                    .build()
            );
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
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(safeTitle)
                .setContentText(safeArtist)
                .setSubText("MICKSTER VAULT")
                .setContentIntent(contentPi)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(playing)
                .addAction(android.R.drawable.ic_media_previous, "Prev", prevPi)
                .addAction(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play, playing ? "Pause" : "Play", togglePi)
                .addAction(android.R.drawable.ic_media_next, "Next", nextPi);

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
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(safeTitle)
                .setContentText(safeArtist)
                .setContentIntent(contentPi)
                .setOngoing(playing)
                .addAction(android.R.drawable.ic_media_previous, "Prev", prevPi)
                .addAction(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play, playing ? "Pause" : "Play", togglePi)
                .addAction(android.R.drawable.ic_media_next, "Next", nextPi);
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

        @JavascriptInterface
        public void updateMediaState(String title, String artist, boolean playing) {
            runOnUiThread(() -> updateMediaNotification(title, artist, playing));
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

                ContentResolver cr = ctx.getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                values.put(MediaStore.MediaColumns.MIME_TYPE, "image/png");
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

        @JavascriptInterface
        public void notify(String title, String body, String imgUrl) {
            try {
                Intent openIntent = new Intent(ctx, MainActivity.class);
                openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    piFlags |= PendingIntent.FLAG_IMMUTABLE;
                }
                PendingIntent pendingIntent = PendingIntent.getActivity(ctx, notifId, openIntent, piFlags);

                NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(title != null ? title : "MICKSTER VAULT")
                    .setContentText(body != null ? body : "")
                    .setContentIntent(pendingIntent)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true);

                NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) {
                    nm.notify(notifId++, b.build());
                }
            } catch (Exception ignored) {
            }
        }
    }
}
