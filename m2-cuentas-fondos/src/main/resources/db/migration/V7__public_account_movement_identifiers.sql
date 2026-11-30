-- RFC 9562 section 5.7: 48-bit Unix milliseconds and 74 random bits.
CREATE OR REPLACE FUNCTION public_uuid_v7() RETURNS uuid
LANGUAGE sql VOLATILE PARALLEL UNSAFE
AS $$
    SELECT (lpad(to_hex(floor(extract(epoch FROM clock_timestamp()) * 1000)::bigint), 12, '0')
            || '7' || substr(replace(gen_random_uuid()::text, '-', ''), 14))::uuid;
$$;

ALTER TABLE cuenta ADD COLUMN public_id uuid NOT NULL DEFAULT public_uuid_v7();
ALTER TABLE cuenta ADD CONSTRAINT uk_cuenta_public_id UNIQUE(public_id);
ALTER TABLE cuenta ADD CONSTRAINT ck_cuenta_public_id_v7 CHECK(
    substring(public_id::text,15,1)='7' AND substring(public_id::text,20,1) IN('8','9','a','b'));

ALTER TABLE movimiento ADD COLUMN public_id uuid NOT NULL DEFAULT public_uuid_v7();
ALTER TABLE movimiento ADD CONSTRAINT uk_movimiento_public_id UNIQUE(public_id);
ALTER TABLE movimiento ADD CONSTRAINT ck_movimiento_public_id_v7 CHECK(
    substring(public_id::text,15,1)='7' AND substring(public_id::text,20,1) IN('8','9','a','b'));
