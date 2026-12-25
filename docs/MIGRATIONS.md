# Referencia de migraciones a PostgreSQL

El código actual usa PostgreSQL en los cuatro servicios de negocio. Estas notas
conservan la referencia para instalaciones que todavía tengan volúmenes o datos
de los motores anteriores. El arranque normal está en [Desarrollo local](LOCAL-DEVELOPMENT.md).

## Orders y Details Order: MongoDB a PostgreSQL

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

## Products: MySQL a PostgreSQL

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

## Migraciones actuales

- [Customer](../msvc-customer/src/main/resources/db/migration/).
- [Products](../msvc-products/src/main/resources/db/migration/).
- [Orders](../msvc-orders/src/main/resources/db/migration/).
- [Details Order](../msvc-details-order/src/main/resources/db/migration/).
