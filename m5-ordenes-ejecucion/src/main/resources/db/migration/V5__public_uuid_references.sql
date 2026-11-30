-- RFC 9562 section 5.7: 48-bit Unix milliseconds, version 7, 74 random bits.
-- PostgreSQL gen_random_uuid() supplies CSPRNG randomness and the RFC variant.
-- Identifiers are not authentication tokens or encryption keys.
CREATE OR REPLACE FUNCTION public_uuid_v7() RETURNS uuid
LANGUAGE sql VOLATILE PARALLEL UNSAFE
AS $$
    SELECT (lpad(to_hex(floor(extract(epoch FROM clock_timestamp()) * 1000)::bigint), 12, '0')
            || '7' || substr(replace(gen_random_uuid()::text, '-', ''), 14))::uuid;
$$;
ALTER TABLE orden ADD COLUMN public_id uuid NOT NULL DEFAULT public_uuid_v7();
ALTER TABLE orden ADD CONSTRAINT uq_orden_public_id UNIQUE(public_id), ADD CONSTRAINT ck_orden_public_id_v7 CHECK(substring(public_id::text,15,1)='7' AND substring(public_id::text,20,1) IN('8','9','a','b'));
ALTER TABLE ejecucion_orden ADD COLUMN public_id uuid NOT NULL DEFAULT public_uuid_v7();
ALTER TABLE ejecucion_orden ADD CONSTRAINT uq_ejecucion_public_id UNIQUE(public_id), ADD CONSTRAINT ck_ejecucion_public_id_v7 CHECK(substring(public_id::text,15,1)='7' AND substring(public_id::text,20,1) IN('8','9','a','b'));
ALTER TABLE historial_estado_orden ADD COLUMN public_id uuid NOT NULL DEFAULT public_uuid_v7();
ALTER TABLE historial_estado_orden ADD CONSTRAINT uq_historial_orden_public_id UNIQUE(public_id), ADD CONSTRAINT ck_historial_orden_public_id_v7 CHECK(substring(public_id::text,15,1)='7' AND substring(public_id::text,20,1) IN('8','9','a','b'));