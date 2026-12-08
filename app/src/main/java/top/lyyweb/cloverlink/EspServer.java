package top.lyyweb.cloverlink;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;

/** Small ESPHome Native API server with optional Noise authentication. No commands outside the declared entities. */
final class EspServer implements Closeable {
    static final int PORT = 6053;
    // Legacy ESPHome version hint for the client, not CloverLink's own project version.
    static final String ESPHOME_COMPAT_VERSION = "2025.9.0";
    private static final int MAX_CLIENTS = 4;
    private static final int LIGHT = 15, TEXT = 18, SENSOR = 16, BINARY = 12, SWITCH = 17, NUMBER = 49, PLAYER = 63;
    private static final int IP = 1, BATTERY = 2, CHARGE_STATE = 3, CHARGING = 4, PLUGGED = 5, BRIGHTNESS = 6,
            AUTOMATIC = 7, SCREEN = 8, MEDIA = 11, DURATION = 13, TITLE = 14, CONNECTIVITY = 15, BRIGHTNESS_LIGHT = 16;
    private static final int COLOR_MODE_BRIGHTNESS = 3;
    private static final String NO_EFFECT = "None";
    // Retired entity keys 9, 10 and 12 are intentionally not reused.
    private static final int FEATURES = 1 | 4 | 8 | 512 | 1024 | 4096 | 16384 | 131072 | 1048576;
    interface Labels { String resolve(int resource); }
    interface Commands { void accept(String key, String payload); }
    private final byte[] key;
    private final String node, mac, name, model, manufacturer;
    private final Labels labels;
    private final Commands commands;
    private final ServerSocket server;
    private final AtomicInteger clients = new AtomicInteger();
    private final Set<Socket> sockets = java.util.Collections.newSetFromMap(new ConcurrentHashMap<Socket, Boolean>());
    private final ScheduledExecutorService updates = Executors.newScheduledThreadPool(MAX_CLIENTS);
    private volatile JSONObject snapshot;
    private volatile boolean closed;

    EspServer(Labels labels, InetSocketAddress address, byte[] key, String node, String mac, String name, String model,
              String manufacturer, JSONObject initialState, Commands commands) throws IOException {
        if (key != null && key.length != 32) throw new IOException("Expected a 32-byte ESPHome encryption key");
        this.key = key == null ? null : key.clone(); this.node = node; this.mac = mac; this.name = name;
        this.model = model; this.manufacturer = manufacturer; this.labels = labels;
        this.commands = commands; snapshot = initialState;
        server = new ServerSocket();
        try { server.setReuseAddress(true); server.bind(address, MAX_CLIENTS); }
        catch (IOException ex) { server.close(); throw ex; }
        new Thread(this::accept, "CloverLink-ESPHome").start();
    }
    int port() { return server.getLocalPort(); }
    int clients() { return clients.get(); }
    void state(JSONObject state) {
        JSONObject previous = snapshot;
        snapshot = state;
        // Permissions change the entity list, not just state. HA discovers it again on reconnect.
        if (exposed(BRIGHTNESS, previous) != exposed(BRIGHTNESS, state)
                || exposed(BRIGHTNESS_LIGHT, previous) != exposed(BRIGHTNESS_LIGHT, state)
                || exposed(SCREEN, previous) != exposed(SCREEN, state)) disconnectClients();
    }
    private static boolean exposed(int entity, JSONObject state) {
        if (entity == BRIGHTNESS || entity == AUTOMATIC || entity == BRIGHTNESS_LIGHT)
            return state.optBoolean("can_brightness") && (entity == BRIGHTNESS_LIGHT) == state.optBoolean("brightness_as_light");
        if (entity == SCREEN) return state.optBoolean("can_lock");
        return true;
    }
    private void accept() {
        try {
            while (!closed) {
                Socket socket = server.accept();
                synchronized (sockets) {
                    if (closed || sockets.size() >= MAX_CLIENTS) { close(socket); continue; }
                    sockets.add(socket);
                }
                new Thread(() -> session(socket), "CloverLink-NativeClient").start();
            }
        } catch (IOException ex) { close(); }
    }
    private void session(Socket socket) {
        Client client = null;
        try {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(7000);
            EspTransport wire;
            if (key == null) {
                wire = new EspPlain(socket);
            } else {
                EspNoise encrypted = new EspNoise(socket);
                encrypted.handshake(key, node, mac);
                wire = encrypted;
            }
            client = new Client(socket, wire);
            client.run();
        } catch (Exception ignored) {
            // EOF, invalid key, malformed packet or timed-out peer. Do not log payloads or keys.
        } finally {
            if (client != null) client.end();
            close(socket);
            sockets.remove(socket);
        }
    }
    private final class Client {
        private final Socket socket;
        private final EspTransport wire;
        private final Map<Integer, byte[]> previous = new HashMap<>();
        private ScheduledFuture<?> poll;
        private boolean counted;
        private volatile boolean subscribed;
        Client(Socket socket, EspTransport wire) { this.socket = socket; this.wire = wire; }
        void run() throws Exception {
            EspTransport.Packet packet = wire.read();
            if (packet.type != 1) return;
            EspProto.In hello = new EspProto.In(packet.bytes);
            if (hello.int32(2) > 1) return;
            send(2, new EspProto.Out().int32(1, 1).int32(2, 12).text(3, "CloverLink " + BuildConfig.VERSION_NAME).text(4, node));
            clients.incrementAndGet(); counted = true;
            socket.setSoTimeout(150000);
            poll = updates.scheduleWithFixedDelay(this::publish, 0, 300, TimeUnit.MILLISECONDS);
            while (!closed) {
                packet = wire.read();
                switch (packet.type) {
                    case 3: wire.send(4, EspProto.EMPTY); break; // Compatibility with pre-2026 clients, no separate API password.
                    case 5: wire.send(6, EspProto.EMPTY); return;
                    case 7: wire.send(8, EspProto.EMPTY); break;
                    case 9:
                        send(10, new EspProto.Out().text(2, node).text(3, mac).text(4, ESPHOME_COMPAT_VERSION).text(6, model)
                                .text(8, "cloverlink.android").text(9, BuildConfig.VERSION_NAME).text(12, manufacturer).text(13, name).bool(19, key != null));
                        break;
                    case 11: list(); break;
                    case 20: subscribed = true; break;
                    case 32: case 33: case 51: case 65: command(packet); break;
                    default: break;
                }
            }
        }
        void end() {
            if (poll != null) poll.cancel(false);
            if (counted) clients.decrementAndGet();
        }
        void send(int type, EspProto.Out payload) throws Exception { wire.send(type, payload.finish()); }
        private EspProto.Out entity(int key, String id, int label) throws IOException {
            return new EspProto.Out().text(1, id).key(2, key).text(3, labels.resolve(label));
        }
        private void list() throws Exception {
            JSONObject state = snapshot;
            send(TEXT, entity(IP, "ip", R.string.entity_ip).text(5, "mdi:ip-network").int32(7, 2));
            send(SENSOR, entity(BATTERY, "battery", R.string.entity_battery).text(6, "%").text(9, "battery").int32(10, 1).int32(13, 2));
            send(TEXT, entity(CHARGE_STATE, "battery_status", R.string.entity_battery_status).text(5, "mdi:battery-heart-variant").int32(7, 2));
            send(BINARY, entity(CHARGING, "charging", R.string.entity_charging).text(5, "battery_charging").int32(9, 2));
            send(BINARY, entity(PLUGGED, "plugged", R.string.entity_plugged).text(5, "plug").int32(9, 2));
            // HA renders a status sensor from its own connection, even after the socket is gone.
            send(BINARY, entity(CONNECTIVITY, "connectivity", R.string.entity_connectivity)
                    .text(5, "connectivity").bool(6, true).int32(9, 2));
            if (exposed(BRIGHTNESS, state)) {
                send(NUMBER, entity(BRIGHTNESS, "brightness", R.string.entity_brightness).text(5, "mdi:brightness-6")
                        .decimal(7, 255).decimal(8, 1).int32(12, 2));
                send(SWITCH, entity(AUTOMATIC, "auto_brightness", R.string.entity_auto_brightness).text(5, "mdi:brightness-auto"));
            }
            if (exposed(BRIGHTNESS_LIGHT, state))
                send(LIGHT, entity(BRIGHTNESS_LIGHT, "screen_backlight", R.string.entity_brightness)
                        .bool(5, true).text(11, NO_EFFECT).text(11, labels.resolve(R.string.entity_auto_brightness))
                        .int32(12, COLOR_MODE_BRIGHTNESS).text(14, "mdi:brightness-6"));
            if (exposed(SCREEN, state))
                send(SWITCH, entity(SCREEN, "screen", R.string.entity_screen).text(5, "mdi:cellphone"));
            send(PLAYER, entity(MEDIA, "player", R.string.entity_player).bool(8, true).int32(11, FEATURES));
            send(SENSOR, entity(DURATION, "media_duration", R.string.entity_media_duration).text(6, "s").text(9, "duration"));
            send(TEXT, entity(TITLE, "media_title", R.string.entity_media_title).text(5, "mdi:music-note"));
            wire.send(19, EspProto.EMPTY);
        }
        private void command(EspTransport.Packet packet) throws IOException {
            EspProto.In data = new EspProto.In(packet.bytes, packet.type == 65 ? 7 : packet.type == 32 ? 19 : -1);
            int key = data.int32(1);
            if (!exposed(key, snapshot)) return;
            float value = data.decimal(2);
            if (packet.type == 32 && key == BRIGHTNESS_LIGHT && data.int32(28) == 0) {
                lightCommand(data);
            } else if (packet.type == 33 && data.int32(3) == 0) {
                String state = data.bool(2) ? "ON" : "OFF";
                if (key == SCREEN) commands.accept("screen", state);
                if (key == AUTOMATIC) commands.accept("auto_brightness", state);
            } else if (packet.type == 51 && data.int32(3) == 0) {
                if (key == BRIGHTNESS && value >= 0 && value <= 255) commands.accept("brightness", Float.toString(value));
            } else if (packet.type == 65 && key == MEDIA && data.int32(10) == 0) {
                if (data.bool(4)) {
                    float volume = data.decimal(5);
                    if (volume >= 0 && volume <= 1) commands.accept("media_volume", Float.toString(volume));
                }
                if (data.bool(6)) commands.accept("media_load", data.text(7));
                else if (data.bool(2) && data.int32(3) >= 0 && data.int32(3) <= 7)
                    commands.accept("media_control", Integer.toString(data.int32(3)));
            }
        }
        private void lightCommand(EspProto.In data) {
            if (data.bool(2) && !data.bool(3)) {
                commands.accept("brightness_light", "OFF");
                return;
            }
            String effect = data.bool(18) ? data.text(19) : "";
            if (labels.resolve(R.string.entity_auto_brightness).equals(effect)) {
                commands.accept("brightness_light", "AUTO");
                return;
            }
            if (data.bool(18) && !NO_EFFECT.equalsIgnoreCase(effect)) return;
            if (data.bool(4)) {
                float level = data.decimal(5);
                if (level >= 0 && level <= 1) {
                    String action = level == 0 ? "OFF" : Integer.toString(Math.max(1, Math.round(level * 255)));
                    commands.accept("brightness_light", action);
                }
            } else if (data.bool(18)) commands.accept("brightness_light", "MANUAL");
            else if (data.bool(2)) commands.accept("brightness_light", "ON");
        }
        private void publish() {
            try {
                if (subscribed) states(snapshot);
            } catch (Exception ex) { close(socket); }
        }
        private void states(JSONObject state) throws Exception {
            if (state == null) return;
            changed(IP, 27, new EspProto.Out().text(2, state.optString("ip")).bool(3, !state.has("ip")));
            changed(BATTERY, 25, new EspProto.Out().decimal(2, state.optInt("battery")).bool(3, !state.has("battery")));
            changed(CHARGE_STATE, 27, new EspProto.Out().text(2, state.optString("battery_status")).bool(3, !state.has("battery_status")));
            changed(CHARGING, 21, new EspProto.Out().bool(2, state.optBoolean("charging")).bool(3, !state.has("charging")));
            changed(PLUGGED, 21, new EspProto.Out().bool(2, state.optBoolean("plugged")).bool(3, !state.has("plugged")));
            changed(CONNECTIVITY, 21, new EspProto.Out().bool(2, true));
            if (exposed(BRIGHTNESS, state)) {
                changed(BRIGHTNESS, 50, new EspProto.Out().decimal(2, state.optInt("brightness")));
                changed(AUTOMATIC, 26, new EspProto.Out().bool(2, state.optBoolean("auto_brightness")));
            }
            if (exposed(BRIGHTNESS_LIGHT, state)) {
                int level = state.optInt("brightness");
                boolean auto = state.optBoolean("auto_brightness");
                changed(BRIGHTNESS_LIGHT, 24, new EspProto.Out().bool(2, auto || level > 0).decimal(3, level / 255f)
                        .text(9, auto ? labels.resolve(R.string.entity_auto_brightness) : NO_EFFECT).int32(11, COLOR_MODE_BRIGHTNESS));
            }
            if (exposed(SCREEN, state)) changed(SCREEN, 26, new EspProto.Out().bool(2, state.optBoolean("screen")));
            JSONObject media = state.optJSONObject("media");
            if (media == null) return;
            String phase = media.optString("state");
            changed(MEDIA, 64, new EspProto.Out().int32(2, "playing".equals(phase) ? 2 : "paused".equals(phase) ? 3 : 1)
                    .decimal(3, media.optDouble("volume", 0)).bool(4, media.optBoolean("muted")));
            int duration = media.optInt("duration");
            changed(DURATION, 25, new EspProto.Out().decimal(2, duration).bool(3, duration <= 0));
            changed(TITLE, 27, new EspProto.Out().text(2, media.optString("title")).bool(3, media.optString("title").isEmpty()));
        }
        private void changed(int key, int type, EspProto.Out value) throws Exception {
            byte[] payload = value.key(1, key).finish();
            if (!Arrays.equals(previous.get(key), payload)) { wire.send(type, payload); previous.put(key, payload); }
        }
    }
    void disconnectClients() {
        synchronized (sockets) { for (Socket s : sockets) close(s); }
    }
    @Override public void close() {
        closed = true;
        close(server);
        disconnectClients();
        updates.shutdownNow();
    }
    private static void close(Closeable c) { try { c.close(); } catch (IOException ignored) {} }
}
