# Acciones UD Backend

Acciones UD es la plataforma académica de inversión de Soltech, desarrollada para Diseño Arquitectural de Software y Patrones en la Universidad Distrital Francisco José de Caldas. Ofrece una experiencia con fondos virtuales en USD, instrumentos de NYSE y NASDAQ, Alpaca Paper Trading y suscripciones Stripe de prueba.

El backend contiene once microservicios de negocio y un gateway. La entrega publicada el 29 de noviembre de 2026 incorpora perfiles, reportes, administración, separación de roles, revisión de importes en el servidor e identificadores públicos UUIDv7. La versión Maven continúa siendo `0.0.1-SNAPSHOT`.

La referencia de arquitectura y contratos de esta edición es [Estado publicado](docs/estado-publicado.md). La wiki conserva diseño histórico de arquitectura del 7 de noviembre y contratos del 16 de noviembre de 2026.

## Servicios y datos

| Servicio | Puerto interno | Datos propios | Responsabilidad |
| --- | ---: | --- | --- |
| Gateway | 8080 | Sin base propia | JWT, SID Redis, permisos y enrutamiento REST/WebSocket |
| M1 Identidad | 8081 | `identidad_db` | Registro, MFA, recuperación, usuarios, roles y sesiones |
| M2 Cuentas y fondos | 8082 | `fondos_db` | Saldos, movimientos y reservas de efectivo |
| M3 Catálogo | 8083 | `catalogo_db` | Mercados, instrumentos, sectores y restricciones |
| M4 Datos de mercado | 8084 | `mercado_db` y Redis | Cotizaciones, históricos y calendario |
| M5 Órdenes | 8085 | `ordenes_db` | Preview, comisiones, autorizaciones, cola y conciliación |
| M6 Portafolio | 8086 | `portafolio_db` | Posiciones, costo promedio, valoración y reservas de acciones |
| M8 Notificaciones | 8088 | `avisos_db` | Avisos, alertas, correo y reportes programados |
| M9 Perfil | 8089 | `perfil_db` | Intereses y preferencias versionadas |
| M10 Suscripciones | 8090 | `pagos_db` | Stripe test, planes, recibos y favoritos Premium |
| M11 Reportes | 8091 | Sin base propia | Agregación por contratos, PDF/CSV e indicadores |
| M13 Administración | 8093 | `administracion_db` | Delegación de comandos, auditoría e idempotencia |

Cada servicio persistente es dueño de sus datos. Hay diez bases lógicas en la instancia PostgreSQL; M11 consulta contratos REST y no necesita una base de datos. La plantilla local comparte credenciales de ejemplo, por lo que no acredita aislamiento SQL por usuarios distintos. No hay claves foráneas entre bases de diferentes servicios.

Los módulos mantienen dominio, casos de uso, puertos y adaptadores. REST atiende consultas y comandos; RabbitMQ distribuye eventos y coordina efectos asíncronos con outbox, inbox y claves de deduplicación. La coordinación financiera no constituye una transacción global entre bases.

## Versiones efectivas

- Java 21, Spring Boot 3.3.5 y Spring Cloud 2023.0.5, fijados por el POM padre.
- Maven multi-módulo: gateway y once servicios; no existe un módulo `common`.
- PostgreSQL `16-alpine`, Redis `8-alpine` y RabbitMQ `4-management-alpine` en Compose.
- Caddy termina HTTPS y Nginx sirve el frontend y distribuye peticiones al gateway.
- Alpaca proporciona paper trading y datos de mercado; Stripe se usa en modo de prueba y Resend entrega correo transaccional.

Las etiquetas de imagen deben registrarse por digest al preparar una entrega. El [frontend](https://github.com/Team3DS/acciones-ud-frontend) usa React, TypeScript y Vite; sus versiones resueltas están en su `package-lock.json`.

## Reglas relevantes

El registro exige consentimiento y una contraseña nueva de al menos diez caracteres con letras y números, con máximo de 72 bytes UTF-8. El acceso usa OTP de seis dígitos, vigente cinco minutos; cinco fallos bloquean MFA durante quince minutos. Los tokens humanos incluyen un SID validado en Redis y la sesión vence tras treinta minutos de inactividad humana. El polling y las cotizaciones no renuevan esa ventana.

El inversionista usa los recursos de su cuenta. Administrador y directivo tienen espacios de gestión separados, incluso si un token antiguo contiene también el rol de inversionista. Gateway y servicios comprueban permisos y propiedad; los accesos de gestión comprueban además rol y estado actuales en M1.

`POST /api/v1/orders/preview` obtiene del servidor el precio de referencia, su fuente e instante, la tarifa y los tres importes de la intención. No crea una orden ni reserva fondos. La creación vuelve a validar las condiciones y puede exigir una autorización OTP vinculada a los parámetros y a la clave idempotente.

La comisión se almacena como fracción: `0.02` significa 2 %. La tarifa base de NYSE/NASDAQ es 2 % y la migración conserva configuraciones personalizadas y snapshots históricos. Se redondea el bruto a dos decimales HALF_UP y después la comisión sobre ese bruto. Compra debita bruto más comisión; venta acredita bruto menos comisión. El detalle muestra importes ejecutados registrados, separados de la revisión previa.

Una orden con mercado cerrado reserva efectivo con comisión o acciones desde la creación y exige consentimiento de cola. Al abrir se revalidan instrumento, restricciones, estado, preferencias, autorización y precio. `DIA` vence al cierre real de la sesión del proveedor, con festivos y cambios de horario. Ante una respuesta ambigua del broker se conserva respaldo y referencia, sin repetir el POST. Cancelar requiere un estado permitido sin fills y confirmación externa cuando corresponde.

Las órdenes antiguas sin política durable de cola permanecen inertes. `LEGACY_QUEUE_RECONFIRMATION_REQUIRED` solicita cancelar y crear una intención nueva con condiciones vigentes. No se reparan masivamente datos históricos.

Los recursos financieros públicos usan UUIDv7 persistentes. El cliente trata sus referencias como strings opacos y consulta `/accounts/me/balance`, `/accounts/me/movements` y `/portfolio/me`. Las PK/FK numéricas internas, referencias del proveedor y el `sub` numérico del JWT se conservan. Poseer un UUID no concede acceso.

## Desarrollo local

Se requieren JDK 21, Maven y Docker Linux funcional para los tests de integración. Verificar el Java real del shell antes de compilar.

```bash
java -version
mvn -version
cp .env.example .env
# Completar el archivo privado antes de arrancar.
mvn -B verify -DskipTests=false -DfailIfNoTests=false
docker compose up -d --build
docker compose ps
```

En PowerShell, copiar el ejemplo con `Copy-Item .env.example .env`. Las credenciales de ejemplo deben sustituirse. Configurar `JWT_SECRET` común a emisores/validadores, `CIFRADO_KEY` y `M8_MAIL_KEY`; las claves AES son independientes, de 32 bytes codificados Base64. No regenerarlas en cada arranque: se necesitan para leer contenido ya cifrado.

El Compose base incluye los once servicios y publica puertos del host en el rango 7000. El gateway se consulta en `http://127.0.0.1:7005/api/v1`; su puerto dentro de Docker es 8080. Para usar el proxy Vite desde el host, definir `API_PROXY_TARGET=http://127.0.0.1:7005` en el entorno de desarrollo del frontend. M1 conserva su modelo ORM sin Flyway: el Compose base permite `M1_DDL_AUTO=update`, mientras `application.yml` declara `validate`. Una instalación nueva y una base existente requieren revisión distinta; no modificar ese valor indiscriminadamente en producción. El script manual de unicidad del documento valida duplicados antes de crear el índice.

Las migraciones versionadas están en `src/main/resources/db/migration` por servicio. Las migraciones UUID son aditivas y preservan PK/FK y valores financieros. La reversión de una imagen conserva columnas y referencias públicas; no restaura automáticamente la base viva.

El frontend usa `/api/v1`; su proxy de desarrollo apunta al gateway. Las variables `VITE_*` quedan en la compilación pública y nunca deben contener secretos de backend.

## Pruebas y calidad

```bash
mvn -B verify -DskipTests=false -DfailIfNoTests=false
mvn -B -pl m3-catalogo-mercados,m8-notificaciones -am -Pintegration,quality verify \
  -Dm3.test.rabbit=true -Dm3.excluded-groups=
mvn -B -pl m5-ordenes-ejecucion -Pintegration-test verify
```

Las pruebas usan PostgreSQL/RabbitMQ y proveedores aislados. En Docker Desktop de esta estación los Testcontainers existentes usan `DOCKER_API_VERSION=1.44`. No apuntar pruebas a las bases, broker ni credenciales de producción.

El workflow ejecuta pruebas en Java 21 y 25 y el análisis SonarQube Cloud en Java 21, con espera del quality gate. Conserva los umbrales y exclusiones existentes. La rama `sync/vm-20261130` tiene trigger push para comprobar el código antes de abrir su PR; no despliega ni fusiona automáticamente.

Los resultados de una entrega anterior no prueban automáticamente una nueva revisión. Conservar commit, hashes, JDK, XML de pruebas, JaCoCo y URL/resultado del análisis que corresponden al mismo código.

## Publicación y operación

El sitio es [accionesud.site](https://accionesud.site). La entrada es Caddy → Nginx → gateway → servicios. El override `docker-compose.prod.yml` retira los puertos de aplicación e infraestructura mediante `!reset`; se necesita una versión compatible de Docker Compose. El servidor publicado mantiene overrides privados y dos réplicas gateway: once servicios de negocio, dos gateway, frontend y cuatro componentes de infraestructura suman 18 contenedores de la aplicación.

La configuración Compose pública es una plantilla. En una VM existente se deben conservar los archivos y entornos efectivos, comparar hashes, respaldar datos y preparar imágenes anteriores antes de actualizar. Verificar permisos de JAR para el usuario de la imagen, recrear solo servicios afectados y comprobar salud, contratos y recorrido autorizado. Volver a una imagen anterior no revierte operaciones ni migraciones.

`M5_QUEUE_ENABLED` controla la cola. M8 diferencia jobs, resumen diario y reporte mensual; los defaults locales desactivados no describen necesariamente el entorno publicado. Activar un scheduler no suscribe usuarios al resumen diario. El mensual exige solicitud, usuario activo y mes cerrado.

Para diagnóstico, seguir orden, reserva, fills, acuses M2/M6, movimientos/posición y outbox/inbox. Una respuesta health no acredita convergencia financiera ni recepción de correo externo. No vaciar colas, liberar reservas manualmente ni borrar datos para ocultar una discrepancia.

## Reportes y límites conocidos

[M9](m9-perfil/README.md) conserva preferencias y controla versiones; [M11](m11-reportes/README.md) exporta ejecuciones y resultados con filtros consistentes; [M13](m13-administracion/README.md) delega gestión y audita comandos idempotentes.

El P&L realizado exige costo confirmado. La valoración no realizada es actual: no hay una serie de snapshots que certifique precios de cierre históricos arbitrarios. Una fuente caída devuelve indisponibilidad, sin sustituir datos por ceros. Capitalización u otros datos faltantes se informan como no disponibles.

El libro local no equivale a una cuenta Broker individual por usuario. No se implementan un flujo completo de comisionista/reparto 60/40 ni negociación BVC por conservar filas históricas. No se certifican carga masiva, p95, acuse broker en cinco segundos, disponibilidad histórica ni compatibilidad nativa completa con todos los navegadores.

La edición documental vigente es la revisión V1.1 del 30 de noviembre de 2026 de los manuales técnico y de usuario de Acciones UD. Los manuales y los registros de despliegue distinguen código implementado, pruebas observadas, publicación y aceptación académica.
