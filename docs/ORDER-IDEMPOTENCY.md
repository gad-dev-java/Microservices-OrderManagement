# Idempotencia al crear pedidos

`POST /api/v1/orders` admite la cabecera opcional `Idempotency-Key`.
El cliente genera una clave por intención de creación (por ejemplo, un UUID)
y conserva la misma clave al reintentar por timeout o pérdida de la respuesta.
Una nueva compra necesita otra clave. Sin cabecera, cada POST crea un pedido,
como antes; esos pedidos no quedan protegidos frente a reintentos.

## Contrato

- La clave identifica la operación de creación **del cliente autenticado**:
  `(uuid_customer del JWT, Idempotency-Key)` es única en PostgreSQL.
  Renovar el JWT conserva la misma operación; otro cliente puede usar la misma
  clave sin acceder al resultado del primero. Cada intento valida su JWT.
- Se admiten entre 1 y 128 caracteres: letras ASCII, dígitos y `. _ : -`.
  Distingue mayúsculas. Vacía, con espacios, demasiado larga o repetida en varias
  cabeceras devuelve HTTP `400`.
- El primer intento confirmado guarda HTTP `201`, `Location` y el cuerpo de la
  respuesta. El reintento devuelve ese resultado, incluido el timestamp y el
  UUID originales. No crea otro pedido ni vuelve a modificar el existente.
- Si el pedido cambió después, el replay sigue mostrando la respuesta inicial
  (`PENDING`, total cero). Consultar el pedido devuelve su estado actual,
  sujeto a los permisos de lectura del Gateway.
- El POST actual no recibe cuerpo: su único dato de negocio es la identidad
  del cliente. Si se añade un payload, habrá que guardar su huella y devolver
  `409` cuando una clave existente se reutilice con datos distintos.

## Transacción y concurrencia

Flyway aplica `V2__order_creation_idempotency.sql` y crea
`order_creation_requests`, sin modificar la migración V1 ni los pedidos previos.

1. Se valida la clave y se obtiene la identidad desde el JWT.
2. `INSERT ... ON CONFLICT DO NOTHING` intenta reservar la clave. La clave
   primaria compuesta coordina las instancias mediante PostgreSQL.
3. Quien consigue la reserva crea el pedido y guarda su respuesta original.
   JPA y JDBC participan en la **misma transacción** y conexión.
4. Si llega otra petición simultánea, su INSERT espera a la primera transacción.
   Si esta confirma, lee su respuesta en una nueva sentencia con aislamiento
   `READ COMMITTED`. Si revierte, puede adquirir la reserva y crear el pedido.

Un fallo antes del commit revierte tanto el pedido como la reserva. Una caída
después del commit permite recuperar la respuesta con la misma clave. No se
usa Redis ni memoria del proceso como autoridad, por lo que el registro
permanece al reiniciar la aplicación y se comparte entre réplicas.

No hay caducidad ni limpieza automática: borrar una clave permitiría volver
a crear el pedido con un reintento antiguo. La retención se deberá definir antes
de añadir una limpieza. La tabla crece una fila por creación con clave.

La garantía se limita al POST de Orders. Crear detalles y actualizar totales
siguen siendo operaciones independientes; no hay una transacción distribuida
que abarque los demás servicios.

## Uso local

Consulta el [ejemplo PowerShell completo](API-EXAMPLES.md#4-crear-el-pedido).
En Swagger local aparece `Idempotency-Key` como cabecera de creación.
El Gateway la reenvía al servicio sin requerir cambios adicionales.

Para una primera respuesta perdida, el cliente no debe depender de conocer el
UUID del pedido: repite el POST con la **clave que generó antes del primer envío**.
Puede recuperar el UUID del cuerpo de la nueva respuesta.

## Pruebas automáticas

```powershell
cd msvc-orders
.\mvnw.cmd verify
```

Requiere Java 21 y Docker Desktop. `OrderIdempotencyTests` inicia PostgreSQL 15,
Redis de Testcontainers y Orders en un puerto HTTP aleatorio, con sus propias
claves de prueba. No usa las bases ni secretos locales o de Azure.

Comprueba diez POST simultáneos, pérdida real del cuerpo HTTP mediante un proxy
de prueba, JWT renovado, rollback por fallo de escritura, aislamiento entre
clientes, claves distintas, replay después de actualizar el pedido, validación
de cabeceras y compatibilidad sin clave. Comprueba en PostgreSQL que solo exista
un pedido y una reserva para la operación protegida.

El CI existente ejecuta estas pruebas con `mvn verify`. La E2E también comprueba
el reintento a través del Gateway y OAuth, antes y después de actualizar el pedido.
