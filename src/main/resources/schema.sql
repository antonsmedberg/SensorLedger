CREATE TABLE IF NOT EXISTS readings (
    asset_id BIGINT NOT NULL CHECK (asset_id BETWEEN 1 AND 4294967295),
    seq_no BIGINT NOT NULL CHECK (seq_no BETWEEN 0 AND 4294967295),
    observed_ms BIGINT NOT NULL CHECK (observed_ms BETWEEN 0 AND 253402300799999),
    temp_centi_c SMALLINT NOT NULL,
    vibration_um_s INTEGER NOT NULL CHECK (vibration_um_s BETWEEN 0 AND 65535),
    PRIMARY KEY (asset_id, seq_no)
);
