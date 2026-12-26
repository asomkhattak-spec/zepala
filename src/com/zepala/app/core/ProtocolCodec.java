package com.zepala.app.core;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

/**
 * Compact binary framing protocol for Zepala Wi-Fi & Bluetooth sockets.
 *
 * Frame layout:
 *   [magic: 2B ('Z','P')]
 *   [version: 1B (0x01)]
 *   [type: 1B]
 *   [fileId: 4B]
 *   [chunkIndex: 4B]
 *   [payloadLen: 4B]
 *   [crc32: 4B]
 *   [payload: payloadLen bytes]
 */
public final class ProtocolCodec {

    public static final byte MAGIC_0 = 'Z';
    public static final byte MAGIC_1 = 'P';
    public static final byte VERSION = 0x01;
    public static final int HEADER_SIZE = 20;
    public static final int MAX_PAYLOAD_BYTES = 2 * 1024 * 1024;

    public static final byte MSG_HELLO_KEY = 0x01;
    public static final byte MSG_PING = 0x02;
    public static final byte MSG_PONG = 0x03;
    public static final byte MSG_ECHO_PROBE = 0x04;
    public static final byte MSG_ECHO_REPLY = 0x05;
    public static final byte MSG_STORAGE_QUERY = 0x06;
    public static final byte MSG_STORAGE_REPLY = 0x07;
    public static final byte MSG_MANIFEST = 0x10;
    public static final byte MSG_MANIFEST_ACK = 0x11;
    public static final byte MSG_DATA_CHUNK = 0x20;
    public static final byte MSG_CHUNK_ACK = 0x21;
    public static final byte MSG_FALLBACK_BT = 0x30;
    public static final byte MSG_FILE_DONE = 0x40;
    public static final byte MSG_FILE_VERIFIED = 0x41;

    private ProtocolCodec() {}

    public static final class Frame {
        public final byte type;
        public final int fileId;
        public final int chunkIndex;
        public final long crc32;
        public final byte[] payload;

        public Frame(byte type, int fileId, int chunkIndex, long crc32, byte[] payload) {
            this.type = type;
            this.fileId = fileId;
            this.chunkIndex = chunkIndex;
            this.crc32 = crc32;
            this.payload = payload;
        }

        public String payloadUtf8() {
            return new String(payload, StandardCharsets.UTF_8);
        }
    }

    public static long computeCrc32(byte[] data, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(data, offset, length);
        return crc.getValue();
    }

    public static void writeFrame(
            DataOutputStream out,
            byte type,
            int fileId,
            int chunkIndex,
            byte[] payload
    ) throws IOException {
        byte[] body = payload == null ? new byte[0] : payload;
        if (body.length > MAX_PAYLOAD_BYTES) {
            throw new IOException("Payload exceeds max frame size: " + body.length);
        }
        long crc = computeCrc32(body, 0, body.length);
        synchronized (out) {
            out.writeByte(MAGIC_0);
            out.writeByte(MAGIC_1);
            out.writeByte(VERSION);
            out.writeByte(type);
            out.writeInt(fileId);
            out.writeInt(chunkIndex);
            out.writeInt(body.length);
            out.writeInt((int) crc);
            if (body.length > 0) {
                out.write(body);
            }
            out.flush();
        }
    }

    public static void writeTextFrame(DataOutputStream out, byte type, int fileId, String text) throws IOException {
        writeFrame(out, type, fileId, 0, text.getBytes(StandardCharsets.UTF_8));
    }

    public static Frame readFrame(DataInputStream in) throws IOException {
        int m0 = in.read();
        if (m0 < 0) {
            throw new EOFException("Stream closed");
        }
        int m1 = in.readUnsignedByte();
        if (m0 != (MAGIC_0 & 0xFF) || m1 != (MAGIC_1 & 0xFF)) {
            throw new IOException("Invalid Zepala frame magic");
        }
        int version = in.readUnsignedByte();
        if (version != (VERSION & 0xFF)) {
            throw new IOException("Unsupported protocol version: " + version);
        }
        byte type = in.readByte();
        int fileId = in.readInt();
        int chunkIndex = in.readInt();
        int len = in.readInt();
        long expectedCrc = in.readInt() & 0xFFFFFFFFL;
        if (len < 0 || len > MAX_PAYLOAD_BYTES) {
            throw new IOException("Invalid payload length: " + len);
        }
        byte[] payload = new byte[len];
        if (len > 0) {
            in.readFully(payload);
        }
        long actualCrc = computeCrc32(payload, 0, payload.length);
        if (actualCrc != expectedCrc) {
            throw new IOException("CRC32 mismatch on chunk " + chunkIndex);
        }
        return new Frame(type, fileId, chunkIndex, expectedCrc, payload);
    }
}
