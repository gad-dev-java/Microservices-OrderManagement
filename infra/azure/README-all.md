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

## Versiones de las imagenes

Las ocho plantillas de parametros ya no incluyen una imagen latest. `template.json` exige el parametro `containerImage`, sin valor predeterminado. `Deploy-All.ps1` lo completa en sus parametros temporales antes de validar o desplegar:

1. Una imagen indicada en `-ImageOverrides` tiene prioridad: es una eleccion explicita para actualizar, restaurar una version o crear una app nueva.
2. Si la app existe, conserva la imagen de su revision actual lista en Azure. Esa es la version que dejo CD; una etiqueta antigua escrita en los parametros locales no la sustituye.
3. Si la app no existe, necesita una imagen en `-ImageOverrides` o un `containerImage.value` explicito en su archivo de parametros.

Se admiten referencias de cada repositorio `docker.io/kayron987/<servicio>` con etiqueta `sha-<40 caracteres>`, version completa como `1.0.0` o digest `@sha256:<64 caracteres>`. No se despliegan latest, etiquetas sin version ni una imagen perteneciente a otro servicio.

Si una aplicacion existente todavia usa latest, primero ejecuta correctamente su CD para dejar una imagen sha, o elige una version concreta mediante ImageOverrides. El script no convierte latest consultando Docker Hub: esa etiqueta podria haber cambiado desde que arranco el contenedor.

Antes de aplicar cada servicio, vuelve a comprobar su revision observada. Si CD cambio la revision durante la validacion, el script se detiene en lugar de sobrescribirla. Una revision pendiente o fallida tambien requiere resolverse primero. Evita ejecutar un despliegue completo a la vez que CD: esta comprobacion detecta cambios entre fases, no es un bloqueo transaccional con GitHub Actions.

Ejemplo de eleccion explicita para Gateway, usando el commit cuyo CI ya publico la imagen:

```powershell
$gatewayCommit = (git rev-parse HEAD).Trim()
& ".\infra\azure\Deploy-All.ps1" -ImageOverrides @{
    'msvc-gateway' = "docker.io/kayron987/msvc-gateway:sha-$gatewayCommit"
}
```

Las otras siete aplicaciones mantienen sus versiones de Azure. Para crear varias aplicaciones que no existen todavia, indica una entrada para cada una; no se supone que todas fueron publicadas desde el mismo commit.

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
4. Resuelve las imagenes versionadas, valida las ocho plantillas y despliega en orden: Config Server, Eureka, Products, Details Order, Customer, Orders, OAuth y Gateway. Fuerza `createEnvironment=false`, `minReplicas=1` y `maxReplicas=1` para reutilizar el entorno y mantener cada servicio listo durante las pruebas.
5. Calcula las URLs desde el dominio real del entorno. Ajusta Config Server, Eureka, issuer OAuth y la redireccion de Gateway en archivos temporales de parametros sin credenciales. Los originales y el repositorio remoto de configs no se modifican. OAuth y Gateway reciben `SPRING_APPLICATION_JSON` con las URLs HTTPS para que prevalezcan sobre los valores localhost del Config Server. Conserva sus referencias a secretos.
6. Espera la salud UP, comprueba PostgreSQL y Redis desde las aplicaciones que los usan y verifica los seis registros en Eureka con HTTPS/443. Antes de Gateway comprueba tambien los metadatos de descubrimiento de OAuth. Esto confirma el arranque y las conexiones, no sustituye una prueba completa del login y las operaciones de negocio.

Config Server, Eureka y los cuatro servicios de negocio mantienen ingreso interno. OAuth y Gateway mantienen el ingreso publico definido en sus plantillas. Las aplicaciones existentes tambien se actualizan con sus parametros actuales; esto puede reiniciarlas. El script conserva las imagenes de Azure salvo una eleccion explicita con ImageOverrides; no las compila ni publica.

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

## Despliegue automatico desde GitHub Actions

Los ocho workflows `ci-<servicio>.yml` tienen ahora un job `deploy` que llama a `.github/workflows/reusable-azure-deploy.yml`. El orden es pruebas/JaCoCo, quality gate SonarQube, construccion y Trivy, publicacion Docker Hub, despliegue y comprobaciones Azure. El workflow Java reutilizable existente conserva su comportamiento.

Cada workflow se activa por los archivos de su servicio. Un push a master que modifica un servicio actualiza ese servicio. Cambiar varios servicios o los workflows compartidos puede activar varios pipelines. Los pull requests y tags publican/validan segun las reglas de CI anteriores, pero no ejecutan CD: Azure se actualiza solo desde master. Los cambios de infra por si solos no despliegan aplicaciones, salvo el script de CD que se incluye en los filtros de los ocho workflows.

La conexion ya esta preparada con OIDC: identidad administrada `id-gha-order-management`, federacion del repositorio `gad-dev-java/Microservices-OrderManagement` para `refs/heads/master`, rol Container Apps Contributor en cada una de las ocho aplicaciones existentes y permisos de lectura/vinculacion solo en el entorno compartido (Container Apps Contributor sobre ese recurso, que permite join sin permitir modificar o eliminar el entorno). No tiene roles sobre PostgreSQL, Redis ni toda la suscripcion. No se crea un client secret de Azure.

Las variables de repositorio, en GitHub Settings > Secrets and variables > Actions > Variables, son:

| Variable | Uso |
| --- | --- |
| `AZURE_DEPLOY_ENABLED` | `true` habilita CD; `false` permite continuar CI/publicacion sin desplegar |
| `AZURE_CLIENT_ID` | Client ID de la identidad administrada de despliegue |
| `AZURE_TENANT_ID` | Tenant de la suscripcion |
| `AZURE_SUBSCRIPTION_ID` | Suscripcion del laboratorio |
| `AZURE_RESOURCE_GROUP` | `rg-order-management` |
| `DOCKERHUB_USERNAME` | Namespace de Docker Hub ya configurado |

Estos identificadores son variables, no contrasenas. Los secrets de Docker Hub y SonarQube existentes siguen usandose exclusivamente en CI. No subas los archivos locales `secrets.*.local.json` ni sus valores a GitHub.

El script `infra/azure/deploy-containerapp.sh` usa la imagen `sha-<commit completo>` que acaba de publicar el CI. Cambia solamente la imagen de la Container App existente, conserva variables, secretos, ingreso y escalado, espera su nueva revision Healthy y consulta `/actuator/health` dentro de la nueva replica mediante Azure CLI autenticada. Las aplicaciones internas no necesitan ingreso publico. Comprueba PostgreSQL/Redis cuando corresponda y el registro HTTPS/443 en Eureka para los seis clientes. En Gateway exige tambien que la primera peticion GET real a Products en la nueva replica responda 200; no la reintenta para ocultar un fallo de arranque.

Si una app esta Stopped o Stopping, CD se omite y lo indica en el resumen del job: la imagen queda publicada en Docker Hub, pero ningun recurso de Azure se enciende. Encender despues la app no aplica automaticamente una imagen que se omitio; vuelve a ejecutar su workflow una vez iniciado el laboratorio o actualizala manualmente. Una app inexistente o un fallo de salud marca el despliegue como fallido. No se ejecutan migraciones con administrador ni se crean servidores/bases/caches desde CD.

Las ejecuciones de master del mismo servicio esperan, en lugar de cancelar una actualizacion de Azure a mitad. Los PR conservan la cancelacion de ejecuciones antiguas. Los servicios distintos pueden desplegarse de forma independiente.

Para empezar, sube los cambios de los workflows, del script y del servicio:

```powershell
git add -- .github/workflows infra/azure msvc-gateway
git diff --cached --name-only
git commit -m "Add OIDC continuous deployment for all Azure Container Apps"
git push origin master
```

Revisa los jobs de despliegue de los ocho workflows en GitHub Actions. Un resumen UP significa que esa revision se verifico; un despliegue omitido significa que no se cambio Azure. Si una comprobacion falla despues de actualizar la imagen, el job falla y los recursos se conservan: no hay rollback automatico. Las aplicaciones deben haber sido creadas antes con Deploy-All.

CD no cambia `params.<servicio>.json` ni hace commits desde GitHub Actions. Deploy-All consulta las versiones de Azure y las incorpora a sus parametros temporales. Por eso un despliegue completo conserva las versiones que dejo CD, aunque los archivos locales incluyan un containerImage antiguo. Una eleccion en ImageOverrides es intencionada y si puede cambiar la version.

## Actualizacion manual de Gateway (alternativa al CD)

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

if ($LASTEXITCODE -ne 0) { throw 'No se actualizo Gateway.' }
```

Cambiar la imagen crea una nueva revision de Gateway y conserva sus variables, referencias a secretos, ingreso y replicas existentes. No ejecutes template.json directamente con los parametros sin los overrides de Deploy-All: las URLs OAuth en ejecucion se calculan por el script general. El comando anterior actualiza solamente la imagen de la aplicacion existente.

Comprueba la salud, la ruta de Products y la revision activa:

```powershell
Invoke-RestMethod 'https://msvc-gateway.happydune-d2672f77.canadacentral.azurecontainerapps.io/actuator/health'
Invoke-RestMethod 'https://msvc-gateway.happydune-d2672f77.canadacentral.azurecontainerapps.io/api/v1/products'
az containerapp revision list --subscription 26da635b-edaa-447e-a63c-444542093251 --resource-group rg-order-management --name msvc-gateway --output table
```

No necesitas copiar la nueva etiqueta a params.msvc-gateway.json: el proximo Deploy-All la leera de Azure. `-StartOnly` sirve para iniciar las revisiones existentes; no selecciona versiones, no publica codigo ni cambia imagenes.

## Primera consulta del Gateway

En la prueba controlada, Products ya respondia normalmente y una nueva replica de Gateway tardo unos 4,0 s en su primera consulta, frente a 0,44 s en la siguiente. El costo de inicializacion local dejaba poco margen dentro del TimeLimiter de 5 s. Adelantar al arranque los contextos de LoadBalancer redujo la primera consulta observada en Azure a 1,7 s, conservando el mismo backend y la misma imagen.

La configuracion `spring.cloud.loadbalancer.eager-load.clients` prepara los cinco clientes al arrancar. Su equivalente de entorno `SPRING_CLOUD_LOADBALANCER_EAGERLOAD_CLIENTS` se conserva en params.msvc-gateway.json. `GatewayHttpClientConfiguration` prepara tambien los recursos del cliente Netty usado por Gateway, esperando su warmup en el hilo de arranque con un limite de 30 s. No envia peticiones de negocio ni modifica las opciones de TLS/proxy/pool del cliente. El TimeLimiter de las rutas sigue en 5 s.

Los tests comprueban que los contextos existan antes de la primera peticion, que se espere la inicializacion del cliente y que un timeout real siga devolviendo 503. La comprobacion de negocio en CD detecta un fallo de esa primera peticion que un simple health UP no detectaba.

Al desplegar Eureka y los clientes en paralelo, el registro del servidor y la copia local del Gateway pueden tardar en coincidir. El CD espera que el health del Gateway incluya Products tanto en discoveryClient como en eureka antes de ejecutar la primera consulta de negocio. Que el propio Gateway figure registrado UP en Eureka no garantiza que ya haya descubierto Products. Si no aparece, CD falla con un mensaje de descubrimiento; no reintenta la consulta de negocio.

Gateway usa `spring.cloud.loadbalancer.cache.enabled=false` para evitar una segunda cache de instancias sobre la que ya mantiene Eureka. Su equivalente de entorno `SPRING_CLOUD_LOADBALANCER_CACHE_ENABLED=false` se conserva en params.msvc-gateway.json. Esto evita conservar otra lista vacia mientras converge el registro. Un log `No servers available for service: msvc-products` con `NotFoundException` indica falta de instancias descubiertas; tiene una causa distinta de `TimeoutException`.

Referencias: [inicializacion de HttpClient](https://projectreactor.io/docs/netty/release/reference/http-client.html#_eager_initialization), [precarga de LoadBalancer](https://docs.spring.io/spring-cloud-commons/reference/spring-cloud-commons/loadbalancer.html).
