package eu.smedberg.sensorledger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static eu.smedberg.sensorledger.TestFrames.encode;
import static eu.smedberg.sensorledger.TestFrames.sample;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReadingTest {
    @Test
    void matchesSensorReferenceFrame() {
        var frame = TestFrames.reference();
        assertEquals(new Reading(42, 7, 1_797_854_400_000L, -1250, 3120), Reading.decode(frame));
    }

    @Test
    void decodesUnsignedFieldsWithoutSignExtension() {
        var bytes = encode(sample(0xffff_ffffL, 0xffff_ffffL, 65535));
        assertEquals(new Reading(4_294_967_295L, 4_294_967_295L, 1_797_854_400_000L, -1250, 65535),
                     Reading.decode(bytes));
    }

    @Test
    void rejectsEverySingleBitCorruption() {
        for (int bit = 0; bit < Reading.SIZE * 8; bit++) {
            byte[] frame = TestFrames.reference();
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
        var bytes = encode(sample(0, 1, 2));
        assertThrows(Reading.InvalidFrame.class, () -> Reading.decode(bytes));
        for (int offset : new int[]{0, 2, 3, 12}) {
            var invalid = encode(sample(1, 2, 3));
            invalid[offset] = (byte) 0xff;
            TestFrames.seal(invalid);
            assertThrows(Reading.InvalidFrame.class, () -> Reading.decode(invalid));
        }
    }
}
