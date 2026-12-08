package top.lyyweb.cloverlink;

import static org.junit.Assert.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import org.junit.Test;

public class EspPlainTest {
    private EspPlain reader(byte[] bytes) {
        return new EspPlain(new DataInputStream(new ByteArrayInputStream(bytes)), null);
    }
    @Test public void frameHasIndicatorAndTwoVarints() throws Exception {
        byte[] payload = new byte[130];
        payload[129] = 42;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        new EspPlain(null, new DataOutputStream(bytes)).send(150, payload);
        byte[] wire = bytes.toByteArray();
        assertArrayEquals(new byte[]{0, (byte) 0x82, 1, (byte) 0x96, 1}, java.util.Arrays.copyOf(wire, 5));
        EspTransport.Packet packet = reader(wire).read();
        assertEquals(150, packet.type);
        assertArrayEquals(payload, packet.bytes);
    }
    @Test public void emptyPacketDoesNotConsumeNextFrame() throws Exception {
        EspPlain wire = reader(new byte[]{0, 0, 7, 0, 1, 1, 42});
        assertEquals(7, wire.read().type);
        assertArrayEquals(new byte[]{42}, wire.read().bytes);
    }
    @Test public void rejectsNoiseOversizedAndUnterminatedFrames() {
        for (byte[] bad : new byte[][]{{1, 0, 0}, {0, (byte) 0x81, (byte) 0x80, 1, 1}, {0, (byte) 0x80, (byte) 0x80, (byte) 0x80, 1}})
            assertThrows(IOException.class, () -> reader(bad).read());
    }
}
