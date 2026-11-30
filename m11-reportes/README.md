# M11 Reportes

Servicio Spring Boot independiente, puerto 8091, sin estado ni base de datos. Consulta contratos REST propietarios de M1/M3/M5/M6. M8 conserva la programación y entrega idempotente de los correos diarios y mensuales.

GET /api/v1/reports/transactions admite from/to YYYY-MM-DD, zone IANA (America/Bogota por defecto), symbol, market, sector y format json/csv/pdf. Ambos días son inclusivos en la zona elegida; se consultan instantes UTC con límite superior exclusivo. El periodo máximo es 366 días. Sin fechas se usan los últimos treinta días. Las operaciones son ejecuciones reales; no se presentan estimaciones de órdenes como transacciones.

La respuesta contiene period, currency USD, operations, totals, generatedAt y snapshotId. Los totales reconcilian bruto, comisiones y flujo de efectivo: compra resta bruto+comisión; venta suma bruto-comisión. M5 pagina por executionId con un corte fijo; M11 rechaza datos fraccionarios en identidades/cantidad, duplicados, propietarios ajenos, instantes fuera del periodo y sumas inconsistentes. Si la fuente falla devuelve 503 y no reemplaza datos por ceros.

GET /api/v1/reports/pnl devuelve ganancia bruta realizada a costo promedio confirmado por M6, comisiones del periodo y valoración actual del portafolio. Una venta sin confirmación de costo produce realizedGross null y pendingRealizedExecutions; no una ganancia inventada de cero. realizedNetAfterPeriodCommissions resta las comisiones registradas durante el periodo a la ganancia bruta conocida; no implementa una nueva base de costo fiscal.

La valoración no realizada es la instantánea actual de M6, con su fecha, stale y precios faltantes. historicalUnrealizedAvailable es false: las fuentes actuales no conservan cortes históricos de valoración. El reporte nunca afirma que esos precios actuales son precios de cierre de meses pasados. Mercado y sector son clasificación actual de M3; commissionMarket conserva la clasificación de comisión de la orden. UNKNOWN agrupa ausencia de clasificación, sin sustituirla por un mercado ficticio.

GET /api/v1/reports/dashboard y /api/v1/directivo/dashboard admiten DIRECTIVO/ADMINISTRADOR. Presentan usuarios registrados/ACTIVO, ejecuciones, volumen bruto, comisiones, usuarios únicos por mercado/sector, niveles y crecimiento de altas frente al periodo anterior de igual duración. Un denominador cero produce crecimiento porcentual null. Se comprueban estado y roles actuales en M1 para sesiones existentes; BLOQUEADO no accede a reportes, y OPERACIONES_RESTRINGIDAS puede consultar sus datos propios.

GET /internal/reports/users/{userId}/monthly?month=YYYY-MM admite exclusivamente M8 firmado como sub 900000008, issuer m8-notificaciones, rol SISTEMA. Requiere un mes cerrado y devuelve grossProfit, commissions, currency y assetsSummary para el scheduler existente. Si faltan bases de costo se devuelve 503 para reintentar. El resumen de activos identifica expresamente su valoración actual. Los endpoints internos no usan la validación interactiva /users/me.

CSV incluye moneda, periodo, zona, filas de ejecución y una fila de totales con columnas estables. PDF pagina el contenido e incluye periodo, moneda, totales y definición de los importes. Las descargas preservan los mismos filtros que JSON y llevan no-store.

Configuración: JWT_SECRET, M1_BASE_URL, M3_BASE_URL, M5_BASE_URL, M6_BASE_URL y SERVER_PORT. No requiere credenciales de proveedores ni acceso SQL. La carga de 1500 usuarios, p95 y disponibilidad histórica requieren mediciones independientes; los tests locales no prueban esos RNF.
