# Demo HTTP del pedido

Ejemplos para PowerShell 7.2+, desde la raíz del proyecto, con los ocho servicios
arrancados. Usan datos de desarrollo. La [E2E](../tests/e2e/README.md) ejecuta el
recorrido completo con cuentas y datos temporales en un entorno separado.

## Endpoints y permisos del Gateway

| Método | Ruta | Acceso |
| --- | --- | --- |
| GET | `/api/v1/products` y `/api/v1/products/{uuid}` | Público |
| POST | `/api/v1/customers` | Público; asigna `USER` |
| PUT | `/api/v1/customers` | `USER`; identifica al cliente por el JWT |
| GET | `/api/v1/customers/{uuid}` y `/api/v1/customers/email/{email}` | `ADMIN` |
| POST | `/api/v1/orders` | `USER` |
| PUT | `/api/v1/orders?uuidOrderDetail=...&uuidOrder=...` | `USER` |
| DELETE | `/api/v1/orders/{uuid}` | `USER`; cambia el estado a `CANCELED` |
| GET | `/api/v1/orders/{uuid}` | `ADMIN` |
| POST | `/api/v1/order-details` | `USER` |
| GET | `/api/v1/order-details/{uuid}` | `ADMIN` |

Estas reglas pertenecen al Gateway. Los servicios internos se comunican por Feign
usando Eureka. Swagger central adapta las definiciones para ejecutar por el Gateway.

## 1. Registrar un cliente

```powershell
$baseUrl = 'http://localhost:8080'
$email = "demo-$([guid]::NewGuid().ToString('N').Substring(0,8))@example.invalid"
$body = @{
    name = 'Cliente'
    last_name = 'Demo'
    email = $email
    password = 'DemoLocal!2026'
    phone = '987654321'
} | ConvertTo-Json

$cliente = Invoke-RestMethod -Method Post "$baseUrl/api/v1/customers" `
    -ContentType 'application/json' -Body $body
$cliente.data
```

Respuesta esperada: HTTP `201`, con `data.uuid`, `name` y `last_name`.

## 2. Obtener un JWT emitido por OAuth

Con Python 3.11+ disponible:

```powershell
$userToken = python scripts/Get-LocalToken.py --email $email
# Introduce DemoLocal!2026 cuando pida la contraseña del cliente.
if ($LASTEXITCODE -ne 0) { throw 'No se pudo obtener el token local.' }
$userHeaders = @{ Authorization = "Bearer $userToken" }
```

El helper lee `OAUTH_CLIENT_SECRET` de `runtime/oauth.env`, mantiene las cookies del
login, valida `state`, utiliza PKCE y canjea el código en `/oauth2/token`. Solo devuelve
el access token a stdout para guardarlo en la variable. No usa un password grant.

Para una configuración previa que tenga otro callback, puedes explicitarlo:

```powershell
$userToken = python scripts/Get-LocalToken.py --email $email `
    --redirect-uri http://127.0.0.1:8080/login/oauth2/code/client-gateway-app
```

Utiliza exactamente el callback registrado en OAuth. Las plantillas nuevas usan
`localhost`; si cambias `CLIENT_REDIRECT_URI`, reinicia OAuth. Puedes consultar sus
endpoints en `http://localhost:9100/.well-known/openid-configuration`.

En [Swagger central](http://localhost:8080/swagger-ui.html), pega el valor de
`$userToken` en **Authorize**, sin escribir `Bearer`. No publiques el token.

## 3. Elegir un producto disponible

```powershell
$catalogo = Invoke-RestMethod "$baseUrl/api/v1/products?size=5&stock=2"
$producto = $catalogo.data.content[0]
$producto | Select-Object uuid_product, name, price, stock
```

La página usa `data.content` y `data.page`; puedes añadir `name`, `minPrice`,
`maxPrice`, `stock` y `sort=name,asc` a la consulta.

## 4. Crear el pedido

```powershell
$pedidoHeaders = @{
    Authorization = "Bearer $userToken"
    'Idempotency-Key' = [guid]::NewGuid().ToString()
}
$pedido = Invoke-RestMethod -Method Post "$baseUrl/api/v1/orders" -Headers $pedidoHeaders
$pedidoId = $pedido.data.uuid_order
$pedido.data
```

Respuesta: HTTP `201`, `status_order=PENDING`, `total_price=0` y `uuid_customer`
igual al UUID del cliente incluido en el token. Este POST no necesita cuerpo JSON.

Si se pierde la respuesta o falla la conexión, repite **con el mismo `$pedidoHeaders`**:

```powershell
$reintento = Invoke-RestMethod -Method Post "$baseUrl/api/v1/orders" -Headers $pedidoHeaders
if ($reintento.data.uuid_order -ne $pedidoId) { throw 'Pedido duplicado.' }
```

Una nueva intención de compra necesita otra clave. La cabecera es opcional por
compatibilidad: sin ella cada POST crea un pedido. Consulta el contrato, la
concurrencia y las limitaciones en [Idempotencia de pedidos](ORDER-IDEMPOTENCY.md).

## 5. Crear un detalle con dos unidades

```powershell
$detalleBody = @{
    uuid_order = $pedidoId
    uuid_product = $producto.uuid_product
    amount = 2
} | ConvertTo-Json

$detalle = Invoke-RestMethod -Method Post "$baseUrl/api/v1/order-details" `
    -Headers $userHeaders -ContentType 'application/json' -Body $detalleBody
$detalleId = $detalle.data.uuid_detail
$detalle.data
```

Respuesta: HTTP `201`, con el pedido asociado, `amount=2`, nombre del producto y
`unit_price` obtenido de Products. Details Order consulta tanto Orders como Products.

## 6. Actualizar y comprobar el total

```powershell
$query = "uuidOrderDetail=$detalleId&uuidOrder=$pedidoId"
$actualizado = Invoke-RestMethod -Method Put "$baseUrl/api/v1/orders?$query" -Headers $userHeaders
$actualizado.data

$esperado = [decimal]$producto.price * 2
if ([decimal]$actualizado.data.total_price -ne $esperado) { throw 'Total inesperado.' }
if ($actualizado.data.status_order -ne 'DELIVERED') { throw 'Estado inesperado.' }
```

Este PUT consulta el detalle persistido, actualiza el total y devuelve HTTP `201`.
El contrato actual calcula el total de ese detalle y asigna `DELIVERED` en esta operación.

## 7. Consultar el resultado con un administrador

Un cliente recién registrado conserva `USER`; sus GET de pedidos/detalles por el
Gateway reciben `403`. Si ya tienes una cuenta con `ADMIN`, obtén su token con el
mismo helper y ejecuta:

```powershell
$adminEmail = Read-Host 'Email del administrador local'
$adminToken = python scripts/Get-LocalToken.py --email $adminEmail
if ($LASTEXITCODE -ne 0) { throw 'No se pudo obtener el token de administrador.' }
$adminHeaders = @{ Authorization = "Bearer $adminToken" }

$persistido = Invoke-RestMethod "$baseUrl/api/v1/orders/$pedidoId" -Headers $adminHeaders
$persistido.data
Invoke-RestMethod "$baseUrl/api/v1/order-details/$detalleId" -Headers $adminHeaders
```

La E2E prepara su administrador BCrypt dentro de la base temporal y verifica estas
lecturas, el rechazo del cliente normal y la invalidación de la caché del pedido.
Para reproducir también esa parte sin configurar cuentas administrativas locales:

```powershell
python tests/e2e/run.py
```
