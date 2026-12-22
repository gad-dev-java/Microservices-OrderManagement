# Paso 1: comprobacion de Azure para el laboratorio temporal

Consulta realizada el 22 de diciembre de 2026 con Azure MCP, Azure CLI 2.94.1,
extension quota 1.0.0 y documentacion oficial. Alcance: comprobaciones de lectura;
no se crearon recursos, no se registraron proveedores y no se cambiaron cuotas.

## Resultado

Canada Central (`canadacentral`) se mantiene como region candidata para las ocho
aplicaciones y los servicios de datos. Se puede continuar con la preparacion local
del paso 2. Esta revision no certifica que todo el aprovisionamiento vaya a tener
exito: quedan el registro del proveedor documental, la vigencia/saldo del credito
y las comprobaciones finales de capacidad que requieren recursos o una validacion
del despliegue concreto.

| Comprobacion | Resultado observado | Alcance de la conclusion |
| --- | --- | --- |
| Suscripcion | Azure for Students, terminada en `3251`, estado `Enabled` | Cuenta activa y contexto identificado |
| Limite de gasto | `spendingLimit: On` | No se ha cambiado a pago por uso |
| Inventario | Resource Graph y consultas ARM directas devuelven listas vacias de recursos y grupos; consultas directas de MongoClusters y Redis tambien vacias | No se encontraron recursos existentes en esta suscripcion |
| Region | La politica permite Canada Central | Elegible por la politica de ubicacion de la suscripcion |
| Container Apps | Cuota `ManagedEnvironmentCount`: limite 1, uso 0, disponible 1 | Cabe un entorno; no demuestra la cuota de CPU del futuro entorno |
| PostgreSQL | Capabilities devuelve `restricted: Disabled` y SKU `Standard_B1ms` | SKU anunciado para esta suscripcion en Canada Central; no reserva capacidad |
| PostgreSQL, almacenamiento | ManagedDisk admite 32768 MB | Compatible con el almacenamiento inicial de 32 GiB |
| Redis | `Microsoft.Cache/redisEnterprise` incluye Canada Central | Disponibilidad del servicio; la admision y capacidad especificas de B0 siguen pendientes |
| DocumentDB compatible con MongoDB | `mongoClusters` incluye Canada Central; no hay clusters existentes | Documentacion admite Free Tier en la region, pero su creacion no se ha probado |

## Proveedores

| Proveedor | Estado observado |
| --- | --- |
| Microsoft.App | Registered |
| Microsoft.DBforPostgreSQL | Registered |
| Microsoft.Cache | Registered |
| Microsoft.DocumentDB | **NotRegistered** |

El proveedor `Microsoft.DocumentDB` tendra que registrarse antes de desplegar el
cluster documental. Esta revision no ejecuto ese cambio. No confundir registrar
un proveedor con crear una base de datos: el registro habilita el tipo de servicio.

## Cuotas y capacidad

Se contrastaron `az quota list`, `az quota usage list`, el script `check-quota.ps1`
de azure-quotas y la API regional `Microsoft.App/locations/usages`.
El resultado consistente es un entorno disponible en Canada Central.

Solo se consideran cuotas con `isQuotaApplicable: true`. `SandboxCores` no es la
cuota de CPU de aplicaciones Consumption; los limites de GPU y Express tampoco
demuestran capacidad para esta arquitectura.

La asignacion propuesta de ocho aplicaciones de 0.5 vCPU y 1 GiB requiere 4 vCPU
y 8 GiB durante su ejecucion. La cuota efectiva de Consumption debe comprobarse
en el entorno que se cree, con margen para el arranque y las revisiones temporales.
Actualmente no existe un entorno que permita esa consulta. No se creara uno solo
para dar por cerrada esta comprobacion de lectura.

Las consultas `az quota list` para Microsoft.DBforPostgreSQL y Microsoft.Cache
devuelven `BadRequest`; no significan cuota ilimitada. PostgreSQL se contrasto
mediante su API de capacidades de suscripcion y region. Para Redis no se obtuvo
una cuota numerica aplicable a B0 ni una reserva de capacidad. La documentacion
advierte que incluso un SKU seleccionable puede fallar por capacidad regional.

Una consulta exploratoria de perfiles a `locations/.../workloadProfileTypes`
devolvio 404; no se usa ese endpoint fallido como prueba de disponibilidad.

## Credito y vencimiento

El usuario confirmo previamente USD 100. No se ha leido el saldo exacto actual
en Azure Sponsorships y no se presenta ese importe como una nueva verificacion.

Resource Graph vuelve a devolver una promocion `freetier` con final
`2026-12-27T17:12:32.002Z`. Es un indicio para revisar la vigencia antes de desplegar,
no una prueba suficiente de la fecha real de caducidad de cada credito ni de una
renovacion automatica.

Microsoft indica que el saldo y su vencimiento se comprueban en
[Azure Sponsorships](https://www.microsoftazuresponsorships.com/balance).
Se intento acceder mediante automatizacion del navegador y mediante Computer Use;
ambos entornos fallaron al iniciar. Por ello este dato queda pendiente de lectura
en el portal con la cuenta de estudiante. No se accedio a credenciales ni se cambio
la autenticacion de Azure CLI, que sigue funcionando.

## Regiones permitidas y siguiente decision

La politica de la suscripcion permite Canada Central, Brazil South, East US 2,
Mexico Central y South Central US. Canada Central es la candidata del laboratorio
completo. La recomendacion previa de Mexico Central correspondia a la primera
etapa SQL, sin el cluster documental Free Tier.

Antes de crear recursos:

1. Verificar saldo y vencimiento en Sponsorships.
2. Registrar Microsoft.DocumentDB para el cluster compatible con MongoDB.
3. Validar B0 y Free Tier contra la infraestructura concreta. No sustituir
   DocumentDB Free Tier por un cluster de pago manteniendo el mismo presupuesto.
4. Comprobar los cores Consumption del entorno en cuanto se aprovisione, antes de
   desplegar las ocho aplicaciones.
5. Mantener el objetivo de laboratorio temporal: exportar los datos que se quieran
   conservar y confirmar el alcance de la eliminacion final. Reducir replicas a cero
   no elimina todos los cargos de los servicios de datos.

## Fuentes y evidencias

- Azure MCP ARM: Resource Graph, tablas ResourceContainers, Resources y PolicyResources,
  consultas acotadas a la suscripcion seleccionada, sin paginacion pendiente.
- Azure CLI: `az account show`, `az provider show`, `az resource list`, `az group list`,
  `az quota list`, `az quota usage list` y consultas GET con `az rest`.
- PostgreSQL: `/providers/Microsoft.DBforPostgreSQL/locations/canadacentral/capabilities`,
  API 2024-08-01, bajo la suscripcion seleccionada.
- Container Apps: `/providers/Microsoft.App/locations/canadacentral/usages`,
  API 2025-07-01, bajo la suscripcion seleccionada.
- [Cuotas de Container Apps](https://learn.microsoft.com/en-us/azure/container-apps/quotas).
- [Capacidad regional de Managed Redis](https://learn.microsoft.com/en-us/azure/redis/troubleshoot-insufficient-capacity).
- [DocumentDB Free Tier: regiones y restricciones](https://learn.microsoft.com/en-us/azure/documentdb/free-tier).
- [Saldo y vencimiento de Azure for Students](https://learn.microsoft.com/en-us/azure/cost-management-billing/manage/azurestudents-subscription-disabled).

Las respuestas tecnicas de esta revision se guardaron localmente en
`msvc-products/target/azure-step1-checks.json`, dentro de los artefactos ignorados
de compilacion. No contienen claves de acceso ni cadenas de conexion.
