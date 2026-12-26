package app.teambuzzer;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.le.*;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.Collections;

/** Sends and hears Bluetooth broadcasts. Nothing pairs or connects, so there is no small limit on phones. */
@SuppressLint("MissingPermission") // MainActivity only starts this once permission is granted
final class Radio {
    interface Listener {
        void heard(Frame f, double at);
        byte[] next(double now); // null: nothing to send
        void trouble(String why);
    }
    private static final int COMPANY = 0xFFFF;
    private static final long UPDATE_MS = 130, RESCAN_MS = 20 * 60 * 1000; // Android slows any scan older than 30 minutes

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final BluetoothAdapter bt;
    private final Listener to;
    private BluetoothLeScanner scanner;
    private BluetoothLeAdvertiser sender;
    private AdvertisingSetCallback advert;
    private AdvertisingSet set;
    private boolean sending;
    private double scanFrom, sentAt, startAt, retryAt;

    Radio(BluetoothAdapter bt, Listener to) { this.bt = bt; this.to = to; }
    static double now() { return SystemClock.elapsedRealtimeNanos() / 1e6; }

    void start() { listen(); ui.post(loop); }

    void stop() {
        ui.removeCallbacks(loop);
        try { if (scanner != null) scanner.stopScan(scan); } catch (RuntimeException ignored) { }
        scanner = null;
        silence();
    }

    private void silence() {
        try { if (sender != null && advert != null) sender.stopAdvertisingSet(advert); } catch (RuntimeException ignored) { }
        sender = null; set = null; advert = null; sending = false;
    }

    private void listen() {
        scanFrom = now();
        try {
            if (scanner != null) scanner.stopScan(scan);
            scanner = bt.getBluetoothLeScanner();
            if (scanner == null) return;
            ScanFilter ours = new ScanFilter.Builder().setManufacturerData(COMPANY, Frame.MAGIC, new byte[]{ -1, -1 }).build();
            scanner.startScan(Collections.singletonList(ours), new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setReportDelay(0).build(), scan);
        } catch (RuntimeException e) { to.trouble("Bluetooth could not start listening. Turn Bluetooth off and on."); }
    }

    private final Runnable loop = new Runnable() {
        @Override public void run() {
            ui.postDelayed(this, UPDATE_MS);
            double now = now();
            if (now - scanFrom > RESCAN_MS) listen();
            byte[] d = to.next(now);
            if (d == null) { if (advert != null) silence(); return; }
            try {
                if (set != null) {
                    if (sending && now - sentAt < 1000) return; // the last update is still on its way
                    sending = true; sentAt = now;
                    set.setAdvertisingData(data(d));
                } else if (advert == null && now > retryAt) {
                    sender = bt.getBluetoothLeAdvertiser();
                    if (sender == null) { retryAt = now + 5000; to.trouble("This phone's Bluetooth can listen but can't send, so it can't play."); return; }
                    advert = new Advert(); startAt = now;
                    sender.startAdvertisingSet(new AdvertisingSetParameters.Builder()
                        .setLegacyMode(true).setConnectable(false).setScannable(false)
                        .setInterval(AdvertisingSetParameters.INTERVAL_LOW) // 100 ms, the quickest Android offers here
                        .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH).build(), data(d), null, null, null, advert);
                } else if (advert != null && now - startAt > 8000) {
                    silence(); retryAt = now + 3000;
                    to.trouble("Bluetooth isn't sending. Turn Bluetooth off and on.");
                }
            } catch (RuntimeException e) { silence(); retryAt = now + 3000; }
        }
    };

    private static AdvertiseData data(byte[] d) { return new AdvertiseData.Builder().addManufacturerData(COMPANY, d).build(); }

    private final class Advert extends AdvertisingSetCallback {
        @Override public void onAdvertisingSetStarted(AdvertisingSet s, int power, int status) {
            ui.post(() -> {
                if (advert != this) return;
                if (status == ADVERTISE_SUCCESS) { set = s; to.trouble(""); }
                else { silence(); retryAt = now() + 3000; to.trouble("Bluetooth could not start sending (code " + status + "). Turn Bluetooth off and on."); }
            });
        }
        @Override public void onAdvertisingDataSet(AdvertisingSet s, int status) { ui.post(() -> sending = false); }
    }

    private final ScanCallback scan = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult r) {
            double now = now(), at = r.getTimestampNanos() / 1e6;
            if (at > now || now - at > 3000) at = now; // some phones report odd times
            if (r.getScanRecord() == null) return;
            Frame f = Frame.parse(r.getScanRecord().getManufacturerSpecificData(COMPANY));
            if (f != null) to.heard(f, at);
        }
        @Override public void onScanFailed(int code) {
            if (code != SCAN_FAILED_ALREADY_STARTED) to.trouble("Bluetooth could not start listening (code " + code + "). Turn Bluetooth off and on.");
        }
    };
}
