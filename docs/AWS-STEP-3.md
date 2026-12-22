# Paso 3: crear la infraestructura del laboratorio en Ohio

Estos pasos los ejecutas tu. Los archivos ya estan creados en `infra/aws/`;
no necesitas volver a copiarlos desde el chat. Durante la preparacion se hicieron
validaciones locales y consultas AWS, pero **no se crearon stacks ni recursos**.

Usa **PowerShell 7** (`pwsh`) y el perfil local `ordermanagement`, conectado al
proyecto que elegiste en AWS Settings. La cuenta validada para este laboratorio
es la terminada en `4466`; se comprobara antes de desplegar.
Todo recurso regional se crea en `us-east-2` (Ohio). CloudFront es global, con
su origen privado en Ohio; no requiere crear un certificado en Virginia.

## Que vas a crear y para que

| Archivo | Contenido |
| --- | --- |
| `infra/aws/foundation.yaml` | VPC independiente, dos subredes publicas y dos privadas, un NAT, grupos de seguridad, RDS PostgreSQL, Redis TLS, EC2 privada para MongoDB, secretos, roles, Cloud Map, logs y cluster ECS vacio. |
| `infra/aws/edge.yaml` | Un ALB privado, dos target groups y dos distribuciones CloudFront con HTTPS para gateway y OAuth. |
| `infra/aws/New-LabSigningKeys.ps1` | Genera el par de firma OAuth y guarda cada parte en un secreto distinto. |
| `infra/aws/Initialize-LabData.ps1` | Ejecuta por SSM el bootstrap de usuarios y bases, sin SSH ni contrasenas en comandos. |
| `infra/aws/bootstrap-data.py` | Inicializa PostgreSQL y MongoDB; verifica Redis con TLS, AUTH y PING desde la red privada. |
| `infra/aws/New-EdgeParameters.ps1` | Obtiene IDs del primer stack y prepara parametros para el segundo. |
| `infra/aws/Validate-Lab.ps1` | Valida plantillas y, opcionalmente, documentos IAM con AWS; no despliega. |

No tienes dominio propio: usaremos los nombres `https://d....cloudfront.net`
asignados por AWS y su certificado. No se compra ni registra un dominio.
La arquitectura cambia respecto al ALB publico del plan anterior:

```mermaid
flowchart LR
  B[Navegador: tu IP] -->|HTTPS| G[CloudFront gateway]
  B -->|HTTPS| O[CloudFront OAuth]
  G --> V[CloudFront VPC origin]
  O --> V
  V --> L[ALB privado]
  L --> GW[Gateway Fargate: paso 4]
  L --> AU[OAuth Fargate: paso 4]
  GW --> MS[Microservicios privados: paso 4]
  MS --> P[PostgreSQL]
  MS --> R[Redis TLS]
  MS --> M[MongoDB en EC2]
```

CloudFront acepta solo tu IPv4 y la IP del NAT, para que gateway pueda consultar
el issuer publico. Una funcion sobrescribe `Forwarded` con el host publico y
`proto=https`; Spring ya usa `forward-headers-strategy: framework`. La cache esta
desactivada y se reenvian cookies, Authorization y query strings. Cada hostname
va a su propio backend, evitando conflictos entre las rutas `/login` de ambos.
El tramo CloudFront-ALB usa HTTP por la conexion privada VPC origin; el tramo
ALB-tareas tambien es HTTP privado. Esto no equivale a TLS de extremo a extremo.

AWS documenta [VPC origins y su disponibilidad en Ohio](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/private-content-vpc-origins.html),
el [certificado para el nombre CloudFront](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/using-https-alternate-domain-names.html)
y las [politicas de cache](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/using-managed-cache-policies.html).

## 1. Preparar la sesion y publicar previamente los cambios del paso 2

En una ventana de PowerShell 7, situate en el repositorio. Si aun no has iniciado
sesion con el perfil `ordermanagement`, ejecuta:

```powershell
Set-Location D:\github\Microservices-OrderManagement
$ErrorActionPreference = 'Stop'

aws login --profile ordermanagement
if ($LASTEXITCODE -ne 0) { throw 'Completa el inicio de sesion AWS antes de continuar.' }
```

Si aparece el mensaje `No AWS region has been configured` y la pregunta
`AWS Region [us-east-1]:`, escribe **`us-east-2`** y pulsa Enter. Es Ohio, la
region elegida para el laboratorio. El mensaje pide configurar el perfil nuevo;
no indica que el inicio de sesion haya fallado.

En el navegador, selecciona **el proyecto que creaste en AWS Settings** y completa
el inicio de sesion. `ordermanagement` es el nombre local del perfil: la sesion
que elijas determina a que cuenta/proyecto accedera. Cambiar de proyecto solo en
la consola web no cambia automaticamente las credenciales de la terminal.

Si ya completaste este inicio de sesion y sigue vigente, continua directamente
con el siguiente bloque. En la misma ventana de PowerShell, configura el perfil
y comprueba la cuenta:

```powershell
Set-Location D:\github\Microservices-OrderManagement
$ErrorActionPreference = 'Stop'
$env:AWS_PROFILE = 'ordermanagement'
$env:AWS_DEFAULT_REGION = 'us-east-2'
$env:AWS_REGION = 'us-east-2'
$env:AWS_PAGER = ''
$region = 'us-east-2'
$foundation = 'om-lab-foundation'
$edge = 'om-lab-edge'

aws sts get-caller-identity --region $region
if ($LASTEXITCODE -ne 0) { throw 'Revisa la sesion AWS antes de continuar.' }
. .\infra\aws\Common.ps1
Assert-LabAccount
```

Revisa el campo `Account` de `get-caller-identity`: debe corresponder a la cuenta
terminada en `4466`. `Assert-LabAccount` detiene los scripts si la cuenta no
coincide. Si tu nuevo proyecto tiene otra cuenta, primero hay que revisar su
region, cuotas, permisos y credito, y despues adaptar esa comprobacion; no
continues con los comandos de despliegue de esta guia para esa otra cuenta.

Antes de iniciar recursos facturables, publica los cambios del paso 2 en ambos
repositorios y espera a que los CI publiquen las imagenes Docker correspondientes.
En `configs-msvcs`, comprueba que la rama `master` remota contenga los siete
`*-aws.yml`. El Config Server conserva su backend Git remoto. Revisa tus cambios
con `git status` y `git diff` en cada repo; estos pasos no hacen push automatico.

Los ocho servicios se desplegaran en el paso 4 con etiquetas SHA concretas de
Docker Hub. Preparar imagenes antes evita consumir credito mientras se compilan.

## 2. Validar antes de crear recursos

Los validadores se instalaron, con tu autorizacion, en directorios locales
ignorados por Git. En este equipo ejecuta:

```powershell
.\infra\aws\Validate-Lab.ps1 -IncludeAwsChecks
```

Si lo haces en otro equipo, instala primero Python y los validadores. Con Python
ya disponible, los comandos reproducibles son:

```powershell
python -m venv runtime/aws/.tools
.\runtime\aws\.tools\Scripts\python.exe -m pip install cfn-lint==1.64.0
New-Item -ItemType Directory -Force runtime/aws/.bin | Out-Null
Invoke-WebRequest 'https://github.com/aws-cloudformation/cloudformation-guard/releases/download/3.4.0/cfn-guard-v3-x86_64-windows-latest.tar.gz' -OutFile runtime/aws/.bin/guard.tar.gz
$actual = (Get-FileHash runtime/aws/.bin/guard.tar.gz -Algorithm SHA256).Hash.ToLowerInvariant()
$expected = 'e57fdf88bf6c3b151c35a5b3e2463bc8660dbf1011d0e639c1096f920f87fdd0'
if ($actual -ne $expected) { throw 'Checksum de cfn-guard incorrecto; no extraer ni ejecutar.' }
tar -xzf runtime/aws/.bin/guard.tar.gz -C runtime/aws/.bin
if ($LASTEXITCODE -ne 0) { throw 'No se pudo extraer cfn-guard.' }
.\infra\aws\Validate-Lab.ps1 -IncludeAwsChecks
```

Resultado obtenido al preparar los archivos:

- `cfn-lint 1.64.0`: cero errores, advertencias o mensajes informativos.
- `cfn-guard 3.4.0`: cero incumplimientos en las cinco reglas propias aplicables
  del laboratorio. Comprueban RDS privado/cifrado, Redis TLS/AUTH/cifrado, EC2
  IMDSv2/disco cifrado, ALB privado y HTTPS/cache desactivada. No es una auditoria
  completa ni una certificacion de seguridad.
- `validate-template` de AWS: las dos plantillas aceptadas.
- IAM Access Analyzer: 16 documentos, cero hallazgos; los ARN aun no creados se
  sustituyeron por ARN representativos para esta comprobacion estatica.
- Las comprobaciones de aprovisionamiento y cuotas del change set todavia no se
  ejecutaron. La simulacion de permisos permite CloudFront, Cloud Map y Secrets
  Manager adicionales; eso no garantiza capacidad ni exito al crear recursos.

No se encontro un trail duradero de CloudTrail configurado; hay historial de
eventos de administracion, de retencion limitada. Estas validaciones no crearon
un trail ni cambiaron la auditoria de la cuenta.

## 3. Preparar y revisar el primer change set

Un change set muestra que recursos se crearian, sin aprovisionarlos. Puede dejar
un stack en estado `REVIEW_IN_PROGRESS`; eso no significa que se haya desplegado.

```powershell
$foundationChange = 'create-foundation-' + (Get-Date -Format yyyyMMddHHmmss)
aws cloudformation create-change-set --stack-name $foundation --change-set-name $foundationChange --change-set-type CREATE --template-body file://infra/aws/foundation.yaml --capabilities CAPABILITY_IAM --parameters ParameterKey=LabDataPolicy,ParameterValue=DISPOSABLE-LAB-DELETE-DATA --tags Key=Project,Value=OrderManagement Key=Purpose,Value=TemporaryLab --region $region
if ($LASTEXITCODE -ne 0) { throw 'No se pudo preparar el change set.' }
aws cloudformation wait change-set-create-complete --stack-name $foundation --change-set-name $foundationChange --region $region
if ($LASTEXITCODE -ne 0) { throw 'Change set fallido. Consulta describe-change-set y describe-events antes de continuar.' }
aws cloudformation describe-change-set --stack-name $foundation --change-set-name $foundationChange --query 'Changes[].ResourceChange.{Action:Action,Resource:LogicalResourceId,Type:ResourceType}' --output table --region $region
aws cloudformation describe-events --stack-name $foundation --change-set-name $foundationChange --region $region
```

Debes ver **72 altas** y ninguna modificacion de recursos existentes. El VPC por
defecto no se usa. Los roles no llevan permisos AdministratorAccess. Los roles
ECS solo escriben logs e inyectan los secretos que necesita cada servicio; las
aplicaciones Java no reciben un rol para leer secretos por API.

`CAPABILITY_IAM` reconoce que el stack creara roles. Los servicios AWS tambien
pueden crear sus service-linked roles; no se les adjunta el rol administrador.

Si el nombre de stack ya existe, no cambies `CREATE` a `UPDATE` sin revisar el
estado y los cambios: los datos del laboratorio son desechables, y un reemplazo
podria eliminarlos. Para diagnosticar un fallo:

```powershell
aws cloudformation describe-change-set --stack-name $foundation --change-set-name $foundationChange --region $region
aws cloudformation describe-events --stack-name $foundation --change-set-name $foundationChange --region $region
```

## 4. Ejecutar el primer stack: AQUI EMPIEZA EL CONSUMO

**Este comando crea recursos facturables**, aunque aun no haya microservicios.
RDS, Redis, EC2, EBS, NAT y su IPv4 siguen consumiendo hasta eliminarlos. Hazlo
cuando puedas continuar con la prueba, y conserva las instrucciones de limpieza
del final. No es necesario mantenerlo durante la noche.

```powershell
aws cloudformation execute-change-set --stack-name $foundation --change-set-name $foundationChange --region $region
if ($LASTEXITCODE -ne 0) { throw 'No se pudo iniciar el stack.' }
aws cloudformation wait stack-create-complete --stack-name $foundation --region $region
if ($LASTEXITCODE -ne 0) { throw 'Revisa los eventos; no continues a inicializar datos si el stack fallo.' }
aws cloudformation describe-stacks --stack-name $foundation --query 'Stacks[0].Outputs' --output table --region $region
```

La creacion de RDS y Redis puede tardar varios minutos. No ejecutes otra creacion
si el waiter termina por timeout: primero mira el estado en CloudFormation. Si
aparece `ROLLBACK_COMPLETE`, revisa el error y elimina ese stack antes de un nuevo
intento; si queda `DELETE_FAILED`, resuelvelo para no dejar recursos facturables.

## 5. Inicializar bases y usuarios privados

Espera a que EC2 aparezca `Online` en Systems Manager. Puedes comprobarlo asi:

```powershell
$o = Get-LabOutputs -StackName $foundation
aws ssm describe-instance-information --filters "Key=InstanceIds,Values=$($o.MongoInstanceId)" --query 'InstanceInformationList[].{Instance:InstanceId,Status:PingStatus}' --output table --region $region
```

Cuando este `Online`:

```powershell
.\infra\aws\Initialize-LabData.ps1 -FoundationStack $foundation
```

El script espera a cloud-init, instala/inicia MongoDB 8.0 en Docker y crea:

| Servidor | Base | Usuario de aplicacion | Credencial |
| --- | --- | --- | --- |
| PostgreSQL | `msvc-customers` | `customers_app` | `CustomerDbSecretArn` |
| PostgreSQL | `msvc-products` | `products_app` | `ProductsDbSecretArn` |
| MongoDB | `msvc-orders` | `orders_app` | `OrdersMongoSecretArn` |
| MongoDB | `msvc-details-order` | `details_app` | `DetailsMongoSecretArn` |

Las contrasenas las genera Secrets Manager. No las escribas en GitHub Secrets,
`.env` del repositorio ni archivos YAML. El administrador PostgreSQL conserva
acceso de administracion; los servicios reciben identidades separadas. Mongo usa
`authentication-database` igual a su base, tal como el perfil AWS del paso 2.

Espera al mensaje `DATA_READY` y `REDIS_READY`. El script prueba login PostgreSQL
con `sslmode=verify-full`, login/escritura Mongo con cada usuario y Redis con
certificado TLS/hostname verificados, AUTH y PING. Las tablas SQL las creara
Flyway cuando arranquen customer y products en el paso 4.

MongoDB usa autenticacion, SG y red privada; **no se ha configurado TLS para
MongoDB**. Es una limitacion explicita del laboratorio. El disco EBS esta cifrado,
persistira al reiniciar la instancia y se eliminara al borrar el stack. No hay
replica ni backup automatico. La EC2 usa creditos CPU `standard`.

El nodo administrativo puede leer los seis secretos de BD y Redis para estas
comprobaciones; no puede leer las claves OAuth. El archivo de entorno Mongo se
guarda solo en el host privado, con permisos root `0600`, sobre EBS cifrado.
Un administrador del host puede acceder a esos secretos. No se publican puertos
SSH ni MongoDB a Internet.

Si el comando falla, consulta la salida SSM sin imprimir archivos de credenciales.
El script permite repetir la inicializacion con los mismos secretos; **no es una
herramienta de rotacion**. No cambies las contrasenas en Secrets Manager pensando
que eso cambia automaticamente el password en PostgreSQL/MongoDB.

## 6. Generar y guardar las claves de firma OAuth

```powershell
.\infra\aws\New-LabSigningKeys.ps1 -FoundationStack $foundation
```

Este comando genera un par RSA estandar de 3072 bits. La privada usa PKCS#8
Base64 y la publica X.509 Base64, formatos que espera el proyecto. Cada una queda
en un secreto distinto, con JSON `{"value":"..."}`. No se imprimen los valores.
Customer y orders solo recibiran la publica; la privada solo se inyectara en OAuth.

Ejecutalo una vez. Si los secretos ya tienen una version, se detiene para no
rotarlos accidentalmente. Si una subida fallo a la mitad, revisa ambos secretos
antes de continuar; no mezcles la publica de un par con la privada de otro.

El secreto del cliente OAuth se genero en `OAuthClientSecretArn`, clave JSON
`client_secret`; ese mismo valor se inyectara en gateway y OAuth.

## 7. Preparar HTTPS sin dominio propio

Obtiene tu IPv4 publica actual y genera los parametros a partir del primer stack:

```powershell
$clientIpv4 = (Invoke-RestMethod 'https://checkip.amazonaws.com').Trim()
$clientIpv4
.\infra\aws\New-EdgeParameters.ps1 -FoundationStack $foundation -ClientIpv4 $clientIpv4
```

Se crea `runtime/aws/validation/edge-parameters.json`, ignorado por Git. Contiene
IDs y direcciones, sin secretos. Si navegas con una VPN/proxy que usa otra IP,
indica esa IPv4 en `-ClientIpv4`; de lo contrario CloudFront respondera 403.

Prepara y revisa el segundo change set:

```powershell
$edgeChange = 'create-edge-' + (Get-Date -Format yyyyMMddHHmmss)
aws cloudformation create-change-set --stack-name $edge --change-set-name $edgeChange --change-set-type CREATE --template-body file://infra/aws/edge.yaml --parameters file://runtime/aws/validation/edge-parameters.json --tags Key=Project,Value=OrderManagement Key=Purpose,Value=TemporaryLab --region $region
if ($LASTEXITCODE -ne 0) { throw 'No se pudo preparar la entrada HTTPS.' }
aws cloudformation wait change-set-create-complete --stack-name $edge --change-set-name $edgeChange --region $region
if ($LASTEXITCODE -ne 0) { throw 'Revisa los eventos del segundo change set.' }
aws cloudformation describe-change-set --stack-name $edge --change-set-name $edgeChange --query 'Changes[].ResourceChange.{Action:Action,Resource:LogicalResourceId,Type:ResourceType}' --output table --region $region
aws cloudformation describe-events --stack-name $edge --change-set-name $edgeChange --region $region
```

Debes ver **13 altas**. El SG de tareas recibe solo dos reglas de acceso desde
el ALB, puertos 8080 y 9100. La regla del ALB permite el prefix list administrado
de CloudFront, que consume 55 entradas de cuota; no amplies el SG a todo Internet
si aparece un error de cuota. CloudFront creara su ENI y service-linked role.

Cuando hayas revisado el cambio, ejecuta:

```powershell
aws cloudformation execute-change-set --stack-name $edge --change-set-name $edgeChange --region $region
if ($LASTEXITCODE -ne 0) { throw 'No se pudo iniciar el segundo stack.' }
aws cloudformation wait stack-create-complete --stack-name $edge --region $region
if ($LASTEXITCODE -ne 0) { throw 'Revisa el estado antes de reintentar: CloudFront puede seguir desplegandose.' }
$e = Get-LabOutputs -StackName $edge
$e.GatewayUrl
$e.OAuthUrl
```

El ALB tambien factura desde su creacion. Los nombres/certificados asignados no
requieren comprar dominio, pero CloudFront no implica trafico ilimitado gratuito:
esta plantilla usa la creacion estandar, sin contratar planes de tarifa fija.

## 8. Valores que usaras en el paso 4

En la misma ventana:

```powershell
$o = Get-LabOutputs -StackName $foundation
$e = Get-LabOutputs -StackName $edge
$configServerUrl = "http://config-server.$($o.PrivateNamespace):8888"
$eurekaUrl = "http://eureka-server.$($o.PrivateNamespace):8761/eureka/"
$issuer = $e.OAuthUrl
$callback = "$($e.GatewayUrl)/login/oauth2/code/client-gateway-app"
[pscustomobject]@{
    CONFIG_SERVER_URL = $configServerUrl
    EUREKA_URL = $eurekaUrl
    POSTGRES_HOST = $o.PostgresHost
    MONGO_HOST = $o.MongoHost
    REDIS_HOST = $o.RedisHost
    OAUTH_ISSUER_URI = $issuer
    OAUTH_CLIENT_REDIRECT_URI = $callback
} | Format-List
```

Son endpoints, no contrasenas. OAuth y gateway deben compartir exactamente el
mismo issuer y callback. No agregues `:9100` ni `:8080` a las direcciones HTTPS
publicas. Config Server usara perfil `git,aws`; los otros siete, `aws`.

En las futuras definiciones ECS, variables sin secretos van en `environment`.
Los secretos van en `secrets`, con ARN y selector de clave JSON. Por ejemplo,
para **products**, este fragmento se integra en `containerDefinitions` en el
paso 4; no lo ejecutes ni sustituyas valores reales aqui:

```json
{
  "secrets": [
    {"name": "PRODUCTS_DB_USERNAME", "valueFrom": "<ProductsDbSecretArn>:username::"},
    {"name": "PRODUCTS_DB_PASSWORD", "valueFrom": "<ProductsDbSecretArn>:password::"},
    {"name": "REDIS_PASSWORD", "valueFrom": "<RedisSecretArn>:auth_token::"}
  ]
}
```

Usaremos Fargate Linux plataforma 1.4.0 o posterior para seleccionar claves JSON.
Las claves de firma usan `<SigningPublicSecretArn>:value::` y
`<SigningPrivateSecretArn>:value::`. Un `.env` local no se carga automaticamente
en ECS. Los archivos `runtime/aws/*.env.example` siguen siendo referencias.

## 9. Como reconocer que terminaste el paso 3

- Los dos stacks tienen `CREATE_COMPLETE`.
- El script de datos termino con `DATA_READY` y `REDIS_READY`.
- Los dos secretos de firma tienen version, sin copiar sus valores al chat.
- Tienes dos URL HTTPS y los endpoints/ARN del primer stack.
- El cluster ECS esta vacio: todavia no debes ver tareas o servicios Java.

**Es normal recibir 503** en las URL HTTPS en este punto: los target groups aun
no tienen tareas. Las entradas de Cloud Map tampoco tienen IPs registradas hasta
el paso 4. Por tanto, HTTPS aprovisionado no significa que OAuth ya haya pasado
una prueba de login. Arranque, cabeceras reenviadas, cookies, issuer/callback,
memoria Fargate y flujo de negocio se comprobaran con los servicios desplegados.

Si tu IP cambia, genera de nuevo los parametros y prepara un change set **UPDATE**
de `om-lab-edge`, con `edge.yaml` y esos parametros, revisando que cambie solo la
funcion/configuracion esperada. No abras el acceso a todas las IPs para resolverlo.

## 10. Limpieza: si no vas a continuar ahora, elimina el laboratorio

Parar tareas ECS o apagar EC2 **no elimina NAT, RDS, Redis, ALB ni discos**.
Para este laboratorio, la forma de finalizar el consumo recurrente es eliminar
los stacks y comprobar que la eliminacion termine. Guarda antes los datos que
quieras conservar: las plantillas usan `DeletionPolicy: Delete` intencionalmente
para todos los datos del laboratorio, sin snapshot final ni backup retenido.
Los secretos administrados por CloudFormation tambien se eliminan sin ventana de
recuperacion al borrar el stack; no reutilices aqui secretos de otros proyectos.
Este comportamiento se detalla en [DeletionPolicy de CloudFormation](https://docs.aws.amazon.com/AWSCloudFormation/latest/TemplateReference/aws-attribute-deletionpolicy.html).

Cuando solo has realizado el paso 3, **estos comandos borran irreversiblemente
las bases, datos MongoDB, cache, secretos y logs del laboratorio**:

```powershell
aws cloudformation delete-stack --stack-name $edge --region $region
if ($LASTEXITCODE -ne 0) { throw 'No se pudo iniciar la eliminacion de edge.' }
aws cloudformation wait stack-delete-complete --stack-name $edge --region $region
if ($LASTEXITCODE -ne 0) { throw 'Edge no se elimino; revisa CloudFormation antes de borrar foundation.' }

aws cloudformation delete-stack --stack-name $foundation --region $region
if ($LASTEXITCODE -ne 0) { throw 'No se pudo iniciar la eliminacion de foundation.' }
aws cloudformation wait stack-delete-complete --stack-name $foundation --region $region
if ($LASTEXITCODE -ne 0) { throw 'Foundation no se elimino; revisa los recursos pendientes.' }
```

Si ya desplegaste aplicaciones del paso 4, primero elimina sus servicios/tasks y
registros de discovery, y despues `edge` y `foundation`. No borres foundation con
tareas externas usando sus subredes/SG. La limpieza de CloudFront puede tardar;
si el waiter termina por timeout, consulta el estado antes de asumir un fallo.

Comprueba en CloudFormation que no queden stacks `DELETE_FAILED` y revisa en Ohio
NAT Gateways, direcciones Elastic IP, instancias/discos EC2, RDS, ElastiCache y
ALB del laboratorio. Revisa tambien distribuciones/VPC origins CloudFront,
namespace privado Cloud Map y secretos. Los service-linked roles vacios que AWS
pueda conservar no representan servicios ejecutandose. No elimines recursos de
otros proyectos ni el VPC por defecto.

El objetivo previo de reservar unos USD 5 para una sesion corta sigue siendo un
margen orientativo, no un limite automatico. Red, datos, logs, Cloud Map, secretos
y CloudFront tienen su facturacion propia; el tiempo de aprovisionamiento y
limpieza tambien cuenta. Consulta Billing y credito restante al finalizar, con
el retraso normal de actualizacion. Una zona Route 53 estandar se cobra por mes
sin prorrateo, con excepcion de pruebas eliminadas en menos de 12 horas, segun
[Route 53](https://aws.amazon.com/route53/pricing/). Consulta tambien
[CloudFront](https://aws.amazon.com/cloudfront/pricing/),
[Secrets Manager](https://aws.amazon.com/secrets-manager/pricing/) y
[Cloud Map](https://aws.amazon.com/cloud-map/pricing/).

Si vas a dejar la continuacion para otro dia, elimina los stacks hoy y recrealos
con estas mismas instrucciones. En una recreacion obtendras nuevas credenciales,
nuevos endpoints y nuevos nombres CloudFront: vuelve a obtener los outputs.
