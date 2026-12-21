package eu.smedberg.sensorledger;

import java.nio.ByteBuffer;
import java.util.HexFormat;
import java.util.zip.CRC32C;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class ReadingTest {
    static final String VECTOR = "4d5201000000002a00000007000001a298790e00fb1e0c30a4c0bcdd";

    @Test
    void matchesSensorReferenceFrame() {
        var frame = HexFormat.of().parseHex(VECTOR);
        assertEquals(new Reading(42, 7, 1797854400000L, -1250, 3120), Reading.decode(frame));
    }

    @Test
    void decodesUnsignedFieldsWithoutSignExtension() {
        var bytes = encode(0xffff_ffffL, 0xffff_ffffL, 65535);
        assertEquals(new Reading(4294967295L, 4294967295L, 1797854400000L, -1250, 65535),
                     Reading.decode(bytes));
    }

    @Test
    void rejectsEverySingleBitCorruption() {
        for (int bit = 0; bit < Reading.SIZE * 8; bit++) {
            byte[] frame = HexFormat.of().parseHex(VECTOR);
            frame[bit / 8] ^= (byte) (1 << (bit % 8));
            assertThrows(Reading.InvalidFrame.class, () -> Reading.decode(frame), "bit " + bit);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 24, 27, 29, 1024})
    void rejectsWrongLength(int length) {
        assertThrows(Reading.InvalidFrame.class, () -> Reading.decode(new byte[length]));
    }

    @Test
    void rejectsInvalidFieldsEvenWhenChecksumMatches() {
        var bytes = encode(0, 1, 2);
        assertThrows(Reading.InvalidFrame.class, () -> Reading.decode(bytes));
        for (int offset : new int[]{0, 2, 3, 12}) {
            var invalid = encode(1, 2, 3);
            invalid[offset] = (byte) 0xff;
            seal(invalid);
            assertThrows(Reading.InvalidFrame.class, () -> Reading.decode(invalid));
        }
    }

    static byte[] encode(long asset, long sequence, int vibration) {
        byte[] frame = ByteBuffer.allocate(28).putInt(0x4d520100).putInt((int) asset)
                .putInt((int) sequence).putLong(1797854400000L)
                .putShort((short) -1250).putShort((short) vibration).array();
        seal(frame);
        return frame;
    }

    private static void seal(byte[] bytes) {
        var crc = new CRC32C();
        crc.update(bytes, 0, 24);
        ByteBuffer.wrap(bytes).putInt(24, (int) crc.getValue());
    }
}
