package house.owl.nyx;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** GET /health on the LAN: read-only facts for the owlhouse checks. No secrets, so no token. */
final class HealthServer extends Thread {
    private final Context ctx;
    private final int port;
    private volatile ServerSocket server;
    private final long started = SystemClock.elapsedRealtime();

    HealthServer(Context ctx, int port) {
        super("nyx-health");
        this.ctx = ctx.getApplicationContext();
        this.port = port;
        setDaemon(true);
    }

    void shutdown() {
        try {
            if (server != null) server.close();
        } catch (Exception ignored) {
        }
    }

    @Override
    public void run() {
        while (!isInterrupted()) {
            try (ServerSocket s = new ServerSocket()) {
                server = s;
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(port));
                while (!s.isClosed()) {
                    try (Socket c = s.accept()) {
                        c.setSoTimeout(3000);
                        handle(c);
                    } catch (Exception e) {
                        if (s.isClosed()) return;
                        Log.w(Owner.TAG, "health request failed", e);
                    }
                }
            } catch (Exception e) {
                Log.e(Owner.TAG, "health server stopped; retrying", e);
                SystemClock.sleep(5000);
            }
        }
    }

    private void handle(Socket c) throws Exception {
        BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.US_ASCII));
        String line = in.readLine();
        String path = line == null ? "" : line.split(" ").length > 1 ? line.split(" ")[1] : "";
        String body;
        String status;
        if (path.equals("/health") || path.equals("/")) {
            status = "200 OK";
            body = json();
        } else {
            status = "404 Not Found";
            body = "{\"error\":\"not found\"}";
        }
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        OutputStream out = c.getOutputStream();
        out.write(("HTTP/1.0 " + status + "\r\nContent-Type: application/json\r\nContent-Length: " + b.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(b);
        out.flush();
    }

    String json() {
        Intent bat = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level = bat == null ? -1 : bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = bat == null ? 100 : bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int plugged = bat == null ? 0 : bat.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        int temp = bat == null ? 0 : bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
        int st = bat == null ? 0 : bat.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
        String charging = st == BatteryManager.BATTERY_STATUS_CHARGING ? "charging"
                : st == BatteryManager.BATTERY_STATUS_FULL ? "full"
                : st == BatteryManager.BATTERY_STATUS_NOT_CHARGING ? "not_charging"
                : st == BatteryManager.BATTERY_STATUS_DISCHARGING ? "discharging" : "unknown";

        ActivityManager am = ctx.getSystemService(ActivityManager.class);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        int lockTask = am.getLockTaskModeState();
        PowerManager pm = ctx.getSystemService(PowerManager.class);

        String version = "?";
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            version = pi.versionName;
        } catch (Exception ignored) {
        }

        return String.format(Locale.US,
                "{\"app\":\"nyx\",\"version\":\"%s\",\"uptime_s\":%d,\"device_owner\":%b,\"lock_task\":\"%s\","
                        + "\"battery\":{\"level\":%d,\"status\":\"%s\",\"plugged\":%b,\"temp_c\":%.1f},"
                        + "\"thermal_status\":%d,\"mem_avail_mb\":%d,\"mem_low\":%b,\"screen_on\":%b}",
                version,
                (SystemClock.elapsedRealtime() - started) / 1000,
                Owner.isOwner(ctx),
                lockTask == ActivityManager.LOCK_TASK_MODE_LOCKED ? "locked"
                        : lockTask == ActivityManager.LOCK_TASK_MODE_PINNED ? "pinned" : "none",
                scale > 0 ? level * 100 / scale : level,
                charging,
                plugged != 0,
                temp / 10.0,
                pm.getCurrentThermalStatus(),
                mi.availMem / (1024 * 1024),
                mi.lowMemory,
                pm.isInteractive());
    }
}
