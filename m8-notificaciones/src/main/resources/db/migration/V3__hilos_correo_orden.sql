ALTER TABLE entrega_correo ADD COLUMN hilo_preparado BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE entrega_correo ADD COLUMN in_reply_to VARCHAR(998);
CREATE TABLE hilo_correo_orden (
 usuario_id BIGINT NOT NULL,
 orden_id BIGINT NOT NULL,
 entrega_raiz_id UUID NOT NULL REFERENCES entrega_correo(id),
 proveedor_id VARCHAR(100),
 message_id VARCHAR(998),
 creada_en TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY (usuario_id,orden_id),
 CONSTRAINT ck_hilo_usuario CHECK (usuario_id > 0),
 CONSTRAINT ck_hilo_orden CHECK (orden_id > 0)
);
CREATE INDEX ix_hilo_entrega_raiz ON hilo_correo_orden(entrega_raiz_id);
DO $$
BEGIN
 IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname='avisos_app') THEN
  GRANT SELECT, INSERT, UPDATE ON hilo_correo_orden TO avisos_app;
 END IF;
END
$$;
