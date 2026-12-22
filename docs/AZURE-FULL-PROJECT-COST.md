# Presupuesto del proyecto completo y alternativas

Revision: 2026-12-22 UTC. Amplia la estimacion anterior, que solo incluia la primera
etapa de cuatro aplicaciones. No se han desplegado recursos para esta revision.
Las tarifas son precios publicos USD consultados con Azure MCP, sin impuestos,
reservas ni descuentos temporales de PostgreSQL no confirmados.

## Alcance completo

Ocho aplicaciones: config-server, eureka-server, msvc-customer, msvc-products,
msvc-orders, msvc-details-order, msvc-oauth y msvc-gateway.

Datos administrados:

- Un PostgreSQL Flexible Server B1ms, 32 GB, sin HA: dos bases y usuarios separados
  para customer y products.
- Un Azure DocumentDB Free Tier compatible con MongoDB, con bases separadas para
  orders y details-order. La gratuidad esta condicionada a la admision de la oferta
  en esta suscripcion y a validar compatibilidad. No es el motor MongoDB nativo.
- Un Azure Managed Redis B0 sin HA, compartido mediante prefijos por servicio,
  autenticacion y TLS. La admision final de este SKU sigue pendiente.

Se mantiene Docker Hub. No se presupuestan ACR, AKS, API Management, NAT Gateway,
private endpoints de pago ni perfiles Dedicated de Container Apps.

## Region de la solucion completa

La politica permite Canada Central, Brazil South, East US 2, Mexico Central y
South Central US. PostgreSQL esta restringido para esta suscripcion en East US 2
y South Central US. DocumentDB Free Tier esta documentado en Canada Central y
Brazil South, pero no en Mexico Central.

Por ello, para tener todos los datos y aplicaciones en una region y aprovechar
DocumentDB Free Tier, las candidatas de este presupuesto son Canada Central y
Brazil South. Mexico Central sigue siendo candidato para la primera etapa SQL,
pero el precio anterior no representa el proyecto completo con MongoDB.

La suscripcion tiene cuota para un entorno Container Apps en cada region permitida,
con uso 0 tras el registro autorizado de proveedores. Las ocho aplicaciones caben
conceptualmente en un solo entorno, pero la capacidad efectiva de CPU/memoria debe
validarse al preparar ese entorno. Un limite de un entorno no demuestra cuota de CPU.
No se ha verificado cuota de creacion de DocumentDB Free Tier ni de una VM alternativa.

## Supuestos para Container Apps

- Una replica por aplicacion como maximo, 0.5 vCPU y 1 GiB por replica: 4 vCPU y
  8 GiB agregados al ejecutar las ocho. Es una asignacion inicial, no un resultado
  de pruebas de carga o memoria.
- PostgreSQL y Redis se presupuestan encendidos 730 horas/mes, incluso en demo.
- Los escenarios de 60 y 120 horas equivalen aproximadamente a 2 y 4 horas diarias
  de aplicacion durante un mes. Todas las replicas deben estar en cero fuera de
  ese periodo; solo quitar trafico no garantiza que dejen de cobrar.
- Se incluye una sola bolsa gratuita por suscripcion de 180000 vCPU-segundos,
  360000 GiB-segundos y menos de dos millones de solicitudes externas al mes.
- El calculo de horas de ejecucion usa tarifa activa. Una revision continuamente
  encendida que cumpla los criterios idle puede costar menos; no se promete ese estado.
- El despertar de todos los servicios requiere calentamiento ordenado de Config
  Server/Eureka y despues de los clientes. Antes de implantar una rutina de apagar
  y despertar todo, se probaran sus dependencias y sondas de salud.
- DocumentDB se calcula a 0 USD solo si se admite Free Tier; no sustituir por un
  cluster de pago manteniendo este presupuesto. Free Tier tiene 32 GB, un cluster
  por suscripcion, regiones limitadas y no incluye HA ni backup/restore administrado.

## Proyecto completo: coste por region

| Region | Apps 60 h | Apps 120 h | Apps activas 730 h | PostgreSQL | Redis | DocumentDB Free Tier |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Canada Central | 28.73 | 65.02 | 433.94 | 17.55 | 12.41 | 0.00 condicionado |
| Brazil South | 20.52 | 46.44 | 309.96 | 32.54 | 16.79 | 0.00 condicionado |

Importes en USD/mes.

| Region | Total demo 60 h | Total demo 120 h | Total activas 730 h |
| --- | ---: | ---: | ---: |
| Canada Central | **58.69** | **94.98** | **463.91** |
| Brazil South | **69.85** | **95.77** | **359.29** |

Provisionar 5-10 USD adicionales para logs y otros consumos pequenos lleva el
escenario completo de Canada Central a aproximadamente 65-70 USD/mes (2 h/dia),
100-105 USD/mes (4 h/dia) o 470 USD/mes a tarifa activa continua. La provision no
es un techo garantizado. Ingesta de logs, trafico, copias adicionales o mas replicas
pueden superar esos margenes.

Como referencia separada, si las ocho replicas permanecieran siempre idle y
cumplieran sus condiciones de facturacion, el subtotal continuo seria 153.95 USD
en Canada Central y 142.32 USD en Brazil South. La actividad de Eureka, GC,
registros y trafico pueden llevar replicas al estado activo. No se afirma que toda
aplicacion encendida 24/7 vaya a pagar siempre la tarifa activa ni la tarifa idle.

## Alternativas

### A. Todo el proyecto, uso de demostracion

Mantener los ocho servicios originales y los tres servicios de datos en Canada
Central. Ejecucion controlada unas dos horas diarias: objetivo orientativo de
65-70 USD/mes, condicionado a los supuestos anteriores. Preserva la arquitectura
y el repositorio remoto de configuracion. Es la propuesta preferida para mostrar
el proyecto completo y aprender despliegues administrados con el credito disponible.

### B. Seis aplicaciones, sustituyendo Eureka y Config Server

Desplegar customer, products, orders, details-order, oauth y gateway. Conservar
PostgreSQL, DocumentDB Free Tier y Redis administrados. En Canada Central:

| Uso | Aplicaciones | Datos | Subtotal | Con margen orientativo |
| --- | ---: | ---: | ---: | ---: |
| 60 h/mes | 19.66 | 29.96 | **49.62** | 55-60 |
| 120 h/mes | 46.87 | 29.96 | **76.84** | 82-87 |
| 730 h activas | 323.57 | 29.96 | **353.53** | 359-364 |

No basta con omitir los dos contenedores: gateway usa rutas `lb://` y los Feign
clients dependen de Eureka. Requiere un perfil Azure que configure URLs internas
directas, cambie esas rutas/clientes y desactive discovery. La configuracion debe
entregarse mediante variables/secretos de Azure o sincronizacion controlada desde
el repositorio de configs; Spring no lee un repositorio Git remoto directamente
por quitar Config Server. Esta alternativa cambia el mecanismo de configuracion
que el usuario decidio conservar y debe elegirse expresamente antes de modificarlo.

Los componentes administrados de Eureka y Config Server de Azure no eliminan ese
compute: cada uno tiene 0.5 vCPU/1 GiB, factura active/idle y mantiene replicas
encendidas. Ayudan a operar, pero no equivalen a quitar esos dos costes.

### C. Todo en una VM Linux de desarrollo con Docker Compose

Alternativa distinta a los datos administrados: alojar tambien PostgreSQL, MongoDB
y Redis como contenedores de la VM. Conservar el repositorio remoto de configs.
Los datos se guardarian en volumenes persistentes y sus copias serian responsabilidad
del proyecto. No incluye Azure Database for PostgreSQL ni Azure Managed Redis.

Referencia de catalogo Canada Central, pendiente de comprobar cuota/disponibilidad:

| Recurso | Tarifa | 730 h de VM | 60 h de VM |
| --- | --- | ---: | ---: |
| Linux Standard_B2ms (2 vCPU, 8 GiB) | 0.0928 USD/h | 67.74 | 5.57 |
| Disco Standard SSD E6 LRS, 64 GiB | 5.28 USD/mes | 5.28 | 5.28 |
| IPv4 publica estatica Standard | 0.005 USD/h x 730 | 3.65 | 3.65 |
| Subtotal base | | **76.67** | **14.50** |

No incluye operaciones/montaje del disco, egreso, copias ni registros. Con margen,
planificar aproximadamente 85-95 USD/mes continuo o 20-30 USD/mes con VM encendida
solo 60 horas. Detenerla significa **deallocate**, no solo apagar Linux; disco e IP
siguen generando cargos. Ocho JVM y los motores de datos necesitan una prueba de
RAM/CPU real: B2ms es candidato para demo pequena y no capacidad garantizada.
Los creditos de CPU burstable tambien pueden limitar un uso sostenido.

Esta opcion requiere gestionar actualizaciones, red, certificados, reinicios y
copias. No desplegar puertos de bases de datos publicamente. No se ha registrado
Microsoft.Compute ni creado una VM para elaborar esta comparacion.

### D. Despliegue parcial para el CV

Desplegar solo products, o customer y products, con PostgreSQL y Redis administrados,
en un perfil que no dependa de infraestructura local inaccesible desde Azure.
En Canada Central y 120 horas/mes, el subtotal es 31.48 USD para una aplicacion
o 40.55 USD para dos; con margen, aproximadamente 37-51 USD/mes. El resto puede
seguir en el ordenador para desarrollo. Es una demo parcial y no el flujo completo
de orders, detalles y autenticacion del proyecto.

Mantener Eureka/Config Server o bases en el ordenador y las aplicaciones en Azure
crea un despliegue hibrido que necesita conectividad estable y segura: `localhost`
en Azure no apunta al equipo del desarrollador. No se considera una demo autonoma
ni se incluye VPN/tunel u operacion de esa red en los precios anteriores.

## Los USD 100

Son credito total. A 65-70 USD/mes equivalen a unos 43-46 dias por consumo; a unos
100 USD/mes, aproximadamente un mes; no cubren un mes de la solucion administrada
completa continuamente activa con estas asignaciones. Una VM de desarrollo puede
tener menor coste, a cambio de cambiar la operacion y el servicio de datos elegido.

Todo plazo supone que el credito sigue vigente. La ultima lectura de la suscripcion
mostro fin de promocion `freetier` el 27 de diciembre de 2026. Verificar la fecha
real de vencimiento y renovacion en Sponsorships antes de aprovisionar. No se
asume renovacion del beneficio de PostgreSQL de 12 meses.

## Referencias

- Azure Retail Prices consultado con MCP, regiones Canada Central y Brazil South.
- [DocumentDB Free Tier: regiones y restricciones](https://learn.microsoft.com/en-us/azure/documentdb/free-tier)
- [Facturacion de Container Apps](https://learn.microsoft.com/en-us/azure/container-apps/billing)
- [Eureka administrado: recursos y facturacion](https://learn.microsoft.com/en-us/azure/container-apps/java-eureka-server)
- [Config Server administrado: recursos y facturacion](https://learn.microsoft.com/en-us/azure/container-apps/java-config-server)
