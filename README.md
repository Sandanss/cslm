# CSLM — Certificate & Secret Lifecycle Manager

Inventario centralizado y gestión del ciclo de vida de certificados digitales y secretos
utilizados por las aplicaciones de una organización: propietarios, equipos responsables,
ambientes, en qué aplicaciones está cargado cada activo (y en qué ubicación dentro de cada una),
riesgo de vencimiento (semáforo), grafo de dependencias, notificaciones por correo y auditoría de
cambios.

## Arquitectura

```
┌─────────────┐      HTTPS/JSON       ┌───────────────────┐        JDBC        ┌───────────┐
│  Frontend   │  ───────────────────▶ │      Backend       │ ─────────────────▶│   MySQL   │
│ React + MUI │  ◀───────────────────  │ Spring Boot 3 / 21 │                    │    8.x    │
│ (nginx)     │      JWT bearer       │  REST + Security   │                    └───────────┘
└─────────────┘                       │  Migraciones Flyway │
                                       │  Spring Scheduler   │──▶ SMTP (MailHog en desarrollo)
                                       └───────────────────┘
```

**Backend** — Java 21 / Spring Boot 3.3, organizado por capas (`domain`, `repository`, `service`,
`controller`, `dto`, `security`, `audit`, `scheduler`, `health`, `logging`). Los controladores
nunca exponen entidades JPA directamente: todo pasa por DTOs. Flyway gobierna el esquema
(`V1__init_schema.sql`, `V2__seed_data.sql`, más `V3`/`V4` para campos agregados después).
Observabilidad vía Actuator + Micrometer/Prometheus y logs correlacionados por request — ver
[Observabilidad y operación](#observabilidad-y-operación) más abajo.

**Modelo de datos — puntos clave**
- `Application` ⟷ `Certificate`/`Secret` es muchos-a-muchos vía `application_assets` (un activo
  puede pertenecer a más de una aplicación, y una aplicación tiene varios activos).
- Cada fila de `application_assets` lleva su propio `location_type_id`: la **ubicación es por
  aplicación**, no global al certificado/secreto. Así, por ejemplo, `api-prod` puede estar en
  OpenShift dentro de Corporate Banking y, al mismo tiempo, en F5 dentro de Payments.
- `location_types` es un catálogo configurable (Kubernetes, OpenShift, VM, F5, HAProxy, API
  Gateway, Application Server, Database, Cloud Service, Other, etc.), administrable desde la UI;
  no existe una entidad separada de "ubicaciones de despliegue" con nombre propio.
- `Certificate`/`Secret` tienen un único `environment_id` (una instancia de certificado por
  ambiente).
- El campo `status` del certificado (`ACTIVE`/`REVOKED`) es un hecho operativo que el equipo
  marca a mano — independiente del semáforo, que se calcula solo a partir de la fecha de
  vencimiento. Un certificado revocado puede seguir marcando verde en el semáforo si le quedan
  muchos días; por eso son dos campos separados y no se pisan.
- **Borrado lógico**: eliminar un certificado o secreto no borra la fila física. Se marca
  `deleted = true` / `deleted_at` (vía `@SQLDelete` + `@SQLRestriction` de Hibernate) y desaparece
  de toda la aplicación, pero queda disponible para auditoría/histórico en la base de datos.
- Los umbrales del semáforo viven en `system_settings` (editables desde Administración), no como
  constantes fijas en el código.
- Toda creación/actualización/eliminación sobre las entidades principales queda registrada en
  `audit_log` vía `AuditService`.

**Seguridad** — Spring Security + JWT propio (`/api/auth/login`). Roles: `ADMIN` (CRUD completo +
configuración de administración + gestión de usuarios/roles), `OPERATOR` (crear/actualizar
certificados, secretos, aplicaciones y sus vínculos, sin eliminar ni administrar catálogos),
`VIEWER` (solo lectura). SSO opcional con Google (ver más abajo): emite el mismo JWT que el login
local, así que el resto del modelo de autorización no se tocó — solo cambia quién emite el token
y que un usuario recién creado por Google arranca sin ningún rol hasta que un admin se lo asigna.

**Notificaciones** — `NotificationRule` define umbrales configurables de días de anticipación
(90/60/30/15/7/1/0, cada uno activable por separado). Un job diario `@Scheduled`
(`ExpirationNotificationJob`) revisa cada certificado/secreto contra las reglas habilitadas y
envía el correo a **los usuarios activos del equipo responsable** del activo (ya no existe un
correo de contacto individual por certificado/secreto); el resultado (enviado o fallido) queda en
`notification_history`, deduplicado por (activo, regla, día).

**Grafo de dependencias** — `GraphService` arma un JSON de nodos/aristas que el frontend dibuja
con [React Flow]. Dos sentidos: certificado/secreto → aplicaciones (cada una con su nodo de
ubicación, si está definida) → ambiente; y aplicación → ambientes → certificados/secretos (vista
invertida), también con su ubicación por aplicación.

**Frontend** — Vite + React + TypeScript + MUI + React Router + Axios. Pantallas: Login,
Dashboard (resumen, semáforo, próximos vencimientos), Certificates (listado/detalle/grafo de
dependencias), Secrets (listado/detalle — el valor real del secreto nunca se almacena ni se
muestra), Applications (listado/detalle agrupado por ambiente, con sus activos y grafo),
Environments (CRUD), Notifications (histórico de envíos), Administration (equipos, tipos de
certificado/secreto, tipos de ubicación, reglas de notificación, umbrales del semáforo, usuarios).

## Cómo ejecutarlo en local con Docker Compose

```bash
cp .env.example .env   # ajustá los valores si querés; los de por defecto ya funcionan
docker compose up --build
```

- Frontend: http://localhost:8081
- Backend / Swagger UI: http://localhost:8080/swagger-ui.html
- MailHog (ver los correos que manda el job de notificaciones / el botón de prueba): http://localhost:8025
- MySQL: localhost:3306 (`cslm` / `cslm` por defecto)

Usuarios de ejemplo (sembrados por Flyway):

| Usuario  | Contraseña   | Rol      |
|----------|--------------|----------|
| admin    | Admin123!    | ADMIN    |
| operator | Operator123! | OPERATOR |
| viewer   | Viewer123!   | VIEWER   |

Los datos de ejemplo incluyen 4 aplicaciones (Corporate Banking, Mobile Banking, Payments,
Treasury), 4 equipos responsables, 5 ambientes (Desarrollo, Laboratorio Proyectos, Laboratorio
Contención, Laboratorio Postproducción y el productivo Producción) y 10 certificados + 5 secretos
con fechas que cubren todos los estados del semáforo (verde/amarillo/naranja/rojo/vencido), para
que el dashboard y los listados tengan sentido desde el primer login.

## Recorriendo el flujo de aceptación (CLAUDE.md §26)

1. Iniciar sesión como `admin`.
2. Applications → Nueva aplicación.
3. Environments → Nuevo ambiente (o reutilizar el "Producción" sembrado).
4. Certificates → Nuevo certificado: elegir el ambiente de arriba y vincular la aplicación,
   indicando opcionalmente en qué ubicación queda dentro de esa aplicación.
5. Abrir el detalle del certificado → "Ver dependencias" para ver el grafo
   (Certificado → Aplicación → Ubicación, y Certificado → Ambiente).
6. Abrir el detalle de la aplicación para ver Aplicación → Ambientes → Certificados/Secretos.
7. Editar la fecha de vencimiento del certificado — el semáforo se actualiza al instante.
8. Revisar `GET /api/audit-log` para confirmar que el cambio de `expirationDate` quedó
   registrado.
9. Desde el detalle del certificado/secreto, hacer clic en "Enviar notificación de prueba" — se
   envía vía MailHog (verlo en http://localhost:8025) y queda en Notifications → histórico.

Este mismo flujo está cubierto por una prueba de integración automatizada
(`CertificateLifecycleIntegrationTest`), que además verifica que eliminar un certificado es un
borrado lógico (la fila sigue en la tabla, marcada como eliminada).

## Cómo ejecutarlo sin Docker

**Backend** (necesita Java 21 y una instancia de MySQL 8):
```bash
cd backend
DB_HOST=localhost DB_NAME=cslm DB_USERNAME=cslm DB_PASSWORD=cslm ./gradlew bootRun
```

**Frontend** (necesita Node 20+):
```bash
cd frontend
npm install
npm run dev   # hace proxy de /api hacia http://localhost:8080 por defecto (ver vite.config.ts)
```

## Tests

```bash
cd backend
./gradlew test
```

Cubre, entre otros: umbrales del semáforo, notificaciones (envío por equipo, fallos de SMTP,
métricas), el job de vencimientos (resiliencia ante un activo roto, tracking de la última corrida),
el grafo de dependencias (incluida la cadena de emisores de certificados), altas/bajas de
vínculos aplicación↔activo, auditoría, el workflow de renovación de certificados, exportación a
CSV, login/JWT, el SSO con Google (apagado y prendido, incluyendo que un token sin roles no
autentica nada), y la seguridad de `/actuator`. Además de tests unitarios con Mockito, varios
`@SpringBootTest` de integración corren contra una base H2 en memoria.

```bash
cd frontend
npm test
```

Cubre el semáforo (mapas y componente), el cliente HTTP (interceptores de auth/401), el contexto
de autenticación (incluido `loginWithToken` y el estado "pendiente de aprobación"), la pantalla de
login (con y sin SSO de Google) y la de callback de OAuth2, con Vitest + Testing Library.

## Variables de entorno

Ver `.env.example` para la lista completa (credenciales de base de datos, SMTP, secreto/expiración
del JWT, orígenes permitidos por CORS, cron de notificaciones). Nada sensible está escrito en el
código ni en las imágenes.

## Single sign-on con Google (opcional)

Apagado por defecto — `SSO_GOOGLE_ENABLED=false` (o ausente) deja la app exactamente igual que sin
esta funcionalidad: solo login local con usuario/contraseña. El flag vive en
`application.yml` → `cslm.sso.google.enabled`, y controla tanto el backend (si se registra o no el
filtro de login OAuth2 de Spring Security) como el frontend (si se muestra el botón "Iniciar sesión
con Google").

**Prenderlo:**
1. Crear credenciales OAuth2 en [Google Cloud Console](https://console.cloud.google.com/apis/credentials)
   (tipo "Aplicación web"), con `http://localhost:8081/login/oauth2/code/google` (o el dominio real)
   como URI de redirección autorizada.
2. Setear en `.env`: `SSO_GOOGLE_ENABLED=true`, `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, y
   `FRONTEND_BASE_URL` apuntando a donde sea que esté el frontend (por defecto
   `http://localhost:8081` en docker-compose).
3. `docker compose up --build backend` (o reiniciar el backend si ya estaba corriendo).

**Cómo funciona:** cualquiera con una cuenta de Google puede autenticarse, pero el usuario que se
crea automáticamente queda **sin ningún rol asignado** — el backend rechaza cualquier llamada a la
API para un token sin roles (no solo las de escritura), así que esa cuenta no puede ver ni hacer
nada hasta que un administrador le asigne un rol desde **Administración → Usuarios** (el mismo CRUD
que ya existe para usuarios locales). Mientras tanto, el usuario ve una pantalla de "cuenta
pendiente de aprobación" en vez del resto de la app. Después de que el admin le asigna el rol, la
persona tiene que volver a iniciar sesión (el token ya emitido no se actualiza solo).

El login local (usuario/contraseña) sigue funcionando sin cambios, con o sin SSO prendido — son
mecanismos independientes, no uno reemplaza al otro.

## Observabilidad y operación

**Endpoints `/actuator`** (Spring Boot Actuator + Micrometer):

| Endpoint | Acceso | Qué expone |
|---|---|---|
| `GET /actuator/health` | Público | Solo `{"status":"UP"}` — para probes de balanceador/orquestador, sin filtrar nada |
| `GET /actuator/health` (con JWT ADMIN) | ADMIN | Detalle por componente: BD, disco, liveness/readiness y `notificationJob` (ver abajo) |
| `GET /actuator/metrics`, `/actuator/metrics/{nombre}` | ADMIN | Métricas individuales (JVM, HTTP, Hikari, etc.) |
| `GET /actuator/prometheus` | ADMIN | Todas las métricas en formato Prometheus, para que un Prometheus externo las scrapee |
| `GET /actuator/scheduledtasks`, `/actuator/info` | ADMIN | Tareas programadas registradas / metadata de la app |

Los umbrales de qué rol puede ver qué están en `SecurityConfig` (`/actuator/health` es `permitAll`,
el resto `hasRole('ADMIN')`) y en `management.endpoint.health.show-details=when-authorized` +
`roles: ADMIN` (`application.yml`) — un scrape de Prometheus necesita entonces un JWT de una cuenta
ADMIN (p. ej. un service account) en el header `Authorization`.

**Salud del job de notificaciones** — `ExpirationNotificationJob` ya no puede fallar en silencio:
un activo roto no aborta el resto del batch (se cuenta y se sigue), cada corrida registra su
resultado (`SUCCESS` / `PARTIAL_FAILURE` / `FAILED`) y ese estado se expone como el componente
`notificationJob` de `/actuator/health` — `DOWN` si la última corrida falló o si no corre hace más
de `cslm.notifications.health.stale-after-hours` (48h por defecto, el doble del período del cron).
También quedan métricas: `cslm.notifications.sent` (por `assetType`/`status`) y
`cslm.notifications.job.duration`/`cslm.notifications.job.runs` (por `outcome`).

**Logs correlacionados** — cada request lleva un `X-Request-Id` (reutiliza el del caller si ya
viene, o genera uno) y, si está autenticado, el username — ambos quedan en el MDC y aparecen en
cada línea de log de ese request (`RequestIdFilter`, `JwtAuthFilter`). En local/test se ven en
texto plano; dentro de Docker (`SPRING_PROFILES_ACTIVE=docker`, ya seteado en `docker-compose.yml`)
salen como un objeto JSON por línea, listo para un log shipper (Loki/ELK/CloudWatch) sin necesidad
de un parser por regex — ver `logback-spring.xml`.

**docker-compose** — el servicio `backend` tiene un `healthcheck` contra `/actuator/health`, y
`frontend` espera a que el backend esté `healthy` (no solo iniciado) antes de arrancar.

## Plantillas de carga masiva

`docs/import-template/CSLM_Plantilla_Carga_Certificados.xlsx` es la plantilla Excel preparada
para la futura importación masiva de certificados: una hoja por certificado, otra para la
relación certificado↔aplicación↔ubicación (un certificado puede repetirse una fila por cada
aplicación en la que está cargado), y una hoja de catálogos para las listas desplegables. Hoy es
solo el formato de entrada — todavía no existe el endpoint de importación que la consuma.

## Descubrimiento de certificados por red (PoC)

En una organización grande no es rentable cargar los certificados uno por uno. El módulo
**Descubrimiento** escanea redes (hosts, IPs o rangos IPv4 CIDR + puertos), lee el certificado TLS
público que presenta cada servicio y lo registra solo en el inventario. Especificación completa:
[`docs/PROMPT_descubrimiento_red.md`](docs/PROMPT_descubrimiento_red.md).

**Cómo funciona**

1. Un ADMIN crea un **objetivo** (Descubrimiento → Objetivos): hosts, puertos y la clasificación que
   heredará todo lo que se encuentre ahí (ambiente, equipo, aplicación, tipo de ubicación), y un modo:
   - `AUTOMATICO`: los certificados nuevos entran directo al inventario (requiere ambiente).
   - `REVISION`: los certificados nuevos quedan `PENDIENTE` en la bandeja.
2. **Escanear ahora** corre en segundo plano: handshake TLS (con SNI) contra cada host:puerto, en
   paralelo y con tiempos de espera. Solo se lee el certificado; no se envían datos ni credenciales.
3. Cada certificado encontrado (agrupado por huella SHA-256: el mismo certificado en varios
   servidores cuenta una vez) queda:
   - `CONOCIDO` si ya está en el inventario (mismo `serial_number` + `issuer`): **nunca se duplica**;
   - `REGISTRADO` si el objetivo está en modo automático (se crea vía `CertificateService`, con su
     PEM, vínculo a la aplicación y auditoría);
   - `PENDIENTE` en otro caso → **Bandeja**: se seleccionan varios y se aprueban (o ignoran) de una vez.
     Un certificado `IGNORADO` no vuelve a la bandeja en escaneos siguientes.
4. Todo queda en Auditoría (objetivos, ejecuciones, certificados creados, aprobaciones).

**Permisos**: ver es para cualquier rol; crear objetivos y escanear, solo ADMIN; aprobar/ignorar,
ADMIN u OPERATOR. API: `/api/discovery/*` (documentada en Swagger).

**Límites de seguridad** (variables de entorno, valores por defecto conservadores):

| Variable | Default | Qué limita |
|---|---|---|
| `DISCOVERY_MAX_HOSTS_PER_TARGET` | 256 | hosts por objetivo (un /24); rangos mayores se rechazan |
| `DISCOVERY_MAX_ENDPOINTS_PER_RUN` | 2048 | combinaciones host:puerto por escaneo |
| `DISCOVERY_MAX_PORTS_PER_TARGET` | 20 | puertos por objetivo |
| `DISCOVERY_CONNECT_TIMEOUT_MS` / `DISCOVERY_READ_TIMEOUT_MS` | 3000 / 5000 | espera por endpoint |
| `DISCOVERY_THREADS` | 16 | handshakes en paralelo |
| `DISCOVERY_SCHEDULE_ENABLED` / `DISCOVERY_CRON` | false / `0 0 2 * * *` | re-escaneo nocturno de objetivos activos |

> ⚠️ Escanee solo redes propias o con autorización expresa. Escanear redes ajenas puede ser ilegal
> o interpretarse como un ataque. El escáner ve lo que ve el servidor donde corre el backend.

**Probarlo en local**: Descubrimiento → Nuevo objetivo → hosts `example.com` (o un servidor propio),
puerto `443`, ambiente "Desarrollo", modo Automático → *Escanear ahora* → el certificado aparece en
Certificados sin haberlo cargado a mano. Un segundo escaneo lo marca "Ya en inventario" sin duplicarlo.
`NetworkDiscoveryIntegrationTest` cubre el flujo con servidores TLS locales (automático, bandeja +
aprobación masiva, ignorados, errores de conexión, límites y permisos).

Fuera del alcance de la PoC: STARTTLS, Certificate Transparency/AWS ACM/Azure Key Vault/Kubernetes,
agentes por red y alertas por cambio de certificado en un mismo host:puerto.

## Estructura del proyecto

```
CSLM/
├── docker-compose.yml
├── .env.example
├── docs/
│   └── import-template/CSLM_Plantilla_Carga_Certificados.xlsx
├── backend/
│   ├── src/main/java/com/cslm/{config,security,domain,repository,dto,service,controller,
│   │                            exception,scheduler,audit,health,logging}
│   ├── src/main/resources/{application.yml, logback-spring.xml, db/migration/V1..V4}
│   └── src/test/java/com/cslm/...
└── frontend/
    └── src/{api,components,contexts,layout,pages,types,test}
```

## Simplificaciones conocidas (alcance MVP)

- La integración con un Secret Manager/Vault está modelada (sistema de almacenamiento + referencia
  externa) pero no se invoca realmente — es a propósito, según la especificación ("CSLM administra
  únicamente el metadato").
- El historial de auditoría se expone vía `GET /api/audit-log` (solo ADMIN); todavía no hay una
  pantalla dedicada en el frontend.
- Programación distribuida/idempotente: el job de notificaciones hoy es una única tarea
  `@Scheduled`; su verificación de deduplicación por (activo, regla, día) ya lo deja listo para
  particionarse o moverse a un scheduler distribuido más adelante sin cambiar el comportamiento.
- La plantilla de carga masiva de certificados existe, pero el endpoint que la procese todavía no
  está implementado.

## Licencia

Copyright (C) 2026 Daniel Saavedra <daniel.saavedra.fon@gmail.com>

Este programa es software libre: puede redistribuirlo y/o modificarlo bajo los términos de la
Licencia Pública General Affero de GNU (GNU AGPL) publicada por la Free Software Foundation,
ya sea la versión 3 de la licencia, o (a su elección) cualquier versión posterior. Ver el
archivo [`LICENSE`](./LICENSE) para el texto completo.
