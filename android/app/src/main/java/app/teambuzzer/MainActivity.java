package app.teambuzzer;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.WindowManager;
import android.webkit.*;
import java.security.SecureRandom;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity implements Radio.Listener {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final SecureRandom random = new SecureRandom();
    private WebView web;
    private SharedPreferences prefs;
    private BluetoothAdapter bt;
    private Radio radio;
    private HostGame host;
    private PlayerGame player;
    private final Map<Integer, Object[]> nearby = new TreeMap<>(); // game -> {host name, last heard}
    private String trouble = "", shown = "";
    private boolean loaded, visible;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("app", MODE_PRIVATE);
        BluetoothManager m = getSystemService(BluetoothManager.class);
        bt = m == null ? null : m.getAdapter();
        web = new WebView(this);
        web.setBackgroundColor(0xFFFFC928);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.getSettings().setTextZoom(100);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) { loaded = true; shown = ""; refresh(); }
        });
        web.addJavascriptInterface(new Bridge(), "BuzzerApp");
        setContentView(web);
        web.loadUrl("file:///android_asset/app.html");
        ui.post(tick);
    }

    @Override protected void onStart() { super.onStart(); visible = true; }
    @Override protected void onStop() {
        super.onStop();
        visible = false;
        if (host == null && player == null) quiet(); // stay on air mid-game, not on the start screen
    }
    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        quiet();
        web.destroy();
        super.onDestroy();
    }

    private void quiet() { if (radio != null) radio.stop(); radio = null; }

    private String[] permissions() {
        return Build.VERSION.SDK_INT >= 31
            ? new String[]{ Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT }
            : new String[]{ Manifest.permission.ACCESS_FINE_LOCATION };
    }

    /** What stops Bluetooth from working right now, or "". */
    private String problem() {
        if (bt == null || !getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) return "unsupported";
        for (String p : permissions()) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return Build.VERSION.SDK_INT >= 31 ? "permission" : "permission-old";
        if (!bt.isEnabled()) return "bluetooth";
        // Before Android 12, phones only hear Bluetooth broadcasts while Location is on.
        if (Build.VERSION.SDK_INT >= 28 && Build.VERSION.SDK_INT < 31 && !getSystemService(LocationManager.class).isLocationEnabled()) return "location";
        return "";
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            ui.postDelayed(this, 50); // often enough that every phone turns red on time
            boolean ok = problem().isEmpty();
            if (!ok) quiet();
            else if (radio == null && (visible || host != null || player != null)) { radio = new Radio(bt, MainActivity.this); radio.start(); }
            refresh();
        }
    };

    private void refresh() {
        if (!loaded) return;
        try {
            double now = Radio.now();
            JSONObject v;
            if (host != null) v = host.view(now);
            else if (player != null) v = player.view(now);
            else {
                JSONArray games = new JSONArray();
                for (Iterator<Map.Entry<Integer, Object[]>> i = nearby.entrySet().iterator(); i.hasNext(); ) {
                    Map.Entry<Integer, Object[]> e = i.next();
                    if (now - (Double) e.getValue()[1] > 8000) i.remove();
                    else games.put(new JSONObject().put("game", e.getKey()).put("host", e.getValue()[0]));
                }
                v = new JSONObject().put("screen", "start").put("games", games);
            }
            String s = v.put("problem", problem()).put("trouble", trouble).toString();
            if (s.equals(shown)) return;
            shown = s;
            web.evaluateJavascript("show(" + s + ")", null);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    // From the radio, on the main thread
    @Override public void heard(Frame f, double at) {
        if (host != null) host.hear(f, at);
        else if (player != null) player.hear(f, at);
        else if (f.type == Frame.HOST && f.page == Frame.NAME_PAGE) nearby.put(f.game, new Object[]{ f.name, at });
    }
    @Override public byte[] next(double now) { return host != null ? host.next(now) : player != null ? player.next(now) : null; }
    @Override public void trouble(String why) { trouble = why; }

    @Override public void onBackPressed() { if (host == null && player == null) super.onBackPressed(); else askLeave(); }

    private void askLeave() {
        boolean h = host != null;
        new AlertDialog.Builder(this).setTitle(h ? "End the game?" : "Leave the game?")
            .setMessage(h ? "The order and player list will be cleared." : "You can join again at any time.")
            .setPositiveButton(h ? "End game" : "Leave", (d, w) -> { host = null; player = null; trouble = ""; nearby.clear(); refresh(); })
            .setNegativeButton("Stay", null).show();
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        // Refused twice: Android stops asking, so open the app's settings instead.
        for (int i = 0; i < names.length; i++)
            if (results[i] != PackageManager.PERMISSION_GRANTED && !shouldShowRequestPermissionRationale(names[i])) {
                go(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                break;
            }
    }

    private void go(Intent i) { try { startActivity(i); } catch (RuntimeException ignored) { } }

    private int myId() {
        int id = prefs.getInt("id", 0);
        if (id == 0) { id = 1 + random.nextInt(0xFFFFFE); prefs.edit().putInt("id", id).apply(); }
        return id;
    }

    private class Bridge {
        @JavascriptInterface public String name() { return prefs.getString("name", ""); }
        @JavascriptInterface public void fix() {
            ui.post(() -> {
                switch (problem()) {
                    case "permission": case "permission-old": requestPermissions(permissions(), 1); break;
                    case "bluetooth": go(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)); break;
                    case "location": go(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)); break;
                }
            });
        }
        @JavascriptInterface public void host(String name) {
            prefs.edit().putString("name", name).apply();
            ui.post(() -> { trouble = ""; host = new HostGame(random.nextInt(0x10000), random.nextInt(256), name); refresh(); });
        }
        @JavascriptInterface public void join(int game, String hostName, String name) {
            prefs.edit().putString("name", name).apply();
            ui.post(() -> { trouble = ""; player = new PlayerGame(game, myId(), name, hostName, Radio.now()); refresh(); });
        }
        /** late: how long the page took to pass the press on. */
        @JavascriptInterface public void press(double late) {
            double at = Radio.now() - Math.max(0, Math.min(late, 500));
            ui.post(() -> { if (player != null && player.press(at)) { vibrate(); refresh(); } });
        }
        @JavascriptInterface public void open() { ui.post(() -> { if (host != null) { host.open(Radio.now()); refresh(); } }); }
        @JavascriptInterface public void lock() { ui.post(() -> { if (host != null) { host.lock(Radio.now()); refresh(); } }); }
        @JavascriptInterface public void leave() { ui.post(MainActivity.this::askLeave); }
    }

    private void vibrate() {
        Vibrator v = getSystemService(Vibrator.class);
        if (v != null) v.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE));
    }
}
