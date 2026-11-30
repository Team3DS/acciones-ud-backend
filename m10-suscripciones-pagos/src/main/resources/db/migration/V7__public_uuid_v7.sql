-- RFC 9562 section 5.7: 48-bit Unix milliseconds, version 7, 74 random bits.
-- PostgreSQL gen_random_uuid() supplies CSPRNG randomness and the RFC variant.
-- Identifiers are not authentication tokens or encryption keys.
CREATE OR REPLACE FUNCTION public_uuid_v7() RETURNS uuid
LANGUAGE sql VOLATILE PARALLEL UNSAFE
AS $$
    SELECT (lpad(to_hex(floor(extract(epoch FROM clock_timestamp()) * 1000)::bigint), 12, '0')
            || '7' || substr(replace(gen_random_uuid()::text, '-', ''), 14))::uuid;
$$;

-- Existing numeric keys, foreign keys and Stripe references remain unchanged.
ALTER TABLE sesion_checkout ADD COLUMN public_id UUID NOT NULL DEFAULT public_uuid_v7();
ALTER TABLE suscripcion ADD COLUMN public_id UUID NOT NULL DEFAULT public_uuid_v7();
ALTER TABLE recibo ADD COLUMN public_id UUID NOT NULL DEFAULT public_uuid_v7();

ALTER TABLE sesion_checkout ADD CONSTRAINT uk_sesion_checkout_public_id UNIQUE (public_id),
    ADD CONSTRAINT ck_sesion_checkout_public_id_v7 CHECK (substring(public_id::text,15,1)='7' AND substring(public_id::text,20,1) IN ('8','9','a','b'));
ALTER TABLE suscripcion ADD CONSTRAINT uk_suscripcion_public_id UNIQUE (public_id),
    ADD CONSTRAINT ck_suscripcion_public_id_v7 CHECK (substring(public_id::text,15,1)='7' AND substring(public_id::text,20,1) IN ('8','9','a','b'));
ALTER TABLE recibo ADD CONSTRAINT uk_recibo_public_id UNIQUE (public_id),
    ADD CONSTRAINT ck_recibo_public_id_v7 CHECK (substring(public_id::text,15,1)='7' AND substring(public_id::text,20,1) IN ('8','9','a','b'));
