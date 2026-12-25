# Microservices Order Management

## Configuracion local con archivos `.env`

Config Server usa el perfil `git` para leer los YAML del repositorio remoto
`https://github.com/gad-dev-java/configs-msvcs`, rama `master`. Esos YAML contienen
referencias como `${CUSTOMER_DB_PASSWORD}`. Cada microservicio recibe sus propios
valores al arrancar; Config Server no necesita las contrasenas de las bases de datos
ni la clave privada de OAuth. La copia en `config-server/src/main/resources/config`
queda disponible para el perfil alternativo `native`.

Los archivos reales estan en `runtime/*.env` y Git los ignora. Las plantillas
`runtime/*.env.example` se pueden versionar. En esta copia de trabajo los archivos
locales ya contienen los valores que se usaban antes de externalizar la configuracion.
En un clon nuevo, copia cada plantilla a su nombre sin `.example` y completa los valores.

| Servicio | Archivo local |
| --- | --- |
| config-server | `runtime/config-server.env` |
| eureka-server | `runtime/eureka-server.env` |
| msvc-customer | `runtime/customer.env` |
| msvc-products | `runtime/products.env` |
| msvc-orders | `runtime/orders.env` |
| msvc-details-order | `runtime/details-order.env` |
| msvc-oauth | `runtime/oauth.env` |
| msvc-gateway | `runtime/gateway.env` |

Los nombres distinguen mayusculas de minusculas en Linux. Usa una variable por linea
(`NOMBRE=valor`), comentarios en lineas que empiecen por `#` y valores entre comillas
simples si incluyen caracteres especiales. El script acepta comillas simples o dobles
exteriores y trata el contenido como texto literal: no ejecuta comandos ni expande
referencias a otras variables. No admite valores en varias lineas ni comentarios al
final de una asignacion. Mantiene los valores fuera de sus mensajes.

`CONFIG_SERVER_URL` indica la direccion de Config Server para cada cliente. Su valor
local es `http://localhost:8888`; el `application.yml` usa esa variable en su importacion.

### Arranque en Windows

Para levantar todo desde **PowerShell 7**, con JDK 21, Docker Desktop y tus `.env`
completados, ejecuta desde la raiz del repositorio:

```powershell
.\scripts\Start-All.ps1
```

El lanzador inicia el Compose de observabilidad y espera a Prometheus, Grafana,
Jaeger y su receptor OTLP. Luego inicia y espera salud `UP` en este orden:
Config Server, Eureka, Customer, Products, Orders, Details Order, OAuth y Gateway.
Antes de avanzar tambien confirma el registro de cada uno de los seis clientes
`msvc-*` en Eureka. PostgreSQL y Redis los levanta el Compose de cada servicio
mediante `Start-Service.ps1`, como en el arranque individual.

Los procesos quedan en segundo plano, sin ventanas adicionales. Se mantienen los
perfiles de `runtime/*.env`, incluido `openapi-local` en Gateway y los cuatro
servicios de negocio. Los logs de cada arranque estan en `runtime/local-services/<fecha>/`,
separados en `<servicio>.out.log` y `<servicio>.err.log`. Ese directorio completo,
incluido el registro de PID, esta excluido de Git.

Si alguno falla o excede el tiempo de espera, el lanzador no inicia los siguientes;
los que ya arrancaron permanecen activos. Revisa sus logs, corrige el problema y
repite el comando: reutiliza sus propios procesos sin duplicarlos. Si una instancia
fue iniciada manualmente o desde IntelliJ, tambien la reutiliza cuando responde
salud `UP` y sus metricas Prometheus contienen la etiqueta `application` esperada.
No adopta su PID ni la termina con `-Stop`: sigue bajo el control de su terminal o
IntelliJ. Para que el lanzador la gestione, detenla alli y repite el arranque.
Si no puede confirmar salud e identidad, se detiene sin modificar ese proceso.
Los puertos esperados son los habituales
del proyecto (8888, 8761, 18032, 18031, 18033, 18034, 9100 y 8080).

Para un primer arranque que requiera descargar dependencias puedes aumentar la
espera por comprobacion, de 300 a 600 segundos:

```powershell
.\scripts\Start-All.ps1 -StartupTimeoutSeconds 600
```

Para detener los procesos creados por este lanzador, en orden inverso, y parar
el Compose de observabilidad:

```powershell
.\scripts\Start-All.ps1 -Stop
```

La parada termina el arbol de procesos PowerShell/Maven/Java de cada servicio
registrado, tras comprobar su PID, fecha y comando. Conserva los volumenes y no
para los contenedores PostgreSQL/Redis. Cerrar la terminal o pulsar Ctrl+C una vez
que el lanzador termino no detiene los procesos de segundo plano; usa `-Stop`.
Este script trabaja solo en local y no ejecuta despliegues en Azure.

Tambien puedes iniciar cada servicio individualmente:

Necesitas JDK 21 y Docker Desktop en funcionamiento. Desde la raiz del repositorio,
ejecuta cada servicio en una terminal PowerShell independiente:

```powershell
.\scripts\Start-Service.ps1 -Service config-server
```

Cuando Config Server haya arrancado, inicia Eureka:

```powershell
.\scripts\Start-Service.ps1 -Service eureka-server
```

Despues inicia los servicios de negocio, OAuth y, finalmente, gateway:

```powershell
.\scripts\Start-Service.ps1 -Service msvc-customer
.\scripts\Start-Service.ps1 -Service msvc-products
.\scripts\Start-Service.ps1 -Service msvc-orders
.\scripts\Start-Service.ps1 -Service msvc-details-order
.\scripts\Start-Service.ps1 -Service msvc-oauth
.\scripts\Start-Service.ps1 -Service msvc-gateway
```

El script carga solo el archivo correspondiente al servicio, ejecuta su Maven Wrapper
con `spring-boot:run` y restaura el entorno anterior al terminar. Puedes proporcionar
otro archivo con `-EnvFile ruta/al/archivo.env`.

Spring Boot inicia las bases de datos y Redis mediante los archivos Compose existentes.
El script proporciona la ruta absoluta de ese Compose y sus variables de entorno.
Los microservicios Java se ejecutan en el equipo y se conectan a los puertos publicados
en `localhost`. Customer usa `ddl-auto: none`; products usa `ddl-auto: validate`
y Flyway para crear y actualizar el esquema.

El archivo `runtime/config-server.env` activa `SPRING_PROFILES_ACTIVE=git`.
La URL, la rama y la clonacion al arrancar estan configuradas en
`config-server/src/main/resources/application-git.yml`. Config Server lee GitHub;
no lee los cambios sin publicar de `D:\github\configs-msvcs`.

La copia local de ese repositorio tambien se actualizo con los placeholders. Publica
primero esos cambios en la rama `master` del repositorio de configuracion y luego
arranca o reinicia Config Server. No subas los archivos `.env` alli. Para este
repositorio publico no hace falta configurar un usuario ni un token de GitHub.

Los archivos `.env` de los demas servicios se mantienen iguales: `CONFIG_SERVER_URL`
apunta a Config Server, y sus credenciales y claves se resuelven dentro de cada
microservicio. Config Server entrega las referencias `${VARIABLE}` desde GitHub.

Si quieres usar los YAML incluidos en la aplicacion sin consultar GitHub, cambia
temporalmente `SPRING_PROFILES_ACTIVE` a `native` en `runtime/config-server.env`.

Si arrancas desde IntelliJ sin el script, configura las variables en la configuracion
de ejecucion de cada servicio, incluido el perfil `git` en Config Server. Spring Boot
no carga automaticamente un archivo `.env` por existir en una carpeta.

### Valores que deben coincidir

- Las credenciales `CUSTOMER_DB_*`, `PRODUCTS_DB_*`, `ORDERS_DB_*` y
  `DETAILS_ORDER_DB_*` se usan tanto en cada microservicio como para inicializar
  su base PostgreSQL en Compose.
- Los cuatro servicios usan PostgreSQL 15, con bases y usuarios separados.
  Los puertos locales son: customer `5432`, products `5433`, orders `5434`
  y details-order `5435`. Products ya no necesita `PRODUCTS_DB_ROOT_PASSWORD`.
- Orders y details-order usan `*_DB_URL`, `*_DB_USERNAME` y `*_DB_PASSWORD`.
  Las variables anteriores `ORDERS_MONGO_*` y `DETAILS_ORDER_MONGO_*` se sustituyen
  por estas variables PostgreSQL.
- `OAUTH_CLIENT_SECRET` debe tener el mismo valor en `oauth.env` y `gateway.env`.
- `OAUTH_PUBLIC_KEY` debe coincidir en `customer.env`, `orders.env` y `oauth.env`.
  `OAUTH_PRIVATE_KEY` solo se configura en `oauth.env`. El codigo actual espera las
  claves RSA en Base64, en una sola linea y sin encabezados PEM.

Cambiar una contrasena en el `.env` no cambia automaticamente la de una base de datos
que ya tiene un volumen inicializado. En ese caso actualiza tambien la credencial
en la base de datos; no es necesario borrar sus datos.

### Plataforma y actualizaciones de seguridad

Los ocho servicios usan Java 21, Spring Boot 4.0.11 y Spring Cloud 2025.1.6.
Los starters y las pruebas estan adaptados a Spring Boot 4 y Testcontainers 2.
Jackson 3 se utiliza para JSON y cache; JJWT 0.13.0 verifica las firmas de los tokens.
La cache conserva los tipos de DTO con una lista de tipos permitidos y utiliza el
prefijo `<servicio>::v2::` para separar los valores del formato anterior sin borrarlos.
Orders y details-order usan ahora `::v3::` para aislar la cache de sus nuevas bases
PostgreSQL de los pedidos que estaban en MongoDB, sin vaciar Redis.
Apache HttpClient 5.6.4/Core 5.4.3 y Guava 33.8.0-jre (Eureka) corrigen
hallazgos de las dependencias transitivas de la plataforma.

Las imagenes usan Temurin Java 21 sobre Alpine y actualizan sus paquetes con
`apk upgrade --no-cache`. El CI analiza la imagen antes de publicarla con Trivy
0.77.0 y bloquea hallazgos HIGH/CRITICAL, incluidos los que no tienen correccion.
El resultado depende de la base de vulnerabilidades vigente en cada ejecucion.

Dependabot mantiene las ramas Boot 4.0.x, Cloud 2025.1.x y JJWT 0.13.x y agrupa sus
actualizaciones. Las migraciones mayores de Maven y de la imagen Java se revisan
manualmente. Las actualizaciones mayores de GitHub Actions siguen llegando como
PR separados. Estos limites no sustituyen la revision de alertas de seguridad.

Orders y details-order utilizan Spring Data JPA y Flyway sobre PostgreSQL.
Los UUID siguen siendo los identificadores publicos; no se crean relaciones JPA
ni claves foraneas entre bases de distintos microservicios.
Gateway utiliza `spring.cloud.gateway.server.webflux.*`.
Los archivos equivalentes del repositorio Git `configs-msvcs` deben publicarse
junto con esta version para usar el perfil `git`.

### Pruebas con Testcontainers

Las pruebas de contexto de customer, products, orders, details-order y oauth
levantan Redis con Testcontainers. Cada servicio importa su
`RedisTestConfiguration`, que declara el contenedor como bean de prueba y usa
`@ServiceConnection(name = "redis")` para configurar la conexion con un puerto
dinamico. Spring administra su inicio y parada junto con el contexto de pruebas.
Cada servicio comprueba una escritura y lectura reales mediante su `CacheManager`.

Para ejecutar las pruebas necesitas Docker en funcionamiento, sin levantar Redis
manualmente ni configurar su host o puerto en `application-test.yml`. Desde la
carpeta del servicio, ejecuta `./mvnw verify` (`./mvnw.cmd verify` en PowerShell).
El CI ejecuta el mismo comando Maven y ya no declara Redis en `services`.
Customer, products, orders y details-order utilizan PostgreSQL 15 con Testcontainers.
Customer ya no usa H2 para sus pruebas de contexto.

### Migracion de Orders y Details Order a PostgreSQL

Ambos servicios crean su esquema mediante `V1` de Flyway y Hibernate lo valida
con `ddl-auto=validate`. Los importes usan `NUMERIC(19,2)`, los identificadores
usan `UUID` y los estados se guardan por nombre. `order_date` conserva la cadena
`yyyy-MM-dd HH:mm:ss` (VARCHAR de 19 caracteres) para mantener el contrato existente.
Las referencias a customer, order y product siguen siendo UUID de otros servicios;
las comprobaciones entre servicios se mantienen mediante sus APIs.

Los archivos `runtime/orders.env` y `runtime/details-order.env` necesitan las nuevas
variables `ORDERS_DB_USERNAME`/`ORDERS_DB_PASSWORD` y
`DETAILS_ORDER_DB_USERNAME`/`DETAILS_ORDER_DB_PASSWORD`. Las URL por defecto son:

```dotenv
ORDERS_DB_URL=jdbc:postgresql://localhost:5434/msvc-orders
DETAILS_ORDER_DB_URL=jdbc:postgresql://localhost:5435/msvc-details-order
```

Para Azure se puede utilizar un servidor PostgreSQL con bases distintas para cada
servicio y usuarios con acceso solo a su propia base. Define la URL JDBC de cada
base con `?sslmode=require`; las plantillas de Container Apps ya utilizan los
nombres `*_DB_*` y mantienen el secreto `db-password`.

Antes de arrancar con el perfil `git`, publica los cambios de `msvc-orders.yml` y
`msvc-details-order.yml` de `configs-msvcs` y reinicia Config Server. Con `native`
se usa la copia incluida en este repositorio. Actualiza tambien las imagenes de los
dos microservicios antes de desplegar las plantillas: una imagen anterior espera MongoDB.

Esta migracion crea bases PostgreSQL nuevas; no importa pedidos anteriores de MongoDB.
Los volumenes MongoDB existentes se conservan. Si tienes datos que conservar, detén
las escrituras, respalda y exporta ambas colecciones e importa los registros
manteniendo sus UUID, fechas, estados e importes. Los UUID BSON anteriores usaban
`java-legacy`: utiliza esa representacion al exportarlos, no reinterpretes sus bytes
como UUID estandar. Compara UUID, conteos e importes antes de cambiar los servicios.
No ejecutes `docker compose down -v` para hacer esta migracion.

### Compose manual e imagenes Docker

Products usa PostgreSQL con Flyway habilitado tanto en ejecucion como en sus pruebas
de integracion. Su esquema utiliza `BIGINT` con identidad y UUID nativo. Las pruebas
usan PostgreSQL 15 con Testcontainers y validan el esquema real, sin H2.

La migracion de motor inicia una base PostgreSQL nueva y aplica `V1` y `V2` (20
productos de ejemplo). No convierte automaticamente datos de una base MySQL previa.
Si conservas datos de MySQL, exporta e importa sus productos manteniendo los UUID
publicos, ajusta la secuencia de IDs tras importar y verifica conteos e importes antes
de cambiar el servicio. Los volumenes anteriores no se borran ni se reutilizan para
PostgreSQL. Las migraciones actualizadas no deben ejecutarse contra MySQL.

Para usar el perfil `git`, publica la configuracion PostgreSQL de `msvc-products.yml`
del repositorio `configs-msvcs` junto con la version nueva del servicio. La version
anterior de products espera MySQL, por lo que se deben coordinar ambos cambios.

Para arrancar solo las dependencias de customer desde la raiz:

```powershell
docker compose --env-file ./runtime/customer.env -f ./msvc-customer/compose.yaml up -d
```

Usa el archivo equivalente para products, orders o details-order. `--env-file` permite
que Compose sustituya las referencias de su seccion `environment`.

Al ejecutar una imagen Java, `docker run --env-file ...` o `env_file:` en el servicio
Compose inyectan los valores en el contenedor. Los archivos preparados aqui contienen
direcciones para ejecucion local de Java. Dentro de Docker debes configurar tambien
la red y las direcciones de Config Server, Eureka, bases de datos y Redis: `localhost`
corresponde al propio contenedor. Los Compose actuales levantan dependencias, no toda
la aplicacion Java dentro de Docker.

Las credenciales se proporcionan al ejecutar la aplicacion; no deben copiarse al
Dockerfile, al JAR ni a los workflows que solo compilan y publican las imagenes.
Los `.env` son archivos de texto locales, no un almacen cifrado. Para un despliegue
puedes usar secretos montados como archivos con Spring `configtree:` o el gestor
de secretos de tu plataforma. Externalizar los valores no los elimina del historial
previo de Git; reemplaza las credenciales expuestas antes de usarlas en un entorno real.

## Documentacion OpenAPI local

Gateway centraliza las definiciones de Customer, Products, Orders y Details Order
en [Swagger UI local](http://localhost:8080/swagger-ui.html), con un selector de API.
Gateway y los cuatro servicios usan el perfil `openapi-local` y `observability-local`.
Consulta [arranque, URLs y uso de JWT](docs/OPENAPI-LOCAL.md). Las plantillas de Azure
mantienen la documentacion desactivada.

## Prueba E2E del flujo completo

El workflow **E2E - Order Management** levanta los ocho servicios en Docker y valida
registro/login OAuth, consulta de productos, creacion de pedido y detalle,
actualizacion del total, permisos y cache. Se ejecuta en PR/push a `master` y manualmente.
Usa credenciales temporales, no publica puertos y elimina su entorno al terminar.

```powershell
python tests/e2e/run.py
```

Requiere JDK 21, Python 3.11+ y Docker con Compose v2. Consulta
[el flujo, reportes y configuracion del check obligatorio](tests/e2e/README.md).
