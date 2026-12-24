# Ejecutar los ocho servicios en Azure

El script usa las plantillas ARM existentes y los seis archivos ignorados `secrets.*.local.json`. Reutiliza el entorno de Canada Central, PostgreSQL y Redis del laboratorio. No crea otro servidor ni otra cache, no modifica el firewall y nunca ejecuta SQL con el administrador.

## Primero, permisos en las cuatro bases

Los permisos son persistentes: se asignan una vez por base/usuario. Reiniciar una Container App o detener y arrancar PostgreSQL no obliga a repetirlos. Si eliminas/recreas la base, el esquema o el usuario, compruebalos de nuevo.

| Servicio | Base | Usuario | SQL para ejecutar como administrador |
| --- | --- | --- | --- |
| Products | `msvc-products` | `products_app` | `grant-msvc-products-schema.sql` |
| Customer | `msvc-customers` | `customer_app` | `grant-msvc-customer-schema.sql` |
| Orders | `msvc-orders` | `orders_app` | `grant-msvc-orders-schema.sql` |
| Details Order | `msvc-details-order` | `details_order_app` | `grant-msvc-details-order-schema.sql` |

Config Server, Eureka, OAuth y Gateway no usan PostgreSQL en este proyecto. OAuth consulta Customer mediante HTTP y usa Redis como cache.

En DataGrip abre una conexion como **administrador** a cada base de la tabla y ejecuta su archivo completo. Cada SQL verifica la base antes de aplicar CONNECT y USAGE/CREATE en public, y comprueba los permisos de la aplicacion al terminar. Dar permisos en `postgres.public` no modifica el esquema public de las otras bases. No ejecutes los GRANT como `customer_app`, `products_app`, `orders_app` o `details_order_app`. Si la consola tiene una transaccion fallida, ejecuta `ROLLBACK;` primero.

Los cuatro SQL se pueden repetir sin borrar datos. El script comprueba los permisos actuales de cada base antes de desplegar aplicaciones.

## Un comando para desplegar todo

Desde PowerShell:

```powershell
& "D:\github\Microservices-OrderManagement\infra\azure\Deploy-All.ps1"
```

Requisitos: Azure CLI autenticada, Java 21 y driver JDBC de PostgreSQL en Maven local. Normalmente ya estan disponibles tras compilar el proyecto. Si el driver esta en otro lugar, indica `-PostgresDriver 'C:\ruta\postgresql-42.x.x.jar'`. No instala herramientas ni descarga dependencias automaticamente.

El script:

1. Verifica destinos, referencias a secretos, la clave Redis compartida y la coherencia de los secretos OAuth. No muestra los valores.
2. Comprueba que existe el entorno compartido y Redis. Si PostgreSQL esta detenido, lo inicia. Requiere la regla `0.0.0.0` a `0.0.0.0` ya elegida para permitir conexiones desde Azure en este laboratorio; no vuelve a crear las 161 reglas ni amplia el acceso.
3. Abre cuatro conexiones JDBC como usuarios de aplicacion y comprueba CONNECT, USAGE, CREATE y TLS. No crea tablas en esta comprobacion y no solicita la contrasena de administrador. Si faltan permisos, se detiene antes de desplegar aplicaciones.
4. Valida las ocho plantillas y despliega en orden: Config Server, Eureka, Products, Details Order, Customer, Orders, OAuth y Gateway. Fuerza `createEnvironment=false`, `minReplicas=1` y `maxReplicas=1` para reutilizar el entorno y mantener cada servicio listo durante las pruebas.
5. Calcula las URLs desde el dominio real del entorno. Ajusta Config Server, Eureka, issuer OAuth y la redireccion de Gateway en archivos temporales de parametros sin credenciales. Los originales y el repositorio remoto de configs no se modifican. OAuth y Gateway reciben `SPRING_APPLICATION_JSON` con las URLs HTTPS para que prevalezcan sobre los valores localhost del Config Server. Conserva sus referencias a secretos.
6. Espera la salud UP, comprueba PostgreSQL y Redis desde las aplicaciones que los usan y verifica los seis registros en Eureka con HTTPS/443. Antes de Gateway comprueba tambien los metadatos de descubrimiento de OAuth. Esto confirma el arranque y las conexiones, no sustituye una prueba completa del login y las operaciones de negocio.

Config Server, Eureka y los cuatro servicios de negocio mantienen ingreso interno. OAuth y Gateway mantienen el ingreso publico definido en sus plantillas. Las aplicaciones existentes tambien se actualizan con sus parametros actuales; esto puede reiniciarlas. El script usa las imagenes configuradas en los parametros y no las compila ni publica.

## Validar sin desplegar

```powershell
& "D:\github\Microservices-OrderManagement\infra\azure\Deploy-All.ps1" -ValidateOnly
```

No inicia PostgreSQL ni aplicaciones y no aplica plantillas. PostgreSQL debe estar Ready para comprobar permisos. Si faltan permisos, aun valida las ocho plantillas y luego termina con una lista de las bases pendientes. La validacion ARM no ejecuta los contenedores: los resultados de salud solo se comprueban al desplegar o iniciar.

## Encender todo en otra sesion

Despues del primer despliegue completo:

```powershell
& "D:\github\Microservices-OrderManagement\infra\azure\Deploy-All.ps1" -StartOnly
```

Este modo inicia las aplicaciones existentes y activa su ultima revision si todas estaban desactivadas; no actualiza imagenes ni configuracion y no crea las que falten. Inicia PostgreSQL si estaba detenido y verifica salud, Redis y Eureka. Conserva la configuracion de replicas ya desplegada. Redis debe seguir existiendo, con las mismas credenciales.

## Si un servicio falla

El script se detiene en el servicio que falla; conserva los servicios anteriores y no destruye bases, datos ni recursos. Muestra la causa de la ultima comprobacion. Puedes corregirla y repetir el comando completo. Los temporales de parametros no contienen los archivos de secretos y se eliminan al salir.

Los ocho servicios quedan encendidos con una replica cada uno tras el despliegue, y PostgreSQL/Redis tienen su facturacion independiente. Deten las aplicaciones y PostgreSQL cuando termines las pruebas; Redis administrado no se pausa.

## Publicar y actualizar solamente Gateway

El workflow `ci-msvc-gateway.yml` publica la imagen cuando hay cambios de Gateway en master. Primero ejecuta tests, SonarQube y Trivy; si todo pasa, publica `kayron987/msvc-gateway:latest` y `kayron987/msvc-gateway:sha-<commit completo>`. Se recomienda usar la etiqueta del commit para identificar exactamente la version desplegada.

Desde la raiz del repositorio, revisa y guarda los cambios de Gateway y de infraestructura:

```powershell
git add -- msvc-gateway infra/azure
git diff --cached --name-only
git commit -m "Fix gateway fallbacks and simplify Azure deployment"
git push origin master
$gatewayCommit = (git rev-parse HEAD).Trim()
```

Los archivos `secrets.*.local.json` permanecen ignorados por Git. Este push, si solo incluye Gateway e infra/azure, activa el CI de Gateway por sus filtros de paths; no hace falta publicar una release de todos los servicios. Espera a que el workflow CI - msvc-gateway termine correctamente y publique Docker Hub antes de continuar. Si el push es rechazado o el CI falla, resuelve eso antes de actualizar Azure.

Con Azure CLI autenticada, usa el SHA completo del commit cuyo CI termino correctamente (si cambiaste de commit en la terminal, sustituye git rev-parse HEAD por ese SHA):

```powershell
$gatewayCommit = (git rev-parse HEAD).Trim()
$image = "docker.io/kayron987/msvc-gateway:sha-$gatewayCommit"

az containerapp update `
  --subscription 26da635b-edaa-447e-a63c-444542093251 `
  --resource-group rg-order-management `
  --name msvc-gateway `
  --container-name msvc-gateway `
  --image $image `
  --query properties.latestRevisionName --output tsv

if ($LASTEXITCODE -ne 0) { throw 'No se actualizo Gateway; no guardes aun la nueva imagen en parametros.' }

# Conserva la version elegida para futuros despliegues completos.
$parameterPath = Join-Path $PWD 'infra/azure/params.msvc-gateway.json'
$document = Get-Content -LiteralPath $parameterPath -Raw | ConvertFrom-Json
$document.parameters.containers.value[0].image = $image
[IO.File]::WriteAllText($parameterPath, ($document | ConvertTo-Json -Depth 40), [Text.UTF8Encoding]::new($false))
```

Cambiar la imagen crea una nueva revision de Gateway y conserva sus variables, referencias a secretos, ingreso y replicas existentes. No ejecutes template.json directamente con los parametros sin los overrides de Deploy-All: las URLs OAuth en ejecucion se calculan por el script general. El comando anterior actualiza solamente la imagen de la aplicacion existente.

Comprueba la salud, la ruta de Products y la revision activa:

```powershell
Invoke-RestMethod 'https://msvc-gateway.happydune-d2672f77.canadacentral.azurecontainerapps.io/actuator/health'
Invoke-RestMethod 'https://msvc-gateway.happydune-d2672f77.canadacentral.azurecontainerapps.io/api/v1/products'
az containerapp revision list --subscription 26da635b-edaa-447e-a63c-444542093251 --resource-group rg-order-management --name msvc-gateway --output table
```

El cambio local de `params.msvc-gateway.json` se puede guardar luego en un commit separado; al tocar solo infra/azure no vuelve a disparar el CI de Gateway. `-StartOnly` sirve para iniciar aplicaciones existentes, no para publicar codigo ni cambiar imagenes.