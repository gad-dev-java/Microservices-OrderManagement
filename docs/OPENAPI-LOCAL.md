# OpenAPI y Swagger UI en local

La pagina central esta en **http://localhost:8080/swagger-ui.html**. En **Select a
definition** puedes elegir Customer, Products, Orders o Details Order. Products se
selecciona inicialmente.

Los cinco proyectos usan springdoc 3.0.3: los cuatro servicios de negocio generan
sus definiciones con el starter MVC y el Gateway muestra Swagger UI con el starter
WebFlux. Todo se activa con `openapi-local`; queda desactivado por defecto.

## Arranque

En los archivos privados `runtime/customer.env`, `products.env`, `orders.env`,
`details-order.env` y `gateway.env`, los perfiles locales son:

```properties
SPRING_PROFILES_ACTIVE=observability-local,openapi-local
```

Con PowerShell 7, JDK 21, Docker Desktop y los `.env` completados, desde la raiz:

```powershell
.\scripts\Start-All.ps1
```

Este comando conserva los perfiles de cada archivo. Si los servicios ya estaban
ejecutandose antes de agregar OpenAPI, deten Gateway y los cuatro servicios de
negocio desde sus terminales/IntelliJ y vuelve a ejecutar el comando. El lanzador
reutiliza instancias existentes, por lo que no recarga sus clases ni sus perfiles.
Config Server, Eureka y OAuth pueden conservar su arranque habitual.

Tambien puedes iniciar los cinco individualmente, una terminal por servicio:

```powershell
.\scripts\Start-Service.ps1 -Service msvc-customer
.\scripts\Start-Service.ps1 -Service msvc-products
.\scripts\Start-Service.ps1 -Service msvc-orders
.\scripts\Start-Service.ps1 -Service msvc-details-order
.\scripts\Start-Service.ps1 -Service msvc-gateway
```

El modificador opcional `-OpenApi` agrega el perfil conservando los anteriores.
Se admite en Gateway y los cuatro servicios de negocio, y rechaza combinarlo con
`observability-cloud`. No modifica el `.env` ni imprime sus valores.

En IntelliJ configura las variables de entorno y ambos perfiles en la configuracion
de ejecucion de cada servicio. Spring no lee los archivos `runtime/*.env` por si solo.

## Definiciones y peticiones desde el Gateway

| Selector | Definicion a traves del Gateway | Servicio que la genera |
| --- | --- | --- |
| Customer | http://localhost:8080/openapi/customer | msvc-customer |
| Products | http://localhost:8080/openapi/products | msvc-products |
| Orders | http://localhost:8080/openapi/orders | msvc-orders |
| Details Order | http://localhost:8080/openapi/details-order | msvc-details-order |

Las cuatro rutas existen solo en `openapi-local` con ambos indicadores de springdoc
habilitados. Usan Eureka (`lb://msvc-*`) para obtener `/v3/api-docs` de cada servicio.
La UI no agrega OAuth, Eureka ni Config Server como definiciones.

El Gateway adapta `servers` a `/` al devolver el JSON. De este modo **Try it out**
envia las peticiones al mismo Gateway, en `/api/v1/**`, y conserva sus rutas,
circuit breakers y autorizacion. No se necesitan cambios de CORS en los servicios.
Se conservan los esquemas, ejemplos y referencias de las definiciones originales.

En **Authorize** introduce solamente el JWT de OAuth local, sin el prefijo `Bearer`.
Swagger lo agrega automaticamente. No se guarda al recargar la pagina.

Las definiciones centralizadas muestran JWT como requisito general y conservan
publicas las operaciones GET de Products y POST de Customer, tal como hace la
seguridad del Gateway. Para las demas operaciones necesitas un token con los roles
que este exige: por ejemplo, `ADMIN` para las consultas de clientes, pedidos y
detalles, y `USER` para crear pedidos/detalles, actualizar cliente/pedido o eliminar
pedidos. La UI no concede permisos ni cambia estas reglas.

Si una definicion devuelve 404, comprueba que el servicio correspondiente haya
arrancado con `openapi-local`. Si devuelve 502 o 503, verifica su disponibilidad, definicion y registro
en Eureka. La seguridad local permite GET a Swagger y a las cuatro definiciones;
no abre el resto de Actuator ni las rutas de negocio protegidas.

## Acceso individual opcional

Los servicios de negocio conservan sus URLs originales:

| Servicio | Swagger UI | Definicion JSON |
| --- | --- | --- |
| Customer | http://localhost:18032/swagger-ui.html | http://localhost:18032/v3/api-docs |
| Products | http://localhost:18031/swagger-ui.html | http://localhost:18031/v3/api-docs |
| Orders | http://localhost:18033/swagger-ui.html | http://localhost:18033/v3/api-docs |
| Details Order | http://localhost:18034/swagger-ui.html | http://localhost:18034/v3/api-docs |

La version YAML individual esta en `/v3/api-docs.yaml`. Estas URLs acceden
directamente al servicio y documentan su autenticacion propia; la pagina central
es la que usa las reglas del Gateway para ejecutar peticiones.

## Azure y CI/CD

Las cinco aplicaciones conservan en Azure el perfil `observability-cloud` y sus
`params.msvc-*.json` fuerzan:

```text
SPRINGDOC_API_DOCS_ENABLED=false
SPRINGDOC_SWAGGER_UI_ENABLED=false
```

Sin `openapi-local` no se crean las rutas ni la excepcion de seguridad documental
del Gateway. Los indicadores en `false` tambien las desactivan si ese perfil se
activara por error. Cada JAR desactiva la documentacion por defecto.

El CI/CD habitual publica el codigo cuando lo subas. Los indicadores explicitos de
las plantillas se aplican al ejecutar `Deploy-All.ps1`. Este cambio local no ejecuta
despliegues ni modifica recursos de Azure.

Dependabot conserva springdoc en 3.0.x mientras Spring Boot permanezca en 4.0.x.

## Verificacion

En cada uno de los cinco proyectos puedes ejecutar:

```powershell
.\mvnw.cmd verify
```

Las pruebas del Gateway comprueban la UI y sus recursos, las cuatro definiciones,
la adaptacion del origen y los requisitos JWT, el paso de una peticion de negocio,
los errores del servicio origen y la ausencia de acceso documental sin el perfil
o con los indicadores desactivados. Usan un servidor HTTP de prueba y la seguridad
real del Gateway con proveedores OAuth de prueba.

Referencias: [propiedades de springdoc](https://springdoc.org/properties.html),
[starter WebFlux](https://springdoc.org/#spring-webflux-support) y
[compatibilidad con Spring Boot](https://springdoc.org/faq.html#what-is-the-compatibility-matrix-of-springdoc-openapi-with-spring-boot).
