-- RFC 9562 section 5.7: 48-bit Unix milliseconds, version 7, 74 random bits.
-- PostgreSQL gen_random_uuid() supplies CSPRNG randomness and the RFC variant.
-- Identifiers are not authentication tokens or encryption keys.
CREATE OR REPLACE FUNCTION public_uuid_v7() RETURNS uuid
LANGUAGE sql VOLATILE PARALLEL UNSAFE
AS $$
    SELECT (lpad(to_hex(floor(extract(epoch FROM clock_timestamp()) * 1000)::bigint), 12, '0')
            || '7' || substr(replace(gen_random_uuid()::text, '-', ''), 14))::uuid;
$$;
ALTER TABLE notificacion ADD COLUMN public_id uuid NOT NULL DEFAULT public_uuid_v7();
ALTER TABLE notificacion ADD CONSTRAINT uq_notificacion_public_id UNIQUE(public_id), ADD CONSTRAINT ck_notificacion_public_id_v7 CHECK(substring(public_id::text,15,1)='7' AND substring(public_id::text,20,1) IN('8','9','a','b'));
ALTER TABLE alerta_precio ADD COLUMN public_id uuid NOT NULL DEFAULT public_uuid_v7();
ALTER TABLE alerta_precio ADD CONSTRAINT uq_alerta_precio_public_id UNIQUE(public_id), ADD CONSTRAINT ck_alerta_precio_public_id_v7 CHECK(substring(public_id::text,15,1)='7' AND substring(public_id::text,20,1) IN('8','9','a','b'));
CREATE TABLE order_public_reference (
 user_id bigint NOT NULL CHECK(user_id>0),
 order_id bigint NOT NULL CHECK(order_id>0),
 public_id uuid NOT NULL,
 CONSTRAINT pk_order_public_reference PRIMARY KEY(user_id,order_id),
 CONSTRAINT uq_order_public_reference_order UNIQUE(order_id),
 CONSTRAINT uq_order_public_reference_uuid UNIQUE(public_id),
 CONSTRAINT ck_order_public_reference_v7 CHECK(substring(public_id::text,15,1)='7' AND substring(public_id::text,20,1) IN('8','9','a','b'))
);