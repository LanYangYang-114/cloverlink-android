package top.lyyweb.cloverlink;

import static org.junit.Assert.*;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.json.JSONObject;
import org.junit.Test;

public class EspServerTest {
    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();

    @Test public void reportsTheAndroidBuildVersion() throws Exception {
        try (EspServer server = server(false, false, new ConcurrentLinkedQueue<>());
             Socket socket = connect(server)) {
            EspPlain wire = new EspPlain(socket);
            wire.send(1, new EspProto.Out().int32(2, 1).finish());
            EspTransport.Packet hello = wire.read();
            assertEquals(2, hello.type);
            assertEquals("CloverLink " + BuildConfig.VERSION_NAME, new EspProto.In(hello.bytes, 3).text(3));

            wire.send(9, EspProto.EMPTY);
            EspTransport.Packet info = wire.read();
            assertEquals(10, info.type);
            EspProto.In device = new EspProto.In(info.bytes, 8, 9);
            assertEquals("cloverlink.android", device.text(8));
            assertEquals(BuildConfig.VERSION_NAME, device.text(9));
        }
    }

    @Test public void onlyAuthorizedControlsAreListedPublishedAndAccepted() throws Exception {
        for (boolean brightness : new boolean[]{false, true}) {
            for (boolean lock : new boolean[]{false, true}) {
                Queue<String> commands = new ConcurrentLinkedQueue<>();
                try (EspServer server = server(brightness, lock, commands);
                     Socket socket = connect(server)) {
                    EspPlain wire = hello(socket);
                    Set<Integer> expected = new HashSet<>(Arrays.asList(1, 2, 3, 4, 5, 11, 13, 14, 15));
                    if (brightness) expected.addAll(Arrays.asList(6, 7));
                    if (lock) expected.add(8);
                    assertEquals(expected, list(wire));

                    wire.send(20, EspProto.EMPTY);
                    Set<Integer> seen = new HashSet<>();
                    for (int i = 0; i < expected.size(); i++) {
                        EspTransport.Packet packet = wire.read();
                        EspProto.In state = new EspProto.In(packet.bytes);
                        if (state.int32(1) == 15) {
                            assertEquals(21, packet.type);
                            assertTrue(state.bool(2));
                        }
                        assertTrue(seen.add(state.int32(1)));
                    }
                    assertEquals(expected, seen);
                    wire.send(51, new EspProto.Out().key(1, 6).decimal(2, 75).finish());
                    wire.send(33, new EspProto.Out().key(1, 7).bool(2, true).finish());
                    wire.send(33, new EspProto.Out().key(1, 8).bool(2, true).finish());
                    ping(wire);
                    ArrayList<String> expectedCommands = new ArrayList<>();
                    if (brightness) expectedCommands.addAll(Arrays.asList("brightness=75.0", "auto_brightness=ON"));
                    if (lock) expectedCommands.add("screen=ON");
                    assertEquals(expectedCommands, new ArrayList<>(commands));
                }
            }
        }
    }

    @Test public void changingPermissionsRefreshesEntityListWithoutRestartingListener() throws Exception {
        try (EspServer server = server(false, false, new ConcurrentLinkedQueue<>())) {
            try (Socket socket = connect(server)) {
                EspPlain wire = hello(socket);
                assertFalse(list(wire).contains(8));
                server.state(state(false, false).put("screen", true));
                ping(wire); // Ordinary state updates do not drop the session.
                server.state(state(true, true));
                assertThrows(EOFException.class, wire::read);
            }
            try (Socket socket = connect(server)) {
                EspPlain wire = hello(socket);
                assertTrue(list(wire).containsAll(Arrays.asList(6, 7, 8)));
                server.state(state(false, false));
                assertThrows(EOFException.class, wire::read);
            }
            try (Socket socket = connect(server)) {
                Set<Integer> keys = list(hello(socket));
                assertFalse(keys.contains(6) || keys.contains(7) || keys.contains(8));
                assertTrue(keys.contains(15));
            }
        }
    }

    @Test public void brightnessLightReplacesSeparateControlsAndRequiresPermission() throws Exception {
        Queue<String> commands = new ConcurrentLinkedQueue<>();
        try (EspServer server = server(true, true, commands)) {
            try (Socket socket = connect(server)) {
                EspPlain wire = hello(socket);
                assertTrue(list(wire).containsAll(Arrays.asList(6, 7, 8)));
                wire.send(32, new EspProto.Out().key(1, 16).bool(2, true).bool(3, true).finish());
                ping(wire);
                assertTrue(commands.isEmpty());
                server.state(state(true, true).put("brightness_as_light", true));
                assertThrows(EOFException.class, wire::read);
            }
            try (Socket socket = connect(server)) {
                EspPlain wire = hello(socket);
                Set<Integer> keys = list(wire);
                assertTrue(keys.containsAll(Arrays.asList(8, 16)));
                assertFalse(keys.contains(6) || keys.contains(7));
                wire.send(51, new EspProto.Out().key(1, 6).decimal(2, 75).finish());
                wire.send(33, new EspProto.Out().key(1, 7).bool(2, true).finish());
                wire.send(32, new EspProto.Out().key(1, 16).bool(2, true).bool(3, true).finish());
                wire.send(32, new EspProto.Out().key(1, 16).bool(4, true).decimal(5, .5).finish());
                wire.send(32, new EspProto.Out().key(1, 16).bool(18, true)
                        .text(19, String.valueOf(R.string.entity_auto_brightness)).finish());
                wire.send(32, new EspProto.Out().key(1, 16).bool(18, true).text(19, "None").finish());
                wire.send(32, new EspProto.Out().key(1, 16).bool(2, true).finish());
                wire.send(32, new EspProto.Out().key(1, 16).bool(4, true).decimal(5, Float.NaN).finish());
                ping(wire);
                assertEquals(Arrays.asList("brightness_light=ON", "brightness_light=128", "brightness_light=AUTO",
                        "brightness_light=MANUAL", "brightness_light=OFF"), new ArrayList<>(commands));
                server.state(state(false, true).put("brightness_as_light", true));
                assertThrows(EOFException.class, wire::read);
            }
            try (Socket socket = connect(server)) {
                EspPlain wire = hello(socket);
                Set<Integer> keys = list(wire);
                assertTrue(keys.contains(8));
                assertFalse(keys.contains(6) || keys.contains(7) || keys.contains(16));
                wire.send(32, new EspProto.Out().key(1, 16).bool(4, true).decimal(5, .5).finish());
                ping(wire);
                assertEquals(5, commands.size());
            }
        }
    }

    @Test public void brightnessLightReportsSystemBrightnessAndEffect() throws Exception {
        try (EspServer server = server(true, false, new ConcurrentLinkedQueue<>())) {
            JSONObject light = state(true, false).put("brightness_as_light", true);
            server.state(new JSONObject(light.toString()).put("brightness", 128).put("auto_brightness", true));
            try (Socket socket = connect(server)) {
                EspPlain wire = hello(socket);
                wire.send(20, EspProto.EMPTY);
                EspProto.In state = nextLightState(wire);
                assertEquals(3, state.int32(11));
                assertTrue(state.bool(2));
                assertEquals(128 / 255f, state.decimal(3), .0001f);
                assertEquals(String.valueOf(R.string.entity_auto_brightness), state.text(9));
                server.state(light.put("brightness", 0).put("auto_brightness", false));
                state = nextLightState(wire);
                assertFalse(state.bool(2));
                assertEquals(0f, state.decimal(3), .0001f);
                assertEquals("None", state.text(9));
            }
        }
    }

    private static EspProto.In nextLightState(EspPlain wire) throws Exception {
        EspTransport.Packet packet;
        while ((packet = wire.read()).type != 24) { /* Skip the other entities. */ }
        EspProto.In data = new EspProto.In(packet.bytes, 9);
        assertEquals(16, data.int32(1));
        return data;
    }

    private static JSONObject state(boolean brightness, boolean lock) {
        return State.obj("can_brightness", brightness, "can_lock", lock, "media", State.obj());
    }

    private static EspServer server(boolean brightness, boolean lock, Queue<String> commands) throws IOException {
        return new EspServer(String::valueOf, new InetSocketAddress(LOOPBACK, 0), null,
                "cloverlink-test", "02:00:00:00:00:01", "Test", "Test", "Test",
                state(brightness, lock), (key, value) -> commands.add(key + "=" + value));
    }

    private static Socket connect(EspServer server) throws IOException {
        Socket socket = new Socket(LOOPBACK, server.port());
        socket.setSoTimeout(3000);
        return socket;
    }

    private static EspPlain hello(Socket socket) throws Exception {
        EspPlain wire = new EspPlain(socket);
        wire.send(1, new EspProto.Out().int32(2, 1).finish());
        assertEquals(2, wire.read().type);
        return wire;
    }

    private static Set<Integer> list(EspPlain wire) throws Exception {
        wire.send(11, EspProto.EMPTY);
        Set<Integer> keys = new HashSet<>();
        EspTransport.Packet packet;
        while ((packet = wire.read()).type != 19) {
            EspProto.In info = new EspProto.In(packet.bytes, 1, 5);
            if (info.int32(2) == 15) {
                assertEquals(12, packet.type);
                assertEquals("connectivity", info.text(1));
                assertEquals("connectivity", info.text(5));
                assertTrue(info.bool(6));
                assertEquals(2, info.int32(9));
            }
            if (info.int32(2) == 16) {
                assertEquals(15, packet.type);
                assertEquals("screen_backlight", info.text(1));
                assertEquals(3, info.int32(12));
            }
            assertTrue(keys.add(info.int32(2)));
        }
        return keys;
    }

    private static void ping(EspPlain wire) throws Exception {
        wire.send(7, EspProto.EMPTY);
        assertEquals(8, wire.read().type);
    }
}
