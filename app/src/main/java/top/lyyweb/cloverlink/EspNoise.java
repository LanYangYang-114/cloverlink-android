package top.lyyweb.cloverlink;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.bouncycastle.crypto.InvalidCipherTextException;
import org.bouncycastle.crypto.modes.ChaCha20Poly1305;
import org.bouncycastle.crypto.params.AEADParameters;
import org.bouncycastle.crypto.params.KeyParameter;
import org.bouncycastle.math.ec.rfc7748.X25519;

/** ESPHome server-side Noise_NNpsk0_25519_ChaChaPoly_SHA256. No plaintext fallback. */
final class EspNoise implements EspTransport {
    private static final byte[] EMPTY = EspProto.EMPTY;
    private static final byte[] NAME = ascii("Noise_NNpsk0_25519_ChaChaPoly_SHA256");
    private static final SecureRandom RANDOM = new SecureRandom();
    private final DataInputStream in;
    private final DataOutputStream out;
    private byte[] readKey, writeKey;
    private long readNonce, writeNonce;

    EspNoise(Socket socket) throws IOException {
        in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
    }
    void handshake(byte[] psk, String node, String mac) throws IOException, GeneralSecurityException {
        int indicator = in.readUnsignedByte();
        if (indicator != 1) {
            // A keyless HA setup probe needs a Noise indicator to open the key-entry form.
            writeFrame(ascii("\1Bad indicator byte"));
            throw new IOException("Expected ESPHome Noise framing");
        }
        byte[] hello = frameBody(128);
        String compactMac = mac.replace(":", "").toLowerCase(Locale.ROOT);
        writeFrame(ascii("\1" + node + "\0" + compactMac + "\0"));
        byte[] request = frame(128);
        if (request.length != 49 || request[0] != 0) throw new IOException("Invalid Noise handshake");
        byte[] ck = digest(NAME), h = digest(ck, ascii("NoiseAPIInit"), be16(hello.length), hello);
        byte[][] mix = kdf(ck, psk, 3);
        ck = mix[0]; h = digest(h, mix[1]);
        byte[] remote = Arrays.copyOfRange(request, 1, 33);
        h = digest(h, remote);
        mix = kdf(ck, remote, 2);
        ck = mix[0];
        byte[] tag = Arrays.copyOfRange(request, 33, request.length);
        try { aead(false, mix[1], 0, h, tag); }
        catch (GeneralSecurityException e) {
            writeFrame(ascii("\1Handshake MAC failure"));
            throw e;
        }
        h = digest(h, tag);
        byte[] secret = new byte[32], publicKey = new byte[32], shared = new byte[32];
        try {
            RANDOM.nextBytes(secret);
            X25519.scalarMultBase(secret, 0, publicKey, 0);
            h = digest(h, publicKey);
            ck = kdf(ck, publicKey, 2)[0];
            if (!X25519.calculateAgreement(secret, 0, remote, 0, shared, 0)) throw new GeneralSecurityException("Invalid public key");
            mix = kdf(ck, shared, 2);
            byte[] responseTag = aead(true, mix[1], 0, h, EMPTY);
            byte[] response = new byte[49];
            System.arraycopy(publicKey, 0, response, 1, 32);
            System.arraycopy(responseTag, 0, response, 33, 16);
            byte[][] transport = kdf(mix[0], EMPTY, 2);
            readKey = transport[0]; writeKey = transport[1];
            writeFrame(response);
        } finally { Arrays.fill(secret, (byte) 0); Arrays.fill(shared, (byte) 0); }
    }
    @Override public Packet read() throws IOException, GeneralSecurityException {
        if (readNonce == -1) throw new IOException("Receive nonce exhausted");
        byte[] data = aead(false, readKey, readNonce++, EMPTY, frame(16404));
        if (data.length < 4 || ushort(data, 2) != data.length - 4) throw new IOException("Invalid ESPHome packet size");
        return new Packet(ushort(data, 0), Arrays.copyOfRange(data, 4, data.length));
    }
    @Override public synchronized void send(int type, byte[] payload) throws IOException, GeneralSecurityException {
        if (writeNonce == -1 || payload.length > 65515) throw new IOException("Invalid transmit packet");
        byte[] message = new byte[payload.length + 4];
        message[0] = (byte) (type >>> 8); message[1] = (byte) type;
        message[2] = (byte) (payload.length >>> 8); message[3] = (byte) payload.length;
        System.arraycopy(payload, 0, message, 4, payload.length);
        writeFrame(aead(true, writeKey, writeNonce++, EMPTY, message));
    }
    private byte[] frame(int limit) throws IOException {
        if (in.readUnsignedByte() != 1) throw new IOException("Expected ESPHome Noise framing");
        return frameBody(limit);
    }
    private byte[] frameBody(int limit) throws IOException {
        int size = in.readUnsignedShort();
        if (size > limit) throw new IOException("ESPHome frame too large");
        byte[] data = new byte[size];
        in.readFully(data);
        return data;
    }
    private void writeFrame(byte[] data) throws IOException {
        out.writeByte(1); out.writeShort(data.length); out.write(data); out.flush();
    }
    private static byte[] aead(boolean encrypt, byte[] key, long nonce, byte[] ad, byte[] input) throws GeneralSecurityException {
        byte[] iv = new byte[12];
        for (int i = 0; i < 8; i++) iv[4 + i] = (byte) (nonce >>> (8 * i));
        ChaCha20Poly1305 cipher = new ChaCha20Poly1305();
        try {
            cipher.init(encrypt, new AEADParameters(new KeyParameter(key), 128, iv, ad));
            byte[] result = new byte[cipher.getOutputSize(input.length)];
            int n = cipher.processBytes(input, 0, input.length, result, 0);
            cipher.doFinal(result, n);
            return result;
        } catch (InvalidCipherTextException e) { throw new GeneralSecurityException("Invalid Noise tag", e); }
    }
    private static byte[][] kdf(byte[] ck, byte[] value, int count) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(ck, "HmacSHA256"));
        byte[] temp = mac.doFinal(value);
        mac.init(new SecretKeySpec(temp, "HmacSHA256"));
        byte[][] outputs = new byte[count][];
        for (int i = 0; i < count; i++) {
            if (i != 0) mac.update(outputs[i - 1]);
            mac.update((byte) (i + 1));
            outputs[i] = mac.doFinal();
        }
        Arrays.fill(temp, (byte) 0);
        return outputs;
    }
    private static byte[] digest(byte[]... parts) throws GeneralSecurityException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (byte[] part : parts) digest.update(part);
        return digest.digest();
    }
    private static byte[] be16(int value) { return new byte[]{(byte) (value >>> 8), (byte) value}; }
    private static int ushort(byte[] data, int at) { return ((data[at] & 255) << 8) | (data[at + 1] & 255); }
    private static byte[] ascii(String value) { return value.getBytes(StandardCharsets.US_ASCII); }
}
