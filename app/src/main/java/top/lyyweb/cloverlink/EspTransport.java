package top.lyyweb.cloverlink;

import java.io.IOException;
import java.security.GeneralSecurityException;

interface EspTransport {
    final class Packet {
        final int type;
        final byte[] bytes;
        Packet(int type, byte[] bytes) { this.type = type; this.bytes = bytes; }
    }
    Packet read() throws IOException, GeneralSecurityException;
    void send(int type, byte[] payload) throws IOException, GeneralSecurityException;
}
