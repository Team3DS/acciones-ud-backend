-- Run once against identidad_db before publishing the matching M1 artifact.
-- This additive index is compatible with the previous M1 artifact during rollback.
BEGIN;
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';
LOCK TABLE usuario IN SHARE ROW EXCLUSIVE MODE;
DO $guard$
BEGIN
    IF EXISTS (SELECT numero_documento_hash FROM usuario
               GROUP BY numero_documento_hash HAVING count(*) > 1) THEN
        RAISE EXCEPTION 'Existing duplicate documents require review; no account was modified';
    END IF;
END;
$guard$;
CREATE UNIQUE INDEX IF NOT EXISTS ux_usuario_numero_documento_hash ON usuario(numero_documento_hash);
DO $guard$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_index i
        WHERE i.indexrelid = to_regclass('ux_usuario_numero_documento_hash')
          AND i.indrelid = 'usuario'::regclass
          AND i.indisunique AND i.indisvalid
          AND i.indnatts = 1 AND i.indnkeyatts = 1
          AND i.indpred IS NULL AND i.indexprs IS NULL
          AND i.indkey[0] = (SELECT attnum FROM pg_attribute
                            WHERE attrelid = 'usuario'::regclass
                              AND attname = 'numero_documento_hash' AND NOT attisdropped)
    ) THEN
        RAISE EXCEPTION 'Document uniqueness index validation failed';
    END IF;
END;
$guard$;
COMMIT;
