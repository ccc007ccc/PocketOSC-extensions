package io.pocketosc.extensions;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/** Versioned, length-prefixed LAN extension transport shared by PocketOSC and providers. */
public final class LanExtensionWire {
    public static final int MAGIC = 0x504f5845; // POXE
    public static final int PROTOCOL_VERSION = 1;
    public static final int MAX_PACKET_BYTES = 128 * 1024;

    private LanExtensionWire() { }

    public static void writeHandshake(DataOutputStream output, String extensionId, int apiVersion) throws IOException {
        output.writeInt(MAGIC);
        output.writeInt(PROTOCOL_VERSION);
        output.writeInt(apiVersion);
        writeString(output, extensionId, 96);
        output.flush();
    }

    public static Handshake readHandshake(DataInputStream input) throws IOException {
        if (input.readInt() != MAGIC) throw new IOException("Invalid LAN extension magic");
        if (input.readInt() != PROTOCOL_VERSION) throw new IOException("Unsupported LAN extension protocol version");
        int apiVersion = input.readInt();
        if (apiVersion <= 0) throw new IOException("Invalid LAN extension API version");
        return new Handshake(apiVersion, readString(input, 96));
    }

    public static void write(DataOutputStream output, int type, byte[] payload) throws IOException {
        if (type < 1 || type > 255) throw new IOException("Invalid extension packet type");
        if (payload.length + 1 > MAX_PACKET_BYTES) throw new IOException("Extension packet is too large");
        output.writeInt(payload.length + 1);
        output.writeByte(type);
        output.write(payload);
        output.flush();
    }

    public static Packet read(DataInputStream input) throws IOException {
        int length = input.readInt();
        if (length < 1 || length > MAX_PACKET_BYTES) throw new IOException("Invalid extension packet size");
        int type = input.readUnsignedByte();
        byte[] payload = new byte[length - 1];
        input.readFully(payload);
        return new Packet(type, payload);
    }

    public static void writeString(DataOutputStream output, String value, int maxChars) throws IOException {
        if (maxChars < 0 || value.length() > maxChars) throw new IOException("Extension string is too long");
        byte[] bytes;
        try {
            ByteBuffer encoded = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(value));
            bytes = new byte[encoded.remaining()];
            encoded.get(bytes);
        } catch (CharacterCodingException error) {
            throw new IOException("Extension string is not valid Unicode", error);
        }
        if ((long) bytes.length > (long) maxChars * 4L) throw new IOException("Extension string is too large");
        output.writeInt(bytes.length);
        output.write(bytes);
    }

    public static String readString(DataInputStream input, int maxChars) throws IOException {
        if (maxChars < 0) throw new IOException("Invalid extension string limit");
        int size = input.readInt();
        if (size < 0 || (long) size > (long) maxChars * 4L) throw new IOException("Invalid extension string size");
        byte[] bytes = new byte[size];
        input.readFully(bytes);
        try {
            String value = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
            if (value.length() > maxChars) throw new IOException("Extension string is too long");
            return value;
        } catch (CharacterCodingException error) {
            throw new IOException("Extension string is not valid UTF-8", error);
        }
    }

    public static void writeNullableString(DataOutputStream output, String value, int maxChars) throws IOException {
        output.writeBoolean(value != null);
        if (value != null) writeString(output, value, maxChars);
    }

    public static String readNullableString(DataInputStream input, int maxChars) throws IOException {
        return input.readBoolean() ? readString(input, maxChars) : null;
    }

    public record Handshake(int apiVersion, String extensionId) { }

    public record Packet(int type, byte[] payload) { }
}
