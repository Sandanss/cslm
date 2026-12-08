# Prompt — Prueba de concepto: Descubrimiento de certificados por red

> Prompt para Claude Code. Úsalo dentro de este repo (CSLM). Complementa a `CLAUDE.md`:
> respeta su stack, sus convenciones y todo lo que ya existe. Antes de escribir código,
> lee el código relevante, presenta un plan corto con las decisiones y supuestos, y luego
> implementa.

## 1. Contexto y problema

CSLM hoy registra certificados **a mano**: uno por uno desde el formulario, subiendo un
archivo PEM/CRT, o con la importación masiva desde Excel. En una organización grande eso
no es rentable: hay cientos o miles de certificados repartidos por la red y nadie tiene
una lista completa.

**Idea a validar:** que CSLM **escanee la red** (IPs/hosts y puertos), lea el certificado
TLS que presenta cada servicio y lo **registre automáticamente** en el inventario,
usando el equipo, la aplicación y el ambiente que se definen **por cada red escaneada**.
Lo que no se pueda clasificar queda en una **bandeja para aprobar** (en masa).

Esto es una **prueba de concepto (PoC)**: el objetivo es demostrar que la teoría funciona
de punta a punta, no construir el producto final. Prioriza que funcione, sea seguro y se
pueda demostrar; deja fuera todo lo que no haga falta para eso (ver §9).

## 2. Qué ya existe y se debe reutilizar (no duplicar)

- `CertificateParsingService.toParseResponse(X509Certificate)` → convierte un X.509 en
  `CertificateParseResponse` (CN, subject, issuer, serial, algoritmo, tamaño de clave,
  fechas, nombre sugerido y PEM). Úsalo para todo certificado descubierto.
- `CertificateService` (creación) → crear los certificados por ese camino para heredar
  validaciones, la regla anti-duplicados (`serial_number` + `issuer`, migración V10),
  los vínculos a aplicaciones (`applicationLinks` con `locationTypeId`) y la auditoría.
- `AuditService` → toda acción nueva (crear objetivo, escanear, registrar, aprobar,
  ignorar) debe quedar en `audit_log`.
- Modelo: `Certificate` exige `name`, `expirationDate` y `environment`; `team` y
  `certificateType` son opcionales; la ubicación es por aplicación en
  `application_assets.location_type_id`.
- Roles existentes: `ADMIN`, `OPERATOR`, `VIEWER`, `AUDITOR` (solo lectura). Respeta las
  vistas por equipo que ya existen.
- Patrón del proyecto: entidades en `domain`, repos en `repository`, lógica en `service`,
  DTOs como `record` en `dto`, controladores REST documentados en OpenAPI, migraciones
  Flyway. **No modificar migraciones existentes (V1–V11)**; la nueva es `V12__...`.
- Jobs programados: seguir el estilo de `ExpirationNotificationJob`.

## 3. Alcance funcional de la PoC

### 3.1 Objetivos de escaneo ("redes")
Un ADMIN registra objetivos. Cada objetivo tiene:
- **Nombre** (ej. "DMZ Producción").
- **Hosts**: lista de hostnames, IPs y/o rangos CIDR (uno por línea).
- **Puertos**: lista (ej. `443, 8443, 636, 993, 5671`). Por defecto `443`.
- **Clasificación por defecto**: ambiente (obligatorio para registro automático),
  equipo, aplicación y tipo de ubicación (opcionales).
- **Modo**: `AUTOMATICO` (registra directo en el inventario) o `REVISION` (todo va a la
  bandeja).
- **Activo/inactivo**.

### 3.2 Escaneo
- Botón **"Escanear ahora"** por objetivo. El escaneo corre en segundo plano y la UI
  muestra su progreso/resultado (ejecución con estado `EN_CURSO`, `COMPLETADO`, `FALLIDO`).
- Para cada `host:puerto`: abrir conexión TLS **con SNI = hostname**, leer la cadena que
  presenta el servidor y quedarse con el certificado **hoja** (la cadena completa puede
  guardarse como dato extra si es fácil).
- Solo se lee el certificado **público**. Nunca se envían credenciales ni se intenta nada
  más que el handshake TLS.
- Escaneo programado **opcional y apagado por defecto** (`DISCOVERY_SCHEDULE_ENABLED=false`,
  `DISCOVERY_CRON`), solo para objetivos activos.

### 3.3 Clasificación de cada hallazgo
Para cada certificado encontrado:
1. **Ya existe** en el inventario (mismo `serial_number` + `issuer`, comparación
   case-insensitive como en V10) → marcar `CONOCIDO`, vincular al certificado existente y
   actualizar "visto por última vez en host:puerto". **No crear duplicados.**
2. **Nuevo** y el objetivo está en modo `AUTOMATICO` con ambiente definido → **registrar
   en el inventario** vía `CertificateService` con:
   - `name`: CN; si no hay CN, `host:puerto`.
   - Ambiente/equipo del objetivo; si el objetivo tiene aplicación, crear el vínculo con
     su tipo de ubicación.
   - `notes`: "Descubierto por escaneo de red en `host:puerto` el `fecha` (objetivo: X)".
   - `certificatePem` con el PEM leído.
   - Estado del hallazgo: `REGISTRADO`.
3. **Nuevo** pero no se puede clasificar (modo `REVISION`, o falta ambiente) →
   `PENDIENTE` en la bandeja.
4. El mismo certificado visto en varios `host:puerto` en una misma ejecución cuenta como
   **un solo** certificado (agrupar por huella SHA-256), con todas sus ubicaciones.

### 3.4 Bandeja de aprobación
- Lista de hallazgos `PENDIENTE` con: host:puerto, CN, emisor, vencimiento, días
  restantes y semáforo (usar `SemaphoreService`), objetivo y fecha.
- **Selección múltiple** + acción **"Aprobar seleccionados"**: un diálogo pide ambiente
  (obligatorio), equipo, aplicación y tipo de ubicación, y registra todos de una vez.
- Acción **"Ignorar seleccionados"** (con motivo opcional). Un certificado ignorado no
  vuelve a aparecer como pendiente en escaneos siguientes.
- Filtros por objetivo y por texto (CN/host/emisor).

## 4. Modelo de datos (migración `V12__network_discovery.sql`)

Propuesta (ajústala si al leer el código encuentras algo mejor; justifícalo):

- `scan_targets`: id, name, hosts (TEXT), ports (VARCHAR), mode, environment_id (FK, null),
  team_id (FK, null), application_id (FK, null), location_type_id (FK, null), enabled,
  created_by, created_at, updated_at.
- `scan_runs`: id, scan_target_id (FK), status, triggered_by, started_at, finished_at,
  endpoints_total, endpoints_tls, found_new_registered, found_pending, found_known,
  errors_count, error_summary.
- `discovered_certificates`: id, scan_target_id (FK), first_run_id, last_run_id,
  fingerprint_sha256 (único por objetivo), serial_number, issuer, subject, common_name,
  subject_alt_names, not_before, not_after, algorithm, key_size, certificate_pem,
  status (`PENDIENTE`/`REGISTRADO`/`CONOCIDO`/`IGNORADO`), certificate_id (FK, null),
  decided_by, decided_at, ignore_reason, first_seen_at, last_seen_at.
- `discovered_endpoints`: id, discovered_certificate_id (FK), host, port, last_seen_at
  (único por certificado + host + puerto).

Índices en estado, objetivo, huella y `serial_number`/`issuer`. Foreign keys y
constraints como en el resto del esquema.

## 5. API REST (`/api/discovery`)

| Método | Ruta | Rol |
|---|---|---|
| GET/POST | `/targets` | GET: todos los roles de lectura · POST: ADMIN |
| GET/PUT/DELETE | `/targets/{id}` | PUT/DELETE: ADMIN |
| POST | `/targets/{id}/scan` | ADMIN |
| GET | `/runs?targetId=` (paginado) | lectura |
| GET | `/runs/{id}` | lectura |
| GET | `/findings?status=&targetId=&q=` (paginado, ordenable) | lectura |
| POST | `/findings/approve` (`ids[]`, environmentId, teamId?, applicationId?, locationTypeId?) | ADMIN, OPERATOR |
| POST | `/findings/ignore` (`ids[]`, reason?) | ADMIN, OPERATOR |

DTOs como `record`, sin exponer entidades JPA. Documentar en Swagger.

## 6. Seguridad y límites (obligatorio)

Escanear redes es una actividad sensible. La PoC debe incluir estos límites:

- Solo **ADMIN** crea objetivos y lanza escaneos. Todo queda auditado.
- **Límites configurables** por variables de entorno, con valores por defecto seguros:
  - `DISCOVERY_MAX_HOSTS_PER_TARGET` (ej. 256 → como máximo un /24).
  - `DISCOVERY_MAX_ENDPOINTS_PER_RUN` (ej. 2048).
  - `DISCOVERY_CONNECT_TIMEOUT_MS` (ej. 3000) y `DISCOVERY_READ_TIMEOUT_MS` (ej. 5000).
  - `DISCOVERY_THREADS` (ej. 16), con un pool acotado.
  - Rechazar rangos que superen el límite (ej. `0.0.0.0/0`) con un error claro.
- El `TrustManager` que acepta cualquier certificado se usa **solo** dentro del escáner
  para poder leer certificados vencidos/autofirmados; nunca se registra como global ni
  se reutiliza para otras conexiones (correo, OAuth, etc.).
- Una sola ejecución activa por objetivo a la vez.
- Mostrar en la UI una advertencia: "Escanee solo redes propias o con autorización".
- Errores por endpoint (timeout, conexión rechazada, no es TLS) se cuentan y resumen; no
  abortan la ejecución.

## 7. Frontend

Nuevo ítem de menú **"Descubrimiento"** (visible para roles de lectura; acciones según rol)
con tres pestañas:

1. **Objetivos**: tabla + formulario crear/editar (hosts en textarea, puertos, modo,
   selects de ambiente/equipo/aplicación/tipo de ubicación) y botón "Escanear ahora".
2. **Ejecuciones**: historial con estado, contadores (nuevos registrados, pendientes,
   conocidos, errores) y refresco automático mientras haya una `EN_CURSO`.
3. **Bandeja**: tabla con checkboxes, semáforo, filtros, y botones "Aprobar
   seleccionados" / "Ignorar seleccionados".

Seguir el estilo existente (MUI, `api/client.ts`, hooks y componentes actuales). Textos en
español, como el resto de la UI.

## 8. Pruebas

- **Unitarias**: parseo de hosts/CIDR y puertos, límites (rechaza rangos grandes),
  agrupación por huella, reglas de clasificación (conocido / automático / pendiente).
- **Integración** (como las existentes): levantar en el test un servidor TLS local
  (`SSLServerSocket` en puerto aleatorio) con un certificado autofirmado generado en el
  test (BouncyCastle ya está en el proyecto) y verificar:
  1. Objetivo en modo `AUTOMATICO` → el certificado aparece en `/api/certificates` con su
     ambiente, equipo, aplicación y una entrada de auditoría.
  2. Objetivo en modo `REVISION` → aparece en la bandeja; al aprobarlo en masa entra al
     inventario.
  3. Re-escanear → queda `CONOCIDO`, **sin duplicados**.
  4. Un certificado ignorado no vuelve a la bandeja.
  5. VIEWER/AUDITOR no pueden crear objetivos, escanear ni aprobar (403).
- `./gradlew test` y `npm test` / `npm run build` deben pasar.

## 9. Fuera de alcance (para después de la PoC)

- Otras fuentes: Certificate Transparency (crt.sh), AWS ACM, Azure Key Vault, secretos TLS
  de Kubernetes.
- Escaneo distribuido / agentes dentro de cada red.
- Detectar y alertar cambios de certificado en un mismo host:puerto.
- Reglas avanzadas de clasificación (por patrón de hostname, por subred).
- STARTTLS (SMTP/LDAP con upgrade): solo TLS directo en la PoC.

## 10. Criterios de aceptación de la PoC

La PoC se considera exitosa si se puede hacer este recorrido en local:

1. Entrar como `admin`.
2. Descubrimiento → crear objetivo "Prueba" con hosts de prueba propios o autorizados
   (ej. el servidor TLS local de prueba, o sitios públicos como `example.com`) y puerto
   443, ambiente "Desarrollo", un equipo y una aplicación, modo `AUTOMATICO`.
3. "Escanear ahora" → la ejecución termina y muestra contadores.
4. Ir a **Certificados** → aparecen los certificados descubiertos, con su semáforo,
   ambiente, equipo y aplicación, sin haberlos cargado a mano.
5. Crear otro objetivo en modo `REVISION`, escanear → los hallazgos quedan en la
   **Bandeja**; seleccionar varios y aprobarlos de una vez → entran al inventario.
6. Volver a escanear → no se crean duplicados.
7. **Auditoría** muestra las creaciones hechas por el escaneo y las aprobaciones.

## 11. Entregables y reglas de trabajo

- Código backend + frontend + migración V12 + pruebas.
- Sección nueva en `README.md`: "Descubrimiento de certificados por red (PoC)": qué hace,
  cómo probarlo, variables de entorno y advertencia de uso responsable.
- No romper nada existente: todas las pruebas actuales deben seguir pasando.
- No hacer commits ni push salvo que se pida explícitamente.
- Al terminar, resumir qué se implementó, qué quedó fuera y cómo demostrarlo.
