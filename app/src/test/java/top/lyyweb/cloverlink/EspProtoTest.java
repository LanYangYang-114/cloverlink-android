package top.lyyweb.cloverlink;

import static org.junit.Assert.*;
import org.junit.Test;

public class EspProtoTest {
    @Test public void commandFieldsUseEspHomeWireTypes() throws Exception {
        byte[] wire = new EspProto.Out().key(1, 0x12345678).bool(4, true).decimal(5, 0.75)
                .bool(6, true).text(7, "http://example.com/clip.mp3").finish();
        EspProto.In in = new EspProto.In(wire, 7);
        assertEquals(0x12345678, in.int32(1));
        assertTrue(in.bool(4));
        assertEquals(.75, in.decimal(5), 0);
        assertTrue(in.bool(6));
        assertEquals("http://example.com/clip.mp3", in.text(7));
    }
    @Test public void missingBooleanAndPlayEnumUseProto3Defaults() throws Exception {
        EspProto.In in = new EspProto.In(new EspProto.Out().key(1, 11).bool(2, true).finish());
        assertTrue(in.bool(2));
        assertEquals(0, in.int32(3));
        assertFalse(in.bool(6));
    }
}
