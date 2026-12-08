package top.lyyweb.cloverlink;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;

public final class LinkService extends Service {
    static final String START = "start", STOP = "stop";
    private static final String CHANNEL = "bridge";
    private static final int NOTIFICATION_ID = 41;
    private static LinkService instance;
    static LinkService current() { return instance; } // main thread only
    static boolean isBridgeRunning() { return instance != null && instance.esp != null; }
    static void start(Context context, String action) {
        Intent intent = new Intent(context, LinkService.class).setAction(action);
        if ((Build.VERSION.SDK_INT >= 26 ? context.startForegroundService(intent) : context.startService(intent)) == null)
            throw new IllegalStateException("Android did not resolve the bridge service");
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicInteger queued = new AtomicInteger();
    private Config config;
    private Device device;
    private BrightnessLight brightnessLight;
    private Player player;
    private volatile EspServer esp;
    private EspDiscovery discovery;
    private String serverName, serverKey, entityLanguage;
    private int apiGeneration, apiAttempts;
    private final Runnable retryApi = this::configureApi;
    private String apiError = "";
    private boolean destroyed;
    private String localError = "";
    private volatile JSONObject snapshot = new JSONObject();
    private final Runnable update = new Runnable() {
        @Override public void run() {
            readState();
            main.postDelayed(this, 1000);
        }
    };
    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        config = new Config(this);
        device = new Device(this);
        brightnessLight = new BrightnessLight(device, config);
        entityLanguage = getString(R.string.entity_player);
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager.class)
                .createNotificationChannel(new NotificationChannel(CHANNEL, getString(R.string.bridge_channel), NotificationManager.IMPORTANCE_LOW));
        player = new Player(this, this::foreground);
        main.post(update);
    }
    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        String label = getString(R.string.entity_player);
        if (label.equals(entityLanguage)) return;
        entityLanguage = label;
        // Entity names are static metadata. HA lists them again on reconnect.
        if (esp != null) esp.disconnectClients();
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? START : intent.getAction();
        try { foreground(); }
        catch (RuntimeException ex) {
            Log.w("CloverLink", "Foreground service not allowed", ex);
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (STOP.equals(action)) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        readState();
        main.removeCallbacks(retryApi);
        apiAttempts = 0;
        configureApi();
        return START_STICKY;
    }
    private void configureApi() {
        String name = config.name();
        String key = config.encryptionKey();
        if (esp != null && name.equals(serverName) && key.equals(serverKey)) return;
        closeApi();
        serverName = name;
        serverKey = key;
        int generation = apiGeneration;
        try {
            byte[] psk = Config.decodeKey(key);
            esp = new EspServer(this::getString, new InetSocketAddress(EspServer.PORT), psk, config.node(), config.mac(), name, Build.MODEL,
                    Build.MANUFACTURER, snapshot, (kind, value) -> enqueueCommand(generation, kind, value));
            discovery = new EspDiscovery(this, config, name, psk != null);
            apiError = "";
            Log.i("CloverLink", "ESPHome bridge listening on TCP " + EspServer.PORT);
        } catch (IllegalArgumentException ex) { apiError = getString(R.string.invalid_key); }
        catch (IOException ex) {
            apiError = getString(R.string.error_port, EspServer.PORT);
            Log.w("CloverLink", "Could not bind ESPHome bridge", ex);
            if (++apiAttempts < 3) main.postDelayed(retryApi, 2000);
        }
    }
    private void closeApi() {
        apiGeneration++;
        if (discovery != null) { discovery.close(); discovery = null; }
        EspServer previous = esp;
        esp = null;
        if (previous != null) previous.close();
    }
    private void foreground() {
        if (destroyed) return;
        PendingIntent open = PendingIntent.getActivity(this, 10, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle(getString(R.string.app_name)).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
                .setContentText(getString(R.string.bridge_running))
                .addAction(0, getString(R.string.stop_service), serviceIntent(STOP, 11));
        if (Build.VERSION.SDK_INT >= 29) {
            int types = Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0;
            if (player.active()) types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
            startForeground(NOTIFICATION_ID, b.build(), types);
        } else startForeground(NOTIFICATION_ID, b.build());
    }
    private PendingIntent serviceIntent(String action, int id) {
        return PendingIntent.getService(this, id, new Intent(this, LinkService.class).setAction(action), PendingIntent.FLAG_IMMUTABLE);
    }
    JSONObject snapshot() { return snapshot; }
    String apiStatus() {
        EspServer active = esp;
        return active == null ? apiError : getString(R.string.api_status, getString(serverKey.isEmpty() ? R.string.plaintext : R.string.noise),
                active.clients(), discovery.status());
    }
    private void readState() {
        JSONObject j = device.state();
        State.put(j, "brightness_as_light", config.brightnessAsLight());
        State.put(j, "media", player.state());
        State.put(j, "local_error", localError);
        snapshot = j;
        EspServer active = esp;
        if (active != null) active.state(j);
    }
    private void enqueueCommand(int generation, String key, String value) {
        if (queued.incrementAndGet() > 16) { queued.decrementAndGet(); return; }
        main.post(() -> {
            try { if (!destroyed && generation == apiGeneration && esp != null && esp.clients() > 0) command(key, value); }
            finally { queued.decrementAndGet(); }
        });
    }
    private void command(String key, String payload) {
        try {
            localError = "";
            switch (key) {
                case "screen":
                    if (!device.canLock()) localError = getString(R.string.error_lock);
                    else if ("ON".equals(payload)) device.screen(true);
                    else if ("OFF".equals(payload)) device.screen(false);
                    break;
                case "auto_brightness":
                    if (!config.brightnessAsLight() && ("ON".equals(payload) || "OFF".equals(payload))
                            && !device.auto("ON".equals(payload))) localError = getString(R.string.error_write_settings);
                    break;
                case "brightness":
                    double value = Double.parseDouble(payload);
                    if (!config.brightnessAsLight() && value >= 0 && value <= 255 && !device.brightness((int) Math.round(value)))
                        localError = getString(R.string.error_brightness);
                    break;
                case "brightness_light":
                    if (config.brightnessAsLight() && (!device.canBrightness() || !brightnessLight.command(payload)))
                        localError = getString(R.string.error_brightness);
                    break;
                case "media_load": player.play(payload); break;
                case "media_volume": player.volume(Double.parseDouble(payload)); break;
                case "media_control":
                    switch (payload) {
                        case "0": player.resume(); break;
                        case "1": player.pause(); break;
                        case "2": player.stop(); break;
                        case "3": player.mute(true); break;
                        case "4": player.mute(false); break;
                        case "5": player.toggle(); break;
                        case "6": player.volumeStep(1); break;
                        case "7": player.volumeStep(-1); break;
                        default: return;
                    }
                    break;
                default: return;
            }
        } catch (Exception ex) { localError = getString(R.string.error_command); }
        readState();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onDestroy() {
        destroyed = true;
        instance = null;
        main.removeCallbacksAndMessages(null);
        player.close();
        closeApi();
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE);
        else stopForeground(true);
        super.onDestroy();
    }
}
