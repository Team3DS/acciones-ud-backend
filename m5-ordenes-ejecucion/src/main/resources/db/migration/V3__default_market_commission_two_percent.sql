CREATE TEMP TABLE default_commission_update ON COMMIT DROP AS
SELECT id,mercado_codigo FROM configuracion_comision
WHERE ((id=1 AND mercado_codigo='NYSE' AND motivo='Comision base NYSE 0.20%')
    OR (id=2 AND mercado_codigo='NASDAQ' AND motivo='Comision base NASDAQ 0.20%'))
    AND porcentaje=0.0020 AND creado_por_usuario_id IS NULL AND vigente_hasta IS NULL;

UPDATE configuracion_comision SET vigente_hasta=CURRENT_TIMESTAMP
WHERE id IN (SELECT id FROM default_commission_update);

INSERT INTO configuracion_comision(mercado_codigo,porcentaje,vigente_desde,vigente_hasta,motivo,creado_por_usuario_id,creado_en)
SELECT mercado_codigo,0.0200,CURRENT_TIMESTAMP,NULL,'Comision por defecto RF-30 2%',NULL,CURRENT_TIMESTAMP
FROM default_commission_update;
