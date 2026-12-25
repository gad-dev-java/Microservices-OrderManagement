# Flujo E2E de Order Management

El workflow **E2E - Order Management**, job **Flujo E2E completo**, valida por HTTP
el recorrido real entre los ocho servicios. Se ejecuta en cada pull request hacia
`master`, push a `master` y desde **Actions > E2E - Order Management > Run workflow**.

No requiere secretos de GitHub, Docker Hub, Azure ni los archivos `runtime/*.env`.
Las claves RSA y credenciales se generan para cada ejecucion y se descartan al
eliminar su entorno.

## Que valida

1. Salud de Config Server, Eureka y los seis clientes; registro de estos en Eureka.
2. Registro de un cliente mediante `POST /api/v1/customers` del Gateway.
3. Login real en OAuth con formulario, cookies, Authorization Code, PKCE y canje
   del codigo en `/oauth2/token`; identidad y rol `USER` del JWT emitido.
4. Consulta paginada de Products y lectura repetida del producto seleccionado.
5. Rechazo de la creacion de un pedido sin autenticacion.
6. Creacion del pedido con el UUID del cliente del token, estado `PENDING` y total cero.
7. Reintento con la misma `Idempotency-Key`: misma respuesta y `Location` a traves del Gateway.
8. Rechazo con 403 cuando ese cliente intenta una consulta reservada a `ADMIN`.
9. Login OAuth de un administrador distinto, creado solo como fixture E2E.
10. Consulta del pedido inicial para comprobar su persistencia y llenar su cache.
11. Creacion de un detalle de dos unidades; se comprueban pedido, producto y precio.
12. Consulta repetida del detalle persistido.
13. Actualizacion del total mediante `PUT /api/v1/orders`, usando el detalle creado.
14. Lecturas repetidas que confirman propietario, total y estado actualizado,
    incluyendo la invalidacion del valor inicial de la cache.
15. Reintento del POST original despues de actualizar el pedido: conserva su respuesta
    inicial y no modifica el estado ni el total actuales.

El flujo respeta el contrato actual: crear el detalle y actualizar el pedido son
dos llamadas distintas. El `PUT` deja el pedido en `DELIVERED` y calcula el total de
ese detalle como precio por cantidad. La prueba usa un pedido con un detalle;
no introduce un ciclo de envio ni agregacion de varios detalles.

Las operaciones de negocio pasan por el Gateway. La autenticacion utiliza el
Authorization Server real, las contrasenas almacenadas con BCrypt y sus JWT; no
se habilita otro grant ni se altera la seguridad de los servicios. Las consultas
administrativas se hacen con el administrador separado, conservando el rol
normal del cliente que crea el pedido.

## Entorno aislado

`compose.yaml` levanta ocho aplicaciones compiladas desde este checkout, PostgreSQL,
Redis y un contenedor Python que ejecuta el recorrido HTTP. No publica puertos,
usa un nombre de proyecto aleatorio `om-e2e-<id>` y se puede ejecutar mientras
el entorno de desarrollo sigue activo.

PostgreSQL contiene cuatro bases con sus propios usuarios. Cada aplicacion ejecuta
sus migraciones Flyway reales. El administrador E2E se inserta despues del arranque
en esa base temporal; no usa el administrador de ejemplo de las migraciones.
Redis tiene cinco bases logicas, una por servicio consumidor, y no persiste datos.

Config Server usa `native,e2e`: entrega los YAML incluidos en su JAR y dos archivos
de perfil E2E que ajustan las URLs OAuth al DNS interno de Compose. Las credenciales,
hosts de PostgreSQL/Redis y Eureka se inyectan exclusivamente en esos contenedores.
Esto permite probar una version reproducible del checkout sin depender del estado
del repositorio Git remoto de configuracion. El perfil `git` de desarrollo/Azure
se conserva.

Las comprobaciones de salud y dependencias `service_healthy` controlan el arranque;
el recorrido tambien espera los registros de Eureka. Se reintentan consultas
de disponibilidad/descubrimiento. Los reintentos de creacion son comprobaciones
explicitas con la misma `Idempotency-Key`, no una recuperacion que oculte errores.

## Ejecutarlo localmente

Necesitas JDK 21, Python 3.11 o posterior y Docker Desktop/Engine con Compose v2.
Desde la raiz del repositorio:

```powershell
python tests/e2e/run.py
```

El comando empaqueta los ocho servicios con Maven Wrapper, omitiendo la ejecucion
de pruebas unitarias, que siguen en sus workflows existentes. Luego construye las
imagenes con los Dockerfile del proyecto y ejecuta la E2E. No publica imagenes.

Si ya compilaste los JAR de la version que quieres probar:

```powershell
python tests/e2e/run.py --skip-build
```

Para una ruta particular de cache Maven o un arranque mas lento:

```powershell
python tests/e2e/run.py --maven-repo C:/Users/Gad/.m2/repository --timeout 600
```

El comando devuelve codigo distinto de cero si falla compilacion, arranque, alguna
comprobacion o la limpieza. Conserva los logs aunque el recorrido falle y siempre
intenta eliminar los contenedores, red, volumenes e imagenes locales de ese proyecto
E2E. Las imagenes base y la cache de construccion de Docker pueden reutilizarse.
No ejecuta `prune` ni detiene los servicios de desarrollo.

## Resultados

En `tests/e2e/reports/<id>/` quedan:

- `junit.xml`: resultado y duracion de cada comprobacion del recorrido.
- `summary.json`: resumen de los pasos.
- `journey.log` y `services.log`: salida de la prueba y logs de los servicios.
- Logs de compilacion, construccion, arranque y limpieza.
- `infrastructure.xml` si hay un fallo de preparacion/ejecucion/limpieza.

Las credenciales generadas y los logs sin procesar estan en `.runtime/<id>/`,
fuera de los artifacts. El archivo de credenciales se elimina al limpiar con exito.
Los logs compartidos ocultan las credenciales temporales, claves y tokens. `.runtime`,
`reports` y `__pycache__` estan excluidos de Git.

GitHub muestra el resultado por paso en el resumen del job y sube los reportes y
logs como artifact **resultados-e2e-...**, incluso cuando falla, con retencion de
siete dias. El workflow tiene permisos de lectura y actions fijadas por SHA.

## Relacion con el CI/CD existente

Este workflow es un check independiente. Los CI unitarios, JaCoCo, SonarQube,
Trivy, publicacion en Docker Hub y CD de Azure conservan su comportamiento.
Para exigir esta E2E antes de fusionar un PR, configura **Flujo E2E completo** como
check obligatorio en la regla de proteccion/ruleset de `master`, cuando ya haya
aparecido en una ejecucion de GitHub. No se modifican esas reglas automaticamente.

El workflow independiente no bloquea por si mismo una publicacion o un despliegue
que otro workflow haya iniciado por un push directo a `master`.

Referencias: [dependencias y salud en Compose](https://docs.docker.com/compose/how-tos/startup-order/)
y [endpoints del Authorization Server](https://docs.spring.io/spring-authorization-server/reference/protocol-endpoints.html).
