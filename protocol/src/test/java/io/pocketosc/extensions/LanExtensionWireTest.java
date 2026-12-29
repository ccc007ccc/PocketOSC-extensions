package io.pocketosc.extensions;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import org.junit.Test;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class LanExtensionWireTest {
    @Test public void handshakePacketAndUtf8StringsRoundTrip() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(bytes)) {
            LanExtensionWire.writeHandshake(output, "org.example.lan", ExtensionServiceProtocol.API_VERSION);
            LanExtensionWire.write(output, ExtensionServiceProtocol.TRANSLATE, new byte[] {1, 2, 3});
            LanExtensionWire.writeString(output, "早上好", 64);
            LanExtensionWire.writeNullableString(output, null, 64);
        }

        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            LanExtensionWire.Handshake handshake = LanExtensionWire.readHandshake(input);
            assertEquals(ExtensionServiceProtocol.API_VERSION, handshake.apiVersion());
            assertEquals("org.example.lan", handshake.extensionId());
            LanExtensionWire.Packet packet = LanExtensionWire.read(input);
            assertEquals(ExtensionServiceProtocol.TRANSLATE, packet.type());
            assertArrayEquals(new byte[] {1, 2, 3}, packet.payload());
            assertEquals("早上好", LanExtensionWire.readString(input, 64));
            assertEquals(null, LanExtensionWire.readNullableString(input, 64));
        }
    }

    @Test(expected = IOException.class)
    public void rejectsPacketsLargerThanTheSharedLimit() throws Exception {
        LanExtensionWire.write(new DataOutputStream(new ByteArrayOutputStream()), 1,
                new byte[LanExtensionWire.MAX_PACKET_BYTES]);
    }

    @Test(expected = IOException.class)
    public void rejectsMalformedUtf8() throws Exception {
        byte[] malformed = {0, 0, 0, 1, (byte) 0xc3};
        LanExtensionWire.readString(new DataInputStream(new ByteArrayInputStream(malformed)), 8);
    }
}
