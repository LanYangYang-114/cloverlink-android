package top.lyyweb.cloverlink;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;

/** ESPHome's unencrypted framing: indicator, payload length varint, type varint, payload. */
final class EspPlain implements EspTransport {
    private final DataInputStream in;
    private final DataOutputStream out;
    EspPlain(Socket socket) throws IOException {
        this(new DataInputStream(new BufferedInputStream(socket.getInputStream())),
                new DataOutputStream(new BufferedOutputStream(socket.getOutputStream())));
    }
    EspPlain(DataInputStream in, DataOutputStream out) { this.in = in; this.out = out; }
    @Override public Packet read() throws IOException {
        if (in.readUnsignedByte() != 0) throw new IOException("Expected ESPHome plaintext framing");
        int size = readBoundedVarint(16384);
        int type = readBoundedVarint(65535);
        byte[] payload = new byte[size];
        in.readFully(payload);
        return new Packet(type, payload);
    }
    @Override public synchronized void send(int type, byte[] payload) throws IOException {
        if (type < 0 || type > 65535 || payload.length > 65515) throw new IOException("Invalid ESPHome packet");
        out.writeByte(0);
        writeVarint(payload.length);
        writeVarint(type);
        out.write(payload);
        out.flush();
    }
    private int readBoundedVarint(int limit) throws IOException {
        int value = 0;
        for (int shift = 0; shift <= 14; shift += 7) {
            int b = in.readUnsignedByte();
            value |= (b & 127) << shift;
            if (value > limit) break;
            if ((b & 128) == 0) return value;
        }
        throw new IOException("Invalid ESPHome varint");
    }
    private void writeVarint(int value) throws IOException {
        while (value >= 128) { out.writeByte((value & 127) | 128); value >>>= 7; }
        out.writeByte(value);
    }
}
