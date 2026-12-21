package eu.smedberg.sensorledger;

import java.nio.ByteBuffer;
import java.util.zip.CRC32C;

/** Version 1 of the MineRelay wire format, in network byte order. */
record Reading(long assetId, long sequence, long observedAtMs, int temperatureCentiC, int vibrationUmPerS) {
    static final int SIZE = 28;
    private static final int HEADER = 0x4D520100; // MR, version 1, no flags

    static Reading decode(byte[] frame) {
        if (frame.length != SIZE) {
            throw new InvalidFrame();
        }
        var input = ByteBuffer.wrap(frame);
        var checksum = new CRC32C();
        checksum.update(frame, 0, SIZE - Integer.BYTES);
        if (input.getInt() != HEADER || input.getInt(SIZE - Integer.BYTES) != (int) checksum.getValue()) {
            throw new InvalidFrame();
        }

        long asset = Integer.toUnsignedLong(input.getInt());
        long sequence = Integer.toUnsignedLong(input.getInt());
        long timestamp = input.getLong();
        if (asset == 0 || timestamp < 0 || timestamp > 253_402_300_799_999L) {
            throw new InvalidFrame();
        }
        return new Reading(asset, sequence, timestamp, input.getShort(), Short.toUnsignedInt(input.getShort()));
    }

    static final class InvalidFrame extends IllegalArgumentException {}
}
