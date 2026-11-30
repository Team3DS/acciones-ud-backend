# M9 Perfil

Servicio Spring Boot independiente, puerto 8089 y base propia perfil_db. M1 conserva identidad, nivel, contraseña y solicitud de reporte mensual. M9 persiste únicamente intereses y preferencias operativas; no consulta bases de otros servicios.

- GET /api/v1/profile devuelve identity de M1 y preferences de M9.
- PUT /api/v1/profile delega exclusivamente identidad a M1: nombres, apellidos, celular, nivelInversionista y solicitaReporteMensual. No combina dos escrituras distribuidas en un éxito parcial.
- GET/PUT /api/v1/profile/preferences administra markets, sectors, defaultOrderType MARKET/LIMIT, dailyOrderLimit opcional, secondOtpThreshold opcional en USD y zoneId IANA.
- PUT requiere la versión obtenida por GET. Un documento inexistente tiene version 0; una escritura concurrente obsoleta recibe 409. PostgreSQL serializa altas y actualizaciones del mismo propietario.
- POST /internal/profile/{userId}/seed acepta markets y sectors desde M1. Es idempotente y no sustituye preferencias ya editadas.
- GET /internal/profile/{userId}/preferences admite únicamente las identidades e issuers explícitos de M1/M5/M8/M11 con rol SISTEMA. Los endpoints interactivos toman el propietario del JWT firmado, nunca de una cabecera de identidad.

Los códigos de interés se validan contra M3. Un catálogo indisponible impide guardar intereses nuevos; no se inventan códigos. null deshabilita dailyOrderLimit o secondOtpThreshold. La aplicación de límites y OTP pertenece a M5/M1, que consumen este contrato. No se almacena un segundo indicador de reporte mensual.

Configuración: JWT_SECRET, DB_HOST, DB_PORT, DB_NAME, DB_USER, DB_PASSWORD, M1_BASE_URL, M3_BASE_URL y SERVER_PORT. Flyway instala profile_preferences. Los datos monetarios usan NUMERIC/BigDecimal; las fechas se almacenan en UTC.

Pruebas: ProfileStoreTest usa PostgreSQL real para persistencia, aislamiento, seed repetido y carreras de versiones; ProfileSecurityTest cubre JWT vencido, propiedad y suplantación de servicio. Ejecutar con Java 21 y Docker disponible.
