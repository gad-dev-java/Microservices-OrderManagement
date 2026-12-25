# Order Management · Microservicios con Spring Boot

Backend de gestión de pedidos dividido en ocho servicios. Permite registrar clientes,
autenticarlos con OAuth2, consultar un catálogo, crear pedidos y sus detalles y
actualizar su total. Cada servicio de negocio administra su propia base de datos.

El proyecto incluye CI/CD, pruebas con contenedores, una E2E del recorrido completo,
Swagger centralizado y observabilidad de los ocho servicios.

[Arquitectura](#arquitectura) · [Arranque local](#arranque-local) ·
[API y demo](#api-y-demo) · [Pruebas y CI/CD](#pruebas-y-cicd) ·
[Observabilidad](#observabilidad) · [Guías](#guías)

## Arquitectura

```mermaid
flowchart TB
    client["Cliente / Swagger UI"] --> gateway["Gateway · WebFlux"]
    client -->|OAuth2 Authorization Code| oauth["OAuth · JWT / JWKS"]
    gateway -.->|JWKS| oauth
    gateway --> customer["Customer"]
    gateway --> products["Products"]
    gateway --> orders["Orders"]
    gateway --> details["Details Order"]
    oauth -->|Feign| customer
    details -->|Feign| products
    details -->|Feign| orders
    orders -->|Feign| details
    customer --> postgres["PostgreSQL · 4 bases independientes"]
    products --> postgres
    orders --> postgres
    details --> postgres
    customer -.-> redis["Redis · caché por servicio"]
    products -.-> redis
    orders -.-> redis
    details -.-> redis
    oauth -.-> redis
    git["Repositorio configs-msvcs"] --> config["Config Server"]
    config -.->|Configuración| gateway
    eureka["Eureka · registro y descubrimiento"] -.-> gateway
```

Gateway, OAuth y los cuatro servicios de negocio consumen configuración de Config
Server y se registran en Eureka. OpenFeign resuelve las llamadas internas mediante
descubrimiento de servicios. Los identificadores públicos son UUID; las referencias
entre servicios se comprueban por HTTP.

En desarrollo hay cuatro contenedores PostgreSQL y cinco Redis independientes.
El diagrama agrupa el almacenamiento; cada servicio de negocio conserva su base.
La E2E usa un PostgreSQL con cuatro bases y un Redis con cinco bases lógicas.

### Responsabilidad de cada servicio

| Servicio | Puerto local | Responsabilidad | Persistencia/caché |
| --- | ---: | --- | --- |
| `config-server` | 8888 | Configuración centralizada desde Git; perfil `native` disponible | Repositorio de configuración |
| `eureka-server` | 8761 | Registro y descubrimiento de los seis clientes | Registro en memoria |
| `msvc-gateway` | 8080 | Entrada HTTP, autorización, enrutamiento y Swagger central | — |
| `msvc-oauth` | 9100 | Login, Authorization Code, emisión de JWT y publicación de JWKS | Redis; consulta Customer |
| `msvc-customer` | 18032 | Registro de clientes, credenciales, roles y permisos | PostgreSQL + Redis |
| `msvc-products` | 18031 | Catálogo con filtros, paginación y consulta por UUID | PostgreSQL + Redis |
| `msvc-orders` | 18033 | Pedidos asociados al cliente del JWT, estado y total | PostgreSQL + Redis |
| `msvc-details-order` | 18034 | Detalles con cantidad y precio; valida pedido, producto y stock | PostgreSQL + Redis |

### Tecnologías

| Capa | Herramientas |
| --- | --- |
| Aplicaciones | Java 21, Spring Boot 4.0.x, Spring Cloud 2025.1.x, Maven Wrapper |
| Comunicación y resiliencia | Spring Cloud Gateway WebFlux, Eureka, OpenFeign, Resilience4j |
| Identidad | Spring Security, OAuth2/OIDC, JWT RSA, roles `USER` y `ADMIN` |
| Datos | PostgreSQL 15, Spring Data JPA, Flyway, Redis |
| Pruebas | JUnit, Mockito, MockMvc/WebTestClient, Testcontainers, E2E HTTP con Compose |
| Calidad y entrega | GitHub Actions, JaCoCo, SonarQube Cloud, Trivy, Dependabot, Docker Hub |
| Observabilidad | Actuator, Micrometer, OpenTelemetry, Prometheus, Grafana y Jaeger; Grafana Cloud en Azure |
| Despliegue | Docker y plantillas ARM de Azure Container Apps |

Las versiones concretas se definen en los `pom.xml`, Dockerfile y workflows.

## Arranque local

### Requisitos

- **JDK 21** configurado en `JAVA_HOME`/`PATH`.
- **Docker Desktop** con contenedores Linux y Docker Compose v2.
- **PowerShell 7.2+ en Windows** para los scripts de desarrollo.
- **Python 3.11+** para ejecutar la E2E localmente.
- Git y acceso a Maven Central, Docker Hub y al repositorio público de configuración.

Maven se descarga mediante el Wrapper incluido. Las bases, Redis y las herramientas
de observabilidad se levantan con Compose.

### Primera ejecución en Windows

```powershell
git clone https://github.com/gad-dev-java/Microservices-OrderManagement.git
cd Microservices-OrderManagement

# Una sola vez: genera los .env locales, contraseñas y claves OAuth.
.\scripts\Initialize-Local.ps1

# Inicia observabilidad y los ocho servicios, esperando salud y registro.
.\scripts\Start-All.ps1
```

El inicializador crea archivos solo en una configuración nueva. Si los nueve `.env`
ya existen, los conserva. Si encuentra una configuración parcial, pide completarla
manualmente antes de crear archivos. Los valores generados quedan excluidos de Git.

Si utilizas bases locales que ya tenían volúmenes, sus credenciales deben coincidir
con los `.env`; usa la [guía de configuración local](docs/LOCAL-DEVELOPMENT.md).

El arranque sigue este orden: **observabilidad → Config Server → Eureka → Customer →
Products → Orders → Details Order → OAuth → Gateway**. Los procesos Java se ejecutan
en segundo plano; sus dependencias de datos, dentro de Docker.

### Accesos

| Herramienta | URL |
| --- | --- |
| Gateway / API | http://localhost:8080 |
| Swagger centralizado | http://localhost:8080/swagger-ui.html |
| Registro Eureka | http://localhost:8761 |
| Dashboard Grafana | http://localhost:3000/d/order-gateway-products |
| Targets de Prometheus | http://localhost:9090/targets |
| Trazas Jaeger | http://localhost:16686 |

Grafana usa el usuario `admin` y la contraseña de `infra/observability/.env`.
En Swagger, **Select a definition** permite elegir los cuatro servicios de negocio.

### Parada y reinicio

```powershell
.\scripts\Start-All.ps1 -Stop
```

Se detienen los procesos creados por el lanzador y el Compose de observabilidad.
Los contenedores PostgreSQL/Redis y sus datos se conservan. Cerrar la terminal no
detiene los procesos de segundo plano.

El lanzador también reutiliza instancias saludables abiertas desde IntelliJ u otra
terminal, pero estas siguen bajo el control de su origen. Para recargar código o
perfiles, reinícialas allí y vuelve a ejecutar `Start-All.ps1`.

Los logs quedan en `runtime/local-services/<fecha>/`. Para iniciar un único servicio:

```powershell
.\scripts\Start-Service.ps1 -Service msvc-products
```

## API y demo

El recorrido es: **registrar cliente → autenticarlo → consultar productos → crear
pedido → crear detalle → actualizar total → consultar el resultado**.

### Consultar productos

```powershell
$baseUrl = 'http://localhost:8080'
$catalogo = Invoke-RestMethod "$baseUrl/api/v1/products?size=5&stock=2"
$catalogo.data.content | Select-Object uuid_product, name, price, stock
```

La respuesta paginada JSON contiene `data.content` y `data.page`. Desde Swagger
puedes ejecutar la misma consulta mediante **Try it out → Execute**.

### Registrar un cliente de prueba

```powershell
$baseUrl = 'http://localhost:8080'
$email = "demo-$([guid]::NewGuid().ToString('N').Substring(0,8))@example.invalid"
$body = @{
    name = 'Cliente'
    last_name = 'Demo'
    email = $email
    password = 'DemoLocal!2026'
    phone = '987654321'
} | ConvertTo-Json

$cliente = Invoke-RestMethod -Method Post "$baseUrl/api/v1/customers" `
    -ContentType 'application/json' -Body $body
$cliente.data
```

Los clientes registrados reciben `ROLE_USER`. Las consultas administrativas requieren
`ROLE_ADMIN`. En Swagger, **Authorize** recibe el JWT de OAuth sin escribir `Bearer`.
El flujo habilitado es Authorization Code; la E2E automatiza login, PKCE y canje del código.

Consulta [los ejemplos del pedido y sus detalles](docs/API-EXAMPLES.md) para las
peticiones autenticadas, respuestas esperadas y permisos. La creación de pedidos
admite [Idempotency-Key con PostgreSQL](docs/ORDER-IDEMPOTENCY.md) para evitar duplicados al reintentar.

![Swagger UI centralizado en Gateway, con Products seleccionado](docs/images/swagger-gateway.jpg)

### Probar el recorrido completo automáticamente

En Windows o Linux, desde la raíz, con JDK 21, Python y Docker disponibles:

```powershell
python tests/e2e/run.py
```

La prueba prepara credenciales temporales, compila el checkout y levanta los ocho
servicios con datos aislados, sin publicar puertos. Ejecuta **15 comprobaciones**,
incluidos permisos y caché, y elimina su entorno al terminar. No necesita preparar
los `.env` de desarrollo ni las credenciales de Azure.

[Detalle del flujo, resultados JUnit y ejecución E2E](tests/e2e/README.md).

## Pruebas y CI/CD

Cada servicio tiene un CI reutilizable que ejecuta Maven, guarda pruebas y cobertura
JaCoCo y construye/analiza su imagen Docker. SonarQube Cloud comprueba el Quality
Gate cuando se ejecuta el análisis configurado en `master`. Trivy bloquea hallazgos
`HIGH`/`CRITICAL` con corrección disponible. Dependabot propone actualizaciones agrupadas.

Las imágenes aprobadas se publican en Docker Hub con etiquetas SHA; las etiquetas
Git `vX.Y.Z` permiten publicar versiones semánticas. El CD de Azure se ejecuta cuando
está habilitado con `AZURE_DEPLOY_ENABLED`, usando imágenes identificadas por SHA.

La E2E es un workflow independiente en PR, push a `master` y ejecución manual.
El check **Flujo E2E completo** puede marcarse como obligatorio para fusionar PR.
El CD conserva su dependencia del CI de cada servicio.

Para ejecutar las pruebas de un servicio:

```powershell
Push-Location msvc-products
.\mvnw.cmd verify
Pop-Location
```

Las pruebas de integración usan PostgreSQL/Redis con Testcontainers y puertos
dinámicos. Los reportes están en `target/surefire-reports` y `target/site/jacoco`.
La E2E guarda JUnit y logs en `tests/e2e/reports/<id>/`; GitHub los conserva como artifact.

## Observabilidad

En local, Prometheus consulta `/actuator/prometheus`, Spring exporta trazas OTLP a
Jaeger y Grafana consulta ambas fuentes. El dashboard permite filtrar por servicio
y ver estado, peticiones, errores HTTP, percentiles de latencia y memoria JVM.
Los logs de consola incluyen identificadores de correlación de traza.

![Grafana local mostrando los ocho servicios UP, peticiones, errores y p95](docs/images/grafana-overview.jpg)

Las capturas corresponden al entorno local con tráfico de desarrollo. “Sin tráfico”
indica ausencia de muestras para ese intervalo; las capturas no son un benchmark.

En Azure, el perfil `observability-cloud` envía métricas y trazas directamente desde
Spring a Grafana Cloud mediante OTLP. Swagger se mantiene desactivado. Las guías
de observabilidad y despliegue detallan su configuración.

## Alcance actual del ejemplo

- El total del pedido se actualiza a partir de un detalle por llamada. Ese `PUT`
  cambia su estado a `DELIVERED`, según el contrato actual.
- Details Order comprueba stock y conserva el precio del producto al crear el detalle.
- Cada servicio administra su transacción y su base; la coordinación del flujo se
  realiza mediante las llamadas HTTP descritas y verificadas por la E2E.

## Guías

| Documento | Contenido |
| --- | --- |
| [Desarrollo local](docs/LOCAL-DEVELOPMENT.md) | `.env`, perfiles, claves, puertos, IntelliJ y solución de problemas |
| [Ejemplos de API](docs/API-EXAMPLES.md) | Permisos, peticiones y resultado del pedido |
| [Idempotencia de pedidos](docs/ORDER-IDEMPOTENCY.md) | Claves por cliente, transacciones y pruebas de concurrencia/reintento |
| [OpenAPI local](docs/OPENAPI-LOCAL.md) | Swagger central, cuatro definiciones y bloqueo en Azure |
| [Prueba E2E](tests/e2e/README.md) | Entorno aislado, OAuth real, 15 comprobaciones y reports |
| [Observabilidad](infra/observability/README.md) | Prometheus, Grafana, Jaeger y dashboard |
| [Despliegue Azure](infra/azure/README-all.md) | Plantillas, permisos de bases, imágenes versionadas y operación |
| [Migraciones de datos](docs/MIGRATIONS.md) | Referencia de los cambios anteriores de MySQL/MongoDB a PostgreSQL |
| [Repositorio de configuración](https://github.com/gad-dev-java/configs-msvcs) | YAML consumidos por Config Server con el perfil `git` |
