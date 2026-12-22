# Regiones, capacidad y coste de la primera etapa

Para el alcance completo (ocho servicios, MongoDB compatible y alternativas), ver
[AZURE-FULL-PROJECT-COST.md](AZURE-FULL-PROJECT-COST.md). La recomendacion de Mexico
Central de este documento corresponde solo a la primera etapa SQL; no incluye MongoDB.

Consulta: 2026-12-22 00:02 UTC. Suscripcion: Azure for Students.
Fuentes: Azure MCP (ARM, capacidades regionales y Retail Prices), Azure CLI Quota
y documentacion oficial. Precios publicos en USD, sin impuestos ni reservas.

## Resultado recomendado

Mexico Central es la candidata de menor coste en los escenarios comparados.
La primera etapa es Config Server, Eureka, customer y products; un PostgreSQL
compartido con dos bases; y una instancia Azure Managed Redis compartida.
DocumentDB, orders, details-order, OAuth y gateway quedan fuera de esta estimacion.

## Regiones y capacidad observada

La politica `Allowed resource deployment regions` permite exactamente estas regiones:

| Region | Entornos Container Apps: limite / usados | PostgreSQL Flexible Server |
| --- | --- | --- |
| Canada Central | 1 / 0 | B1ms disponible en capacidades regionales |
| Brazil South | 1 / 0 | B1ms disponible en capacidades regionales |
| East US 2 | 1 / 0 | Provisionamiento restringido para esta suscripcion |
| Mexico Central | 1 / 0 | B1ms disponible en capacidades regionales |
| South Central US | 1 / 0 | Provisionamiento restringido para esta suscripcion |

East US no esta permitido por la politica de esta cuenta, aunque anteriormente se
utilizo como referencia de precios. No se propone para el despliegue.

Los proveedores Microsoft.App, Microsoft.DBforPostgreSQL, Microsoft.Cache y
Microsoft.Quota se registraron con autorizacion expresa del usuario. Los cuatro
terminaron en estado Registered. No se crearon aplicaciones, bases ni caches.
Se instalo la extension local `quota` de Azure CLI para contrastar la consulta MCP.

Antes del registro, la API mostraba limite 0 de entornos. Tras registrarse, tanto
ARM como Azure CLI Quota confirmaron limite 1; el uso de Mexico Central es 0.
Un entorno es suficiente para alojar las cuatro aplicaciones de la propuesta.

Limites de esta comprobacion:

- La cuota de entornos no demuestra por si sola la capacidad efectiva de vCPU del
  entorno que se cree. La asignacion de compute y las restricciones finales se
  volveran a validar con la infraestructura elegida.
- `az quota list` para Microsoft.DBforPostgreSQL y Microsoft.Cache devolvio
  BadRequest. No se interpreta como capacidad ilimitada. PostgreSQL se comprobo
  mediante su API de capacidades especifica de suscripcion y region.
- Redis Enterprise aparece en el catalogo de tipos y regiones del proveedor y B0
  tiene tarifa regional. Esto no confirma una cuota numerica ni reserva capacidad
  B0 para esta suscripcion; su admision final queda pendiente de validacion.

## Supuestos de precio

- Un entorno Consumption, sin perfiles Dedicated, private endpoints, NAT Gateway
  ni ventanas de mantenimiento de pago. Secretos nativos de Container Apps.
- Cuatro aplicaciones, una replica como maximo por aplicacion: 0.5 vCPU y 1 GiB
  cada una. Total durante su ejecucion: 2 vCPU y 4 GiB. Es una asignacion inicial
  para medir; se ajustara tras observar arranque, memoria y GC reales de Java.
- PostgreSQL B1ms: 1 vCore y 2 GiB de RAM, 32 GB de almacenamiento, sin HA y sin
  backup georredundante. Un servidor contiene ambas bases y usuarios separados.
- Redis Balanced B0: un nodo, sin HA, sin persistencia ni modulos adicionales.
  Es una configuracion de desarrollo, sin la cobertura SLA de HA. La tarifa por
  nodo debe multiplicarse si posteriormente se habilita alta disponibilidad.
- 730 horas para los servicios de datos permanentes. Las aplicaciones usan 120
  horas en el escenario demo y 730 horas en los escenarios de funcionamiento continuo.
- Se descuentan los primeros 180000 vCPU-segundos y 360000 GiB-segundos mensuales
  de Container Apps, suponiendo que ninguna otra aplicacion de la suscripcion
  consume ese beneficio. Se asumen menos de dos millones de solicitudes externas.
- No se descuenta el beneficio temporal de PostgreSQL gratuito del primer ano:
  no se ha confirmado su vigencia aplicable al nuevo recurso. Se presupuestan
  tambien los datos para cuando ese beneficio termine.

## Tarifas observadas y calculo en Mexico Central

| Concepto | Tarifa | Importe mensual de referencia |
| --- | --- | --- |
| PostgreSQL B1MS compute | 0.0187 USD/hora x 730 | 13.651 USD |
| PostgreSQL almacenamiento | 0.1265 USD/GB-mes x 32 | 4.048 USD |
| PostgreSQL total | Compute + almacenamiento | 17.699 USD |
| Redis B0, un nodo | 0.0176 USD/hora x 730 | 12.848 USD |
| Container Apps CPU activa | 0.000026 USD/vCPU-segundo | Segun horas |
| Container Apps memoria activa | 0.000003 USD/GiB-segundo | Segun horas |
| Container Apps CPU inactiva | 0.000003 USD/vCPU-segundo | Solo si cumple condiciones idle |
| Container Apps memoria inactiva | 0.000003 USD/GiB-segundo | Solo si cumple condiciones idle |

Con H horas activas para las cuatro aplicaciones, el coste de aplicaciones es:

`max(0, H*3600*2 - 180000)*0.000026 + max(0, H*3600*4 - 360000)*0.000003`

| Concepto | Demo: 120 h/mes | Activas: 730 h/mes |
| --- | ---: | ---: |
| Cuatro Container Apps | 21.888 USD | 162.432 USD |
| PostgreSQL, dos bases | 17.699 USD | 17.699 USD |
| Redis administrado, un nodo | 12.848 USD | 12.848 USD |
| Subtotal | **52.435 USD** | **192.979 USD** |
| Provision orientativa adicional de 5-10 USD | **57-62 USD** | **198-203 USD** |

La provision adicional es un margen de planificacion, no una tarifa fija ni un
limite de gasto. Se debe controlar trafico, consultas de logs, ingesta de registros,
copias de seguridad que excedan lo incluido y otros recursos que se habiliten.

En el escenario demo, todas las replicas deben estar en cero fuera de las 120 horas.
Mantenerlas encendidas sin trafico no garantiza coste cero. El escenario idle continuo
seria aproximadamente 76.231 USD/mes con los datos incluidos, pero solo si todas
las replicas cumplen las condiciones estrictas de facturacion idle. Eureka, GC,
registros y tareas internas pueden activar la tarifa normal. No se promete ese minimo.

No se puede garantizar que una app de negocio despierte correctamente junto con
Config Server y Eureka despues de escalar todos a cero. Se programara calentamiento
ordenado y comprobaciones de salud antes de usar el escenario demo como rutina.

## Comparacion regional con los mismos supuestos

| Region | PostgreSQL/mes | Redis/mes | Apps: demo | Total demo | Total activas 730 h |
| --- | ---: | ---: | ---: | ---: | ---: |
| Mexico Central | 17.70 | 12.85 | 21.89 | **52.44** | 192.98 |
| Canada Central | 17.55 | 12.41 | 28.73 | **58.69** | 243.16 |
| Brazil South | 32.54 | 16.79 | 20.52 | **69.85** | 201.61 |

Importes en USD; esta comparacion excluye el margen para extras. Ubicacion de usuarios,
latencia y disponibilidad real del SKU tambien forman parte de la decision.

## Alcance de los USD 100 y vigencia

Con un consumo orientativo de 60 USD/mes, 100 USD cubren alrededor de 50 dias de ese
patron de uso. En el escenario activo de unos 200 USD/mes, cubririan unos 15 dias.
Es una equivalencia por consumo, no una garantia de duracion del credito.

La suscripcion todavia devuelve una promocion `freetier` con fecha final
2026-12-27T17:12:32Z. Esa fecha no confirma por si sola la fecha de vencimiento del
saldo de estudiante, pero exige verificar en Sponsorships la vigencia y la renovacion.
El presupuesto no presume que el beneficio de PostgreSQL del primer ano se renueve
al renovar los USD 100.

## Siguiente paso

Usar Mexico Central como region candidata. Validar el SKU Redis y el consumo real
de Java; preparar Bicep y la configuracion de conexiones/TLS sin desplegar aun.
Presentar el conjunto de recursos y coste antes del aprovisionamiento de pago.
Configurar presupuestos y alertas cuando se cree el entorno: las alertas no paran
automaticamente los recursos. El limite de gasto de estudiante sigue habilitado.

## Fuentes

- API ARM de politicas de la suscripcion y registro de proveedores (Azure MCP).
- API Microsoft.App locations/usages y Azure CLI Microsoft.Quota.
- API de capacidades PostgreSQL Flexible Server, version 2024-08-01.
- Azure Retail Prices mediante MCP, sin descuentos ni reservas.
- [Facturacion de Container Apps](https://learn.microsoft.com/en-us/azure/container-apps/billing)
- [Precios de Azure Managed Redis: un nodo y dos nodos](https://azure.microsoft.com/en-us/pricing/details/managed-redis/)
- [PostgreSQL: beneficio de 12 meses](https://learn.microsoft.com/en-us/azure/postgresql/configure-maintain/how-to-deploy-on-azure-free-account)
- [Saldo y vencimiento de estudiante](https://www.microsoftazuresponsorships.com/balance)
