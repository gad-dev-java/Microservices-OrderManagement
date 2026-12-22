# Propuesta de despliegue en Azure

Estado: plan de desarrollo; no se han aprovisionado recursos.

Revision del paso 1 completada el 22 de diciembre de 2026:
[comprobaciones y pendientes](AZURE-STEP-1.md). Canada Central es la region candidata
para el laboratorio completo y temporal. Suscripcion activa, un entorno disponible
y PostgreSQL B1ms anunciado. Faltan registrar Microsoft.DocumentDB, comprobar el
saldo/vencimiento en Sponsorships y validar la admision final de Redis B0 y Free Tier.
El objetivo actual es probar durante unas horas y retirar los recursos de pago al
terminar, conservando antes los datos elegidos y confirmando el alcance del borrado.
Las cifras mensuales mas abajo describen escenarios anteriores, no una nueva
autorizacion para mantener los servicios encendidos entre pruebas.

## Base verificada

- Java 21, Spring Boot 3.4.4 y ocho servicios con imagenes publicadas en Docker Hub.
- Customer y products usan PostgreSQL; products se migro desde MySQL.
- Products pasa `mvn clean verify`: 82 pruebas, incluidas 70 pruebas de repositorio
  en PostgreSQL 15 con Testcontainers. Flyway aplica V1/V2, genera IDs y UUID nativos
  y carga los 20 productos de ejemplo. Hibernate valida el esquema.
- Orders y details-order usan MongoDB. Los servicios mantienen sus datos separados.
- El CI publica etiquetas `sha-<commit>` que se reutilizaran en CD.
- La suscripcion Azure for Students estaba activa con limite de gasto habilitado.
  El usuario confirmo USD 100 disponibles. Eso es credito para consumo, no un
  presupuesto mensual ni una garantia de que todos los recursos sean gratuitos.

## Arquitectura propuesta

| Recurso | Uso | Separacion |
| --- | --- | --- |
| Un entorno Azure Container Apps, perfil Consumption | Config Server, Eureka y microservicios | Una Container App por servicio |
| Un Azure Database for PostgreSQL Flexible Server | Customer y products | Bases `msvc-customers` y `msvc-products`, cada una con su usuario y permisos |
| Un cluster Azure DocumentDB compatible con MongoDB | Orders y details-order | Bases `msvc-orders` y `msvc-details-order`, con permisos por servicio |
| Una instancia Azure Managed Redis | Cache compartida de los servicios que ya usan Redis | Prefijos de claves por servicio; no compartir las entradas ni usar numeros de BD como aislamiento |
| Secretos de Container Apps, con referencias a Key Vault cuando se habilite | Contrasenas, clave privada y secreto OAuth | Cada aplicacion recibe solo lo que necesita |

Compartir servidores reduce infraestructura, manteniendo bases logicas independientes.
Los servicios comparten capacidad y disponibilidad del servidor, y no accederan a las
tablas o colecciones de los demas. El aislamiento mediante prefijos Redis evita
colisiones, pero no sustituye la autorizacion del servidor.

Docker Hub se mantiene como registro. La infraestructura se definira con Bicep;
las imagenes se actualizaran desde GitHub Actions con autenticacion OIDC y una
identidad para despliegues con permisos limitados al entorno de desarrollo.

## Orden de implementacion

1. **Cerrar la migracion local**: revisar y publicar coordinadamente el servicio
   products y su YAML en `configs-msvcs`. La version anterior sigue esperando MySQL.
   No reutilizar un volumen MySQL para PostgreSQL ni borrar volumenes anteriores.
   Si existen datos fuera de este entorno, importar preservando IDs y UUID y ajustar
   la secuencia; esta migracion crea un esquema nuevo, no copia esos datos.
2. **Seleccionar region y capacidad**: comprobar regiones permitidas, proveedores,
   cuotas y SKUs de la suscripcion antes de crear recursos. Mantener juntos los
   servicios cuando sea posible. No se ha seleccionado ni aprovisionado una region.
3. **Presupuestar la arquitectura completa**: sumar compute, almacenamiento, copias,
   redes, Redis y registros; configurar avisos de presupuesto. Los avisos no paran
   automaticamente los servicios. Validar tambien el vencimiento del credito.
4. **Preparar la aplicacion para Azure**: parametrizar URLs internas de Config Server
   y Eureka en ambos repositorios de configuracion, adaptar el registro de instancias
   Eureka a las direcciones accesibles de Container Apps y desactivar Spring Docker
   Compose en Azure. PostgreSQL requerira conexion TLS.
5. **Preparar Redis administrado**: adaptar las configuraciones Redis manuales de
   customer, products, orders, details-order y oauth para soportar autenticacion,
   TLS y configuracion externa. Azure Managed Redis usa puerto 10000; verificar una
   politica de clustering compatible con el cliente Jedis elegido. Mantener Redis
   local y el Redis del CI para desarrollo y pruebas. Probar lectura, escritura y TTL
   en el cache remoto antes de migrar todos los servicios.
6. **Primera etapa en Azure**: desplegar PostgreSQL con las dos bases y Redis;
   despues Config Server, Eureka, customer y products. Config Server y Eureka tendran
   acceso interno. Exponer temporalmente solo los endpoints necesarios para probar
   las APIs y limitar la exposicion de Actuator. Verificar persistencia y salud.
7. **Segunda etapa**: crear el cluster documental y validar compatibilidad de consultas,
   indices y autenticacion de orders/details-order; incorporarlos al entorno.
8. **OAuth y gateway**: ajustar issuer y callbacks HTTPS, externalizar las direcciones
   que el codigo construye actualmente con `localhost` o HTTP, y probar el flujo de
   autenticacion. Dejar publicos gateway y los endpoints OAuth necesarios; los servicios
   de negocio permaneceran internos en la arquitectura final.
9. **CD**: extender el workflow reutilizable con despliegue a un entorno GitHub `dev`
   tras CI correcto y publicacion. Desplegar `sha-<commit>` o digest; validar salud y
   conservar una revision anterior para recuperacion. Los PR ejecutan CI, sin desplegar.
10. **Validacion final**: comprobar solicitudes entre servicios, permisos de cada BD,
    persistencia tras cambios de revision, cache, registros, recuperacion y consumo.

## Presupuesto y decisiones pendientes

- Alcance completo solicitado despues: revisar
  [AZURE-FULL-PROJECT-COST.md](AZURE-FULL-PROJECT-COST.md). Para aprovechar DocumentDB
  Free Tier y colocar todo en una sola region, evaluar Canada Central o Brazil South.
  Con ocho aplicaciones, Canada Central y 60 h/mes, objetivo aproximado 65-70 USD/mes.
  Las alternativas de seis aplicaciones o una VM requieren una decision distinta
  de configuracion/operacion; no se ha cambiado la arquitectura ni creado recursos.
- Consulta de regiones, cuotas y tarifas completada; ver
  [AZURE-COST-REVIEW.md](AZURE-COST-REVIEW.md) para supuestos, resultados y limites.
  Mexico Central es la candidata de menor coste comparada. East US no esta permitido
  por la politica de esta suscripcion, por lo que se descarta la referencia anterior.
- Los cuatro proveedores necesarios para esta revision se registraron con autorizacion
  del usuario. Hay cuota para un entorno Container Apps por region permitida, sin uso.
  PostgreSQL admite B1ms en Mexico Central, Canada Central y Brazil South; sigue
  restringido en East US 2 y South Central US. La admision final del SKU Redis queda
  pendiente; el catalogo y el precio no sustituyen la validacion de capacidad.
- Azure Managed Redis sera administrado, segun lo acordado. En Mexico Central el
  medidor B0 cuesta USD 0.0176 por hora y nodo. El presupuesto supone desarrollo
  sin HA; validar SKU, disponibilidad y configuracion antes del despliegue.
- Evaluar Azure DocumentDB Free Tier: la documentacion indica un cluster por
  suscripcion, 32 GB y disponibilidad en determinadas regiones. Confirmar que esta
  oferta se puede crear en esta suscripcion. No incluye backup/restore ni HA;
  se usara solo con datos de demostracion recuperables o exportados.
- Primera etapa: subtotal orientativo USD 52.44/mes con aplicaciones activas 120 h/mes
  y datos permanentes; reservar aproximadamente USD 60/mes incluyendo un margen para
  extras. Con las cuatro aplicaciones activas 730 h/mes, el subtotal sube a USD 192.98.
  Los importes no garantizan el consumo real ni incorporan una gratuidad temporal
  de PostgreSQL no confirmada. Verificar vigencia del saldo antes de desplegar.
- Mantener replicas maximas acotadas y revisar el arranque de Java antes de decidir
  minimos de CPU/memoria o escalado a cero. Config Server y Eureka necesitan estar
  disponibles durante el arranque del resto. Escalar las aplicaciones a cero no
  elimina el coste de los servicios administrados de datos.
- No se crearan recursos de pago durante la definicion de este plan.

## Referencias

- [Separacion de datos por microservicio](https://learn.microsoft.com/en-us/azure/architecture/microservices/design/data-considerations)
- [Varias bases en un servidor PostgreSQL](https://learn.microsoft.com/en-us/azure/postgresql/configure-maintain/concepts-servers)
- [Azure DocumentDB Free Tier](https://learn.microsoft.com/en-us/azure/documentdb/free-tier)
- [Puerto, TLS y conexiones de Azure Managed Redis](https://learn.microsoft.com/en-us/azure/redis/how-to-redis-access-data)
- [Politicas de clustering de Redis](https://learn.microsoft.com/en-us/azure/redis/choose-clustering-policy)
- [Imagenes existentes y CD en Container Apps](https://learn.microsoft.com/en-us/azure/container-apps/github-actions)
