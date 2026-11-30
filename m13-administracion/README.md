# M13 Administración

Servicio Spring Boot independiente, puerto 8093 y base propia administracion_db para auditoría e idempotencia. M1 sigue siendo dueño de usuarios; M3 de catálogo y restricciones temporales; M5 de comisiones y sus snapshots históricos. No se ejecuta SQL sobre sus bases.

Los endpoints /api/v1/admin requieren JWT de ADMINISTRADOR y estado ACTIVO/rol vigente consultados en M1 en cada solicitud. Un JWT anterior no permite continuar después de un bloqueo o una revocación del rol. Los comandos requieren Idempotency-Key, asociada a actor, recurso y payload. El resultado exitoso se conserva; reintentos iguales no repiten el comando. Una clave usada con otro actor/recurso/contenido devuelve 409. Las fallas se auditan y permiten reintento.

- GET users, PATCH users/{id}/status: consulta y transición de estado en M1. Estados ACTIVO, OPERACIONES_RESTRINGIDAS y BLOQUEADO; motivo obligatorio.
- GET/PATCH markets/{code} y GET/PATCH instruments/{symbol}: delegan a M3 y conservan su validación y auditoría.
- GET/POST restrictions, DELETE restrictions/{id}: restricciones temporales reales en M3. El inicio es inclusivo y el final exclusivo, comprobados al validar una operación; la cancelación conserva actor/fecha.
- GET commissions, PUT commissions/{market}: configuración vigente en M5. El cuerpo usa rate fraccionaria: 0.02 significa 2%; reason obligatorio. La interfaz convierte porcentajes humanos antes de enviar. Nunca enviar 2 para representar 2%.
- GET audit?page&size: acciones registradas, actor, recurso, estado y fechas. No se guardan tokens ni credenciales ni se imprimen cuerpos de acciones en logs.

El cambio de comisión crea una fila nueva y cierra la vigencia de la anterior. Las órdenes existentes conservan su configuracion_comision_id y su tasa original. La migración del valor por defecto a 2% solo afecta las filas base originales exactas de NYSE/NASDAQ; respeta tasas personalizadas y órdenes históricas.

Configuración: JWT_SECRET, DB_HOST, DB_PORT, DB_NAME, DB_USER, DB_PASSWORD, M1_BASE_URL, M3_BASE_URL, M5_BASE_URL y SERVER_PORT. Flyway instala admin_action. La auditoría de transporte no sustituye la transacción/auditoría del servicio propietario.
