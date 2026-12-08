package top.lyyweb.cloverlink;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** The subset of protobuf wire types used by our ESPHome API messages. */
final class EspProto {
    static final byte[] EMPTY = new byte[0];
    static final class Out {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final CodedOutputStream proto = CodedOutputStream.newInstance(buffer);
        Out int32(int field, int value) throws IOException { proto.writeUInt32(field, value); return this; }
        Out key(int field, int value) throws IOException { proto.writeFixed32(field, value); return this; }
        Out bool(int field, boolean value) throws IOException { if (value) proto.writeBool(field, true); return this; }
        Out decimal(int field, double value) throws IOException { proto.writeFloat(field, (float) value); return this; }
        Out text(int field, String value) throws IOException { if (!value.isEmpty()) proto.writeString(field, value); return this; }

        byte[] finish() throws IOException { proto.flush(); return buffer.toByteArray(); }
    }
    static final class In {
        private final Map<Integer, Integer> numeric = new HashMap<>();
        private final Map<Integer, String> text = new HashMap<>();
        In(byte[] payload, int... textFields) throws IOException {
            CodedInputStream p = CodedInputStream.newInstance(payload);
            p.setRecursionLimit(6);
            int tag;
            while ((tag = p.readTag()) != 0) {
                int field = tag >>> 3;
                switch (tag & 7) {
                    case 0: numeric.put(field, p.readUInt32()); break;
                    case 5: numeric.put(field, p.readFixed32()); break;
                    case 2:
                        boolean read = false;
                        for (int requested : textFields) if (requested == field) { read = true; break; }
                        if (read) text.put(field, p.readStringRequireUtf8()); else p.skipField(tag);
                        break;
                    // No groups in the ESPHome schema. Reject instead of accepting an unexpected message shape.
                    case 1: p.skipField(tag); break;
                    default: throw new IOException("Unsupported protobuf wire type");
                }
            }
        }
        int int32(int field) { Integer value = numeric.get(field); return value == null ? 0 : value; }
        boolean bool(int field) { return int32(field) != 0; }
        float decimal(int field) { return Float.intBitsToFloat(int32(field)); }
        String text(int field) { String value = text.get(field); return value == null ? "" : value; }
    }
}
