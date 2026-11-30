CREATE TABLE reserva_protegida (
    reserva_id BIGINT PRIMARY KEY REFERENCES reserva(id),
    order_id VARCHAR(100) NOT NULL UNIQUE,
    user_id BIGINT NOT NULL,
    client_order_id UUID NOT NULL UNIQUE
);

INSERT INTO reserva_protegida(reserva_id,order_id,user_id,client_order_id)
SELECT r.id,r.order_id,c.user_id,substring(r.idempotency_key FROM 5)::uuid
FROM reserva r JOIN cuenta c ON c.id=r.cuenta_id
WHERE r.order_id ~ '^[1-9][0-9]{0,18}$'
  AND r.idempotency_key ~ '^RES:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$'
ON CONFLICT DO NOTHING;
