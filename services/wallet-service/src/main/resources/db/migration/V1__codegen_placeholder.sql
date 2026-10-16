-- Placeholder that exercises the jOOQ codegen pipeline (#5).
-- Replace it with the M1 schema from the DB design session (#6).
CREATE TABLE codegen_placeholder (
    id    bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    label text NOT NULL CONSTRAINT ck_codegen_placeholder_label_not_blank CHECK (btrim(label) <> '')
);

GRANT SELECT, INSERT ON codegen_placeholder TO wallet_app;
