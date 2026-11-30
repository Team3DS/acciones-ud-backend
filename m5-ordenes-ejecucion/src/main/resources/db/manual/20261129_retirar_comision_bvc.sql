-- Manual, user-authorized retirement of the inherited BVC commission, not a Flyway migration.
-- Before execution, independently verify catalogo_db has no mercado.codigo='BVC'.
-- The guarded executor then sets app.bvc_catalog_verified_absent='true' for this connection.
-- Preserve the row and all references; never delete or rewrite historical orders.
BEGIN;
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '15s';
LOCK TABLE configuracion_comision IN SHARE ROW EXCLUSIVE MODE;
LOCK TABLE orden IN SHARE MODE;
DO $retire_bvc$
DECLARE
    existing configuracion_comision%ROWTYPE;
    note CONSTANT text := 'Retirada operativa autorizada por el usuario el 2026-11-29: BVC fuera del catalogo actual; BVC_RETIREMENT_20261129';
BEGIN
    IF current_setting('app.bvc_catalog_verified_absent', true) IS DISTINCT FROM 'true' THEN
        RAISE EXCEPTION 'Independent BVC catalog absence verification is required';
    END IF;
    SELECT * INTO STRICT existing FROM configuracion_comision WHERE id=3 FOR UPDATE;
    IF existing.mercado_codigo<>'BVC' OR existing.porcentaje<>0.0050
       OR existing.vigente_desde<>TIMESTAMPTZ '2026-01-01 00:00:00+00'
       OR existing.creado_por_usuario_id IS NOT NULL
       OR existing.motivo NOT IN ('Comision base BVC 0.50%', 'Comision base BVC 0.50%; ' || note) THEN
        RAISE EXCEPTION 'Exact inherited BVC commission identity guard rejected';
    END IF;
    IF EXISTS (SELECT 1 FROM orden o JOIN configuracion_comision c ON c.id=o.configuracion_comision_id
               WHERE o.configuracion_comision_id=3 OR c.mercado_codigo='BVC')
       OR EXISTS (SELECT 1 FROM configuracion_comision WHERE mercado_codigo='BVC' AND id<>3) THEN
        RAISE EXCEPTION 'BVC references or additional configurations require review';
    END IF;
    IF existing.vigente_hasta IS NULL THEN
        IF existing.motivo<>'Comision base BVC 0.50%' THEN
            RAISE EXCEPTION 'Unexpected unclosed BVC retirement marker';
        END IF;
        UPDATE configuracion_comision
        SET vigente_hasta=CURRENT_TIMESTAMP, motivo=motivo || '; ' || note
        WHERE id=3;
    ELSIF existing.vigente_hasta>CURRENT_TIMESTAMP OR existing.motivo<>'Comision base BVC 0.50%; ' || note THEN
        RAISE EXCEPTION 'BVC was modified outside this retirement operation';
    END IF;
END;
$retire_bvc$;
COMMIT;
