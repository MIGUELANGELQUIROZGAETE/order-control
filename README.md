# order-control

Sistema de prueba (sano) del laboratorio CI/CD: gestión de órdenes. Sigue las convenciones de `docs/guides/convenciones-sistemas.md` del laboratorio. Única omisión: el AOT cache de la imagen de order-api, que la propia convención manda omitir cuando el entrenamiento no funciona sin BD (ver "Imágenes Docker").

Ejercita estos patrones: **idempotencia**, **outbox + RabbitMQ**, **circuit breaker con timeouts** hacia otro sistema, **Pact (consumidor)**, **readiness con BD y broker**, logs ECS y métricas Prometheus.

## Componentes

| Componente | Tecnología | Puerto | Descripción |
|---|---|---|---|
| `order-api` | Spring Boot 4.1.2, Java 25, PostgreSQL, RabbitMQ | 8080 | Crea y consulta órdenes. Consume `catalog-api` y publica `order.created`. |
| `order-control-ui` | Angular 22 (standalone, signals, Signal Forms), Vitest, nginx | 8080 | Una página: lista de órdenes y formulario para crear una. |

```
.
├── order-api/            # Spring Boot (Dockerfile, tests y migraciones Flyway propios)
├── order-control-ui/     # Angular (Dockerfile, nginx.conf, proxy.conf.json)
├── contracts/openapi.yaml  # contrato de order-api (proveedor)
├── k6/smoke.js           # smoke: GET /api/orders (p95 < 500 ms, errores < 1 %)
├── catalog-info.yaml     # metadatos del sistema para la plataforma
└── Jenkinsfile           # @Library('platform@v1') _ + standardPipeline()
```

## Endpoints de order-api

| Método | Ruta | Descripción |
|---|---|---|
| POST | `/api/orders` | Crea una orden. Header `Idempotency-Key` (uuid) y body `{"productId": 1, "quantity": 2}`. **201** con la orden; con la misma clave devuelve la misma orden con **200**. |
| GET | `/api/orders/{id}` | Obtiene una orden (404 si no existe). |
| GET | `/api/orders?since=<ISO-8601>` | Lista las órdenes (opcionalmente desde un instante con zona, p. ej. `2026-11-19T10:00:00Z`), por id ascendente. |
| GET | `/actuator/health/liveness`, `/actuator/health/readiness` | Probes. La readiness incluye `db` y `rabbit`. |
| GET | `/actuator/prometheus` | Métricas (incluye `resilience4j_circuitbreaker_*`). |

Respuesta de orden: `{"id","productId","productName","quantity","unitPrice","total","status","createdAt"}`.

Errores (`{"success": false, "message": "..."}`):

| Código | Causa |
|---|---|
| 400 | Falta `Idempotency-Key`, no es uuid, o el body es inválido (`quantity` < 1, falta `productId`). |
| 404 | El producto no existe en el catálogo, o la orden no existe. |
| 409 | Stock insuficiente (`stock < quantity`). |
| 503 | `{"success": false, "message": "catalog unavailable"}`: el catálogo no responde (timeout, 5xx) o el circuito está abierto. |

El contrato completo está en [`contracts/openapi.yaml`](contracts/openapi.yaml).

## Patrones

### Idempotencia
`orders.idempotency_key` es `UNIQUE` en BD (migración `V1__orders.sql`); no hace falta otra tabla.
- `OrderService.create` busca primero la clave: si existe, devuelve esa orden (200) sin llamar al catálogo.
- Si dos peticiones con la misma clave llegan a la vez, la segunda choca con el `UNIQUE`, se captura `DataIntegrityViolationException` y se devuelve la orden ganadora (200). Nunca hay dos órdenes ni dos eventos.
- La UI genera un uuid por intento y **reutiliza la clave al reintentar con los mismos datos** tras un error; con datos distintos o tras un éxito genera una nueva.
- No se compara el body de la petición repetida con el original (el contrato solo pide devolver la misma orden).

### Outbox y mensajería (RabbitMQ)
- En **una sola transacción** se guardan la orden (`orders`) y el evento (`outbox_event`, migración `V2__outbox_event.sql`). La llamada al catálogo ocurre fuera de la transacción.
- `OutboxPublisher` (`@Scheduled`, cada 1 s) toma las filas pendientes con `FOR UPDATE SKIP LOCKED` (varias réplicas no duplican), las envía y espera la **confirmación del broker** (publisher confirms); solo entonces marca `published_at`. Si el broker falla, la fila queda pendiente y se reintenta: garantía **al menos una vez** (el consumidor es idempotente por `eventId`).
- Contrato del mensaje:

  | Elemento | Valor |
  |---|---|
  | Exchange | `orders` (topic, durable), declarado por order-api al conectar |
  | Routing key | `order.created` |
  | Propiedades | `content_type=application/json`, header `x-event-id` (= `eventId`) |
  | Body | `{"eventId","occurredAt","orderId","productId","quantity","unitPrice","total"}` |

  La cola `report.order-created`, la DLX `orders.dlx` y la DLQ las declara el consumidor (`report-service`).

### Circuit breaker y timeouts hacia catalog-api
`CatalogClient` llama a `GET {CATALOG_API_URL}/api/products/{id}` con un `RestClient` (cliente HTTP del JDK) con **timeout de conexión 2 s y de lectura 3 s**, dentro de un circuit breaker `catalog` de Resilience4j (ventana de 10 llamadas, mínimo 5, abre al 50 % de fallas, 10 s abierto, 3 llamadas de prueba en half-open; ver `application.properties`).
- Timeout, error 5xx o circuito abierto → `CatalogUnavailableException` → **503**.
- 404 del catálogo **no cuenta como falla** del servicio: se traduce a "producto no existe" (404).
- El stock **no se descuenta** en el catálogo (no hay contrato de reserva): solo se valida `stock >= quantity`.

#### Resilience4j: integración elegida
Se usa **`io.github.resilience4j:resilience4j-spring-boot4:2.4.0`**, la integración oficial para Spring Boot 4 publicada en Maven Central (existe desde la 2.4.0, mar-2026; su POM declara Spring Framework 7.0.2 y Spring Boot 4.0.0 como base). Se comprobó que **funciona con Spring Boot 4.1.2 / Spring Framework 7.0.10**: el contexto arranca en el test de integración, el `CircuitBreakerRegistry` se autoconfigura desde `resilience4j.circuitbreaker.instances.catalog.*` (lo verifica un test) y expone métricas Micrometer.
- Se usa **de forma programática** (`circuitBreaker.executeSupplier(...)` dentro de `CatalogClient`), sin anotaciones ni AOP: es más explícito, evita los problemas de proxies y permite probar el cliente con un circuit breaker real de ventana corta.
- Si una versión futura de Boot rompiera la compatibilidad, la alternativa es `resilience4j-circuitbreaker` (core) con un bean `CircuitBreakerRegistry` propio; `CatalogClient` no cambiaría.

### Pact (consumidor)
`CatalogClientPactTest` (pact-jvm `consumer junit5` 4.6.21) usa el `CatalogClient` real contra el mock server de Pact. Consumidor `order-api`, proveedor `catalog-api`, `GET /api/products/{id}` para **200** (declara solo `success` y `data.{id,name,price,stock}`, lo que order-api usa) y **404**. Escribe `order-api/target/pacts/order-api-catalog-api.json` (formato V3). La verificación del proveedor y el broker se integran en las fases 6–7.

### Observabilidad
- Logs ECS por consola (`logging.structured.format.console=ecs`).
- `/actuator/prometheus` para métricas; el export de métricas por OTLP está desactivado (se leen por scraping).
- Trazas OTLP: Spring Boot 4.1 solo crea el exportador si existe `OTEL_EXPORTER_OTLP_ENDPOINT` (la mapea a `management.opentelemetry.tracing.export.otlp.endpoint`); sin ella no exporta nada.
- Cierre ordenado (`server.shutdown=graceful`).

## Variables de entorno

Los valores por defecto sirven para correr en local; no hay secretos reales en el repo.

| Variable | Default | Uso |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/orders` | PostgreSQL |
| `DB_USERNAME` / `DB_PASSWORD` | `postgres` / `postgres` | PostgreSQL |
| `RABBITMQ_HOST` / `RABBITMQ_PORT` | `localhost` / `5672` | RabbitMQ |
| `RABBITMQ_USERNAME` / `RABBITMQ_PASSWORD` | `guest` / `guest` | RabbitMQ |
| `CATALOG_API_URL` | `http://localhost:8081` | catalog-api (`deployment-control`) |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | (vacío) | Activa el export de trazas OTLP |
| `OTEL_SERVICE_NAME` | (vacío) | Nombre de servicio en las trazas |

## Correr en local

Requisitos: JDK 25, Maven 3.9+, Node 24, Docker. En el laboratorio, `. .\tools\env.ps1` activa JDK 25 en la sesión (el Java 8 del sistema tiene prioridad en el PATH).

```bash
# 1. PostgreSQL y RabbitMQ (con consola de administración en http://localhost:15672).
#    Si el 5432 ya está ocupado por otro PostgreSQL, usa otro puerto (-p 5433:5432) y ajusta DB_URL.
docker run -d --name order-pg -p 5432:5432 \
  -e POSTGRES_DB=orders -e POSTGRES_USER=postgres -e POSTGRES_PASSWORD=postgres postgres:17-alpine
docker run -d --name order-rabbit -p 5672:5672 -p 15672:15672 rabbitmq:4-management-alpine

# 2. catalog-api (repo deployment-control) en el puerto 8081 para no chocar con order-api.
#    Puede compartir el PostgreSQL anterior con su propia base. Debe exponer sin JWT
#    GET /api/products/{id} (contrato del catálogo).
docker exec order-pg psql -U postgres -c "CREATE DATABASE deploymentcontroldb"
cd ../deployment-control/backend && SERVER_PORT=8081 mvn spring-boot:run

# 3. order-api (puerto 8080; Flyway crea el esquema al arrancar)
cd order-api && mvn spring-boot:run

# 4. UI en http://localhost:4200 (el proxy envía /api a http://localhost:8080)
cd order-control-ui && npm ci && npm start
```

Probar a mano (usa un id de producto que exista en el catálogo):

```bash
KEY=$(uuidgen)
curl -i -X POST localhost:8080/api/orders -H "Idempotency-Key: $KEY" \
  -H 'Content-Type: application/json' -d '{"productId": 1, "quantity": 2}'   # 201
curl -i -X POST localhost:8080/api/orders -H "Idempotency-Key: $KEY" \
  -H 'Content-Type: application/json' -d '{"productId": 1, "quantity": 2}'   # 200, misma orden
curl -s localhost:8080/api/orders
curl -s localhost:8080/actuator/health/readiness
```

Smoke con k6: `k6 run -e BASE_URL=http://localhost:8080 k6/smoke.js`.

Para ver el mensaje publicado, en la consola de RabbitMQ crea una cola enlazada al exchange `orders` con la routing key `order.created`.

## Tests

```bash
cd order-api && mvn -B verify          # unitarios, slice, Pact, integración (Testcontainers) y JaCoCo
cd order-control-ui && npm ci && npx ng build && npx ng test --watch=false
```

| Tipo | Clase | Qué prueba |
|---|---|---|
| Unitario | `OrderServiceTest` | Total, outbox, stock, idempotencia (incluida la carrera), catálogo no disponible. |
| Unitario | `CatalogClientTest` | Cliente con circuit breaker real: 200, 404 (no es falla), 5xx, apertura del circuito. |
| Unitario | `OutboxPublisherTest` | Mensaje JSON con `x-event-id`; con el broker caído la fila queda pendiente. |
| Slice | `OrderControllerTest` (`@WebMvcTest`, `@MockitoBean`) | Contrato HTTP y errores, incluido el 503 `catalog unavailable`. |
| Contrato | `CatalogClientPactTest` | Pact del consumidor `order-api` → `catalog-api` (200 y 404) en `target/pacts`. |
| Integración | `OrderFlowIntegrationTest` | Testcontainers 2 (`@ServiceConnection`, PostgreSQL + RabbitMQ): crear orden → outbox publicado → mensaje en una cola de prueba; idempotencia sobre BD real; readiness con `db` y `rabbit`; configuración de Resilience4j. |
| UI | `*.spec.ts` (Vitest) | Servicio (ruta relativa e `Idempotency-Key`) y página (lista, creación, errores, reintento con la misma clave). |

Los tests de integración necesitan Docker en marcha. El reporte de cobertura (XML) queda en `order-api/target/site/jacoco/jacoco.xml`. Maven Enforcer exige Java 25+ y prohíbe `log4j-core` < 2.17.1.

## Imágenes Docker

```bash
docker build -t order-control/order-api:dev order-api
docker build -t order-control/ui:dev order-control-ui
```

- **order-api**: multi-stage (`maven:3.9-eclipse-temurin-25` → `eclipse-temurin:25-jre-alpine`), `-Djarmode=tools extract`, usuario no-root uid 10001, `-XX:MaxRAMPercentage=70`. Las pruebas no corren en la imagen (corren en el pipeline con `mvn verify`).
- **Sin AOT cache** (`-XX:AOTCacheOutput`), según la convención ("solo si el entrenamiento funciona sin BD"): se probó el entrenamiento con `-Dspring.context.exit=onRefresh` durante el `docker build` y la aplicación falla al crear `entityManagerFactory` porque Flyway/JPA se conectan a PostgreSQL ya en el refresh del contexto. Se omite en vez de ocultar el error. Se podría habilitar con una BD disponible en el build.
- **UI**: `nginxinc/nginx-unprivileged:alpine` en el puerto 8080, `/healthz` y log de acceso en JSON. No hace proxy de `/api`: lo enruta el gateway APISIX.

## Limitaciones conocidas
- Sin autenticación: la API de órdenes es abierta (como pide el contrato de esta fase).
- `GET /api/orders` no pagina.
- Las filas de `outbox_event` ya publicadas no se purgan.
