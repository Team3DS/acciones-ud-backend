# Estado publicado de Acciones UD

Revisión del 30 de noviembre de 2026, zona America/Bogota. Este documento describe el código sincronizado desde la VM y los contratos de la entrega publicada el 29 de noviembre. El README, este estado y las fuentes de la rama son la referencia para revisar la implementación actual.

La [wiki de contratos](https://github.com/Team3DS/acciones-ud-backend/wiki/Contratos-REST-y-Eventos), del 16 de noviembre de 2026, y la [arquitectura de la wiki](https://github.com/Team3DS/acciones-ud-backend/wiki/Arquitectura-General), del 7 de noviembre, conservan diseño histórico. Sus ocho servicios y sus rutas con identificadores numéricos no describen los contratos públicos de esta entrega. La wiki no se modifica directamente: las correcciones quedan revisables en este PR.

## Arquitectura vigente

El reactor Maven contiene gateway y once servicios de negocio: M1, M2, M3, M4, M5, M6, M8, M9, M10, M11 y M13. Compila para Java 21 con Spring Boot 3.3.5 y Spring Cloud 2023.0.5. M11 es un agregador sin base propia. No hay un módulo Maven `common` ni Eureka activo requerido por la topología.

La entrada pública sigue Caddy HTTPS → frontend Nginx → gateway → servicios. La instalación comprobada tiene dos gateway y 18 contenedores de la aplicación: once servicios de negocio, dos gateway, frontend, PostgreSQL, Redis, RabbitMQ y Caddy. Esto no constituye tolerancia al fallo del host completo.

Cada servicio persistente es dueño de su base lógica. REST y RabbitMQ coordinan operaciones entre servicios; las relaciones SQL solo se establecen dentro de la base propietaria. La plantilla Compose usa credenciales compartidas por defecto y no acredita usuarios SQL aislados por servicio.

| Servicio | Base lógica | Tablas de aplicación observadas |
| --- | --- | ---: |
| M1 | `identidad_db` | 6 |
| M2 | `fondos_db` | 7 |
| M3 | `catalogo_db` | 6 |
| M4 | `mercado_db` | 2 |
| M5 | `ordenes_db` | 8 |
| M6 | `portafolio_db` | 7 |
| M8 | `avisos_db` | 10 |
| M9 | `perfil_db` | 1 |
| M10 | `pagos_db` | 9 |
| M13 | `administracion_db` | 1 |

Una consulta de catálogo de solo lectura del 30 de noviembre de 2026 comprobó diez bases, 57 tablas de aplicación y nueve tablas `flyway_schema_history`, estas últimas separadas del conteo de negocio. M1 mantiene seis tablas ORM y no tiene Flyway. El árbol de código contiene 38 migraciones versionadas, además de un script manual de índice único de documento en M1.

Las claves, índices y tablas de relación separan entidades y reducen dependencias repetidas; ello no basta para certificar todas las tablas en tercera forma normal. Snapshots de comisión/costo, mensajes outbox/inbox, JSONB y referencias públicas requieren evaluar sus dependencias funcionales y propósito histórico. No se afirma una certificación global de 3FN.

## Identidad y separación de roles

M1 gestiona registro, consentimiento, contraseñas BCrypt, MFA y recuperación. El documento y el celular usan AES-GCM; la búsqueda única de documento usa HMAC-SHA256. La contraseña nueva requiere al menos diez caracteres con letras y números, con máximo de 72 bytes UTF-8.

El OTP de acceso dura cinco minutos y cinco fallos bloquean la verificación durante quince minutos. La sesión humana incluye SID en Redis y vence tras treinta minutos de inactividad. El polling y las cotizaciones no renuevan esa ventana. Logout y los flujos de revocación invalidan la sesión.

El inversionista accede a sus datos y operaciones. Administrador y directivo usan espacios de gestión sin fondos, portafolio, Premium ni operaciones personales; conservan perfil, seguridad y notificaciones propias. Gateway y servicios verifican rol/propiedad, y las herramientas de gestión consultan el estado y rol vigentes en M1.

## Contratos financieros actuales

Los identificadores públicos de órdenes, fills, estados, cuentas, movimientos, notificaciones, alertas y recursos de suscripción son UUID persistentes. El cliente los trata como strings opacos. Las PK/FK numéricas internas, las identidades de proveedor, las claves de deduplicación y el `sub` humano del JWT no se reescriben. Un UUID no sustituye autorización por propietario.

| Función | Contrato principal |
| --- | --- |
| Saldo propio | `GET /api/v1/accounts/me/balance` |
| Movimientos propios | `GET /api/v1/accounts/me/movements` |
| Depósito o retiro virtual propio | `POST /api/v1/funds/deposits` y `/withdrawals`, con dueño derivado de JWT |
| Portafolio propio | `GET /api/v1/portfolio/me` |
| Revisión sin crear orden | `POST /api/v1/orders/preview` |
| Órdenes y detalle | `/api/v1/orders` y `/api/v1/orders/{orderId}` |
| Consentimiento de cola | `POST /api/v1/orders/{orderId}/confirm-queue` |
| Cancelación permitida | `POST /api/v1/orders/{orderId}/cancel` |
| Perfil y preferencias | `/api/v1/profile` y `/api/v1/profile/preferences` |
| Transacciones y P&L | `/api/v1/reports/transactions` y `/api/v1/reports/pnl` |
| Indicadores | `/api/v1/directivo/dashboard` o `/api/v1/reports/dashboard` |
| Gestión delegada | `/api/v1/admin/**` |

Los aliases de cuenta/recurso comprueban propiedad. Los contratos internos privados pueden conservar identidades numéricas de coordinación. Las rutas de reserva y actualización de posiciones exigen identidad de servicio incluso cuando su prefijo contiene `/api/v1`.

La revisión del servidor devuelve precio de referencia, fuente/instante, tarifa y montos. No reserva ni crea una orden. Cambiar la intención exige una revisión correspondiente y puede requerir un segundo OTP vinculado a sus parámetros y clave de idempotencia. El cliente no sustituye una fuente indisponible por montos inventados.

La tarifa se expresa como fracción: `0.02` equivale a 2 %. La comisión base de NYSE/NASDAQ se corrigió conservando tasas personalizadas e históricos. El servidor redondea bruto y comisión con HALF_UP a dos decimales. Compra debita bruto más comisión; venta acredita bruto menos comisión. Los montos históricos se leen de fills registrados.

## Cola reservas y ejecución

Una orden con mercado cerrado reserva efectivo con comisión o acciones antes de encolar y pide consentimiento. La política durable revalida catálogo/restricciones, estado, preferencias/OTP y precio antes del broker. `DIA` usa el cierre real de sesión del proveedor; `HASTA_CANCELACION` no tiene vencimiento local automático.

Una respuesta ambigua al POST externo no se transforma en una ejecución simulada ni provoca otro POST. Se conserva respaldo y se concilia por referencia del cliente. La cancelación exige estado permitido, ausencia de fills y confirmación externa cuando corresponde. Las reservas protegidas no se liberan solo por TTL si el coordinador está indisponible o hay ejecución pendiente.

Las órdenes antiguas sin política durable de cola permanecen inertes. La respuesta `LEGACY_QUEUE_RECONFIRMATION_REQUIRED` pide cancelar y crear una nueva con condiciones actuales. La entrega no reescribe masivamente operaciones previas.

El libro de fondos y posiciones es propio de Acciones UD. La configuración de Alpaca no crea una cuenta Broker individual por usuario. Los mercados ofrecidos son NYSE/NASDAQ; una fila BVC histórica no implementa negociación en Colombia. Los fondos son virtuales y las suscripciones usan Stripe test.

## Perfil reportes administración y correo

[M9](../m9-perfil/README.md) mantiene preferencias con control de versión; M1 conserva identidad, contraseña y solicitud mensual. [M11](../m11-reportes/README.md) agrega ejecuciones reales mediante contratos y exporta JSON/CSV/PDF con filtros consistentes. [M13](../m13-administracion/README.md) delega estados, catálogo, restricciones y comisiones a los propietarios y audita comandos idempotentes.

El realizado requiere costo confirmado. Una venta pendiente de costo no representa ganancia cero. La valoración no realizada es actual, con fecha/stale/precios faltantes; no existe un historial de cierres que permita certificar P&L no realizado de fechas arbitrarias. No se implementan TWR/MWR históricos por aparecer en un diseño anterior.

M8 deduplica avisos y entregas y cifra el contenido de correos en cola. El resumen diario requiere preferencia activa y operaciones del día; el mensual exige solicitud, usuario activo y mes cerrado. El agrupamiento de correos de una orden depende también de las cabeceras admitidas y del cliente externo. Un retorno de Stripe exitoso no reemplaza la confirmación del webhook.

## Verificación y límites de la entrega

La última comprobación de publicación registró 18 servicios sanos, siete JAR y 26 archivos frontend verificados, con la entrada `index-CcD-FSDe.js`. La QA de los tres roles aprobó 267 comprobaciones, 76 pantallas y 165 sondas; observó 29 respuestas reales de preview, sin crear operaciones, enviar OTP ni realizar Stripe. Las migraciones UUID compararon cuatro bases afectadas y 37 tablas originales sin cambiar columnas previas ni valores financieros. Cuatro bases migradas no significa cuatro bases totales.

Esos registros describen la publicación observada. Este PR añade su propia verificación de pruebas, build y quality gate sobre el commit revisado; no reutiliza un gate antiguo como si validara los cambios actuales. No se certifican 1.500 concurrentes, p95, acuse real en cinco segundos, disponibilidad histórica, recepción de todos los correos ni compatibilidad completa con todos los navegadores.

Los volúmenes persistentes y el esquema SQL no demuestran por sí solos backups externos ni RPO/RTO ensayados. Una reversión de imagen conserva migraciones y referencias públicas aditivas y no restaura automáticamente la base viva.
