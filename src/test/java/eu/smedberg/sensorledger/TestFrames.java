package eu.smedberg.sensorledger;

import java.nio.ByteBuffer;
import java.util.HexFormat;
import java.util.zip.CRC32C;

/** Keep the C reference bytes independent of the Java decoder. */
final class TestFrames {
    private TestFrames() {}

    static byte[] reference() {
        return HexFormat.of().parseHex("4d5201000000002a00000007000001a298790e00fb1e0c30a4c0bcdd");
    }

    static Reading sample(long asset, long sequence, int vibration) {
        return new Reading(asset, sequence, 1_797_854_400_000L, -1250, vibration);
    }

    static byte[] encode(Reading reading) {
        var frame = ByteBuffer.allocate(28)
                .putInt(0x4d520100)
                .putInt((int) reading.assetId())
                .putInt((int) reading.sequence())
                .putLong(reading.observedAtMs())
                .putShort((short) reading.temperatureCentiC())
                .putShort((short) reading.vibrationUmPerS())
                .array();
        seal(frame);
        return frame;
    }

    static void seal(byte[] bytes) {
        var crc = new CRC32C();
        crc.update(bytes, 0, 24);
        ByteBuffer.wrap(bytes).putInt(24, (int) crc.getValue());
    }
}
