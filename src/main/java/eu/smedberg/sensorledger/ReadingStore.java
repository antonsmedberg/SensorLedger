package eu.smedberg.sensorledger;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ReadingStore {
    enum Outcome { CREATED, REPLAY, CONFLICT }

    private final JdbcClient db;

    ReadingStore(JdbcClient db) {
        this.db = db;
    }

    Outcome append(Reading reading) {
        // Insert first so simultaneous requests compete on the database key.
        try {
            db.sql("""
                    INSERT INTO readings (asset_id, seq_no, observed_ms, temp_centi_c, vibration_um_s)
                    VALUES (?, ?, ?, ?, ?)
                    """)
                .params(reading.assetId(), reading.sequence(), reading.observedAtMs(),
                        reading.temperatureCentiC(), reading.vibrationUmPerS())
                .update();
            return Outcome.CREATED;
        } catch (DuplicateKeyException duplicate) {
            var stored = find(reading.assetId(), reading.sequence()).orElseThrow(() -> duplicate);
            return stored.equals(reading) ? Outcome.REPLAY : Outcome.CONFLICT;
        }
    }

    Optional<Reading> find(long asset, long sequence) {
        return db.sql("""
                SELECT asset_id, seq_no, observed_ms, temp_centi_c, vibration_um_s
                FROM readings WHERE asset_id = ? AND seq_no = ?
                """)
            .params(asset, sequence)
            .query(ReadingStore::map)
            .optional();
    }

    Optional<Reading> latest(long asset) {
        return db.sql("""
                SELECT asset_id, seq_no, observed_ms, temp_centi_c, vibration_um_s
                FROM readings WHERE asset_id = ?
                ORDER BY seq_no DESC FETCH FIRST ROW ONLY
                """)
            .param(asset)
            .query(ReadingStore::map)
            .optional();
    }

    private static Reading map(ResultSet row, int index) throws SQLException {
        return new Reading(row.getLong("asset_id"), row.getLong("seq_no"), row.getLong("observed_ms"),
                row.getInt("temp_centi_c"), row.getInt("vibration_um_s"));
    }
}
