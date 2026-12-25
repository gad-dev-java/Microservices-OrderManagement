# Desarrollo local

Todos los comandos de esta guía parten de la raíz del repositorio. El lanzador
interactivo está preparado para Windows con PowerShell 7.2+, JDK 21 y Docker
Desktop con contenedores Linux. La [E2E](../tests/e2e/README.md) también funciona
en Linux y se ejecuta sin preparar las credenciales de desarrollo.

## Preparar una configuración nueva

```powershell
.\scripts\Initialize-Local.ps1
.\scripts\Start-All.ps1
```

El inicializador crea ocho `runtime/*.env` y `infra/observability/.env` a partir de
sus plantillas. Genera contraseñas distintas para las cuatro bases y Grafana, una
clave de cliente compartida entre OAuth/Gateway y un par RSA de 2048 bits. Exporta
la pública como SubjectPublicKeyInfo y la privada como PKCS#8, en Base64 de una línea,
que son los formatos que consumen los servicios.

La clave pública se coloca en Customer, Orders y OAuth; la privada, solo en OAuth.
Los valores se guardan en archivos ignorados por Git y no se imprimen en consola.
El script no cambia contraseñas en bases ni crea recursos en la nube.

Si todos los `.env` ya existen, la inicialización no los modifica. Si existe solo
una parte, se detiene antes de escribir: completa la configuración manualmente
conservando las credenciales y claves que ya usas.

## Archivos y perfiles

| Servicio | Archivo | `SPRING_PROFILES_ACTIVE` |
| --- | --- | --- |
| Config Server | `runtime/config-server.env` | `git,observability-local` |
| Eureka | `runtime/eureka-server.env` | `observability-local` |
| Customer | `runtime/customer.env` | `observability-local,openapi-local` |
| Products | `runtime/products.env` | `observability-local,openapi-local` |
| Orders | `runtime/orders.env` | `observability-local,openapi-local` |
| Details Order | `runtime/details-order.env` | `observability-local,openapi-local` |
| OAuth | `runtime/oauth.env` | `observability-local` |
| Gateway | `runtime/gateway.env` | `observability-local,openapi-local` |
| Grafana | `infra/observability/.env` | No usa perfiles Spring |

Para completar una configuración parcial, copia únicamente las plantillas que
faltan, quitando `.example`, y reemplaza los valores `REPLACE_...`. Completa:

- `*_DB_USERNAME` y `*_DB_PASSWORD` para las cuatro bases.
- El mismo `OAUTH_PUBLIC_KEY` en Customer, Orders y OAuth.
- `OAUTH_PRIVATE_KEY` en OAuth y el mismo `OAUTH_CLIENT_SECRET` en OAuth/Gateway.
- `GRAFANA_ADMIN_PASSWORD` para el usuario local `admin` de Grafana.

Conserva los pares de claves existentes al completar archivos que faltan. Las URL
JDBC de las plantillas apuntan a los puertos locales de la tabla siguiente.

### Puertos de datos

| Servicio | Base | PostgreSQL | Redis |
| --- | --- | ---: | ---: |
| Customer | `msvc-customers` | 5432 | 6382 |
| Products | `msvc-products` | 5433 | 6379 |
| Orders | `msvc-orders` | 5434 | 6381 |
| Details Order | `msvc-details-order` | 5435 | 6380 |
| OAuth | — | — | 6383 |

Los cuatro Compose de negocio crean PostgreSQL con el usuario/contraseña de su
`.env`; OAuth tiene su propio Redis. Spring Boot inicia estas dependencias al
ejecutar el servicio. Flyway aplica las migraciones incluidas en cada aplicación.

Cambiar una contraseña en un `.env` no modifica la de un volumen PostgreSQL ya
inicializado. Si ya tenías datos, usa sus credenciales existentes o actualiza el
usuario correspondiente dentro de esa base.

### Sintaxis de los `.env`

Usa una asignación `NOMBRE=valor` por línea. `Start-Service.ps1` lee texto literal,
acepta comillas exteriores simples/dobles y comentarios en líneas separadas. No
evalúa expresiones, no expande variables y no admite valores multilínea ni comentarios
al final de una asignación. Guarda cada clave RSA en Base64 sin cabeceras PEM.

## Config Server: Git y native

Con `git,observability-local`, Config Server lee
[configs-msvcs](https://github.com/gad-dev-java/configs-msvcs), rama `master`. Los YAML
contienen referencias `${VARIABLE}`; cada microservicio recibe las credenciales de
su `.env` al arrancar. Config Server conserva solo la configuración compartida.

Editar una copia local de `configs-msvcs` no actualiza el repositorio remoto.
Publica sus cambios y reinicia los consumidores cuando corresponda.

Para usar los YAML incluidos en `config-server/src/main/resources/config`, cambia
solo su archivo local a `SPRING_PROFILES_ACTIVE=native,observability-local` y reinicia
Config Server y sus clientes. La E2E usa este modo para probar el checkout.

## Arrancar y operar

```powershell
.\scripts\Start-All.ps1
.\scripts\Start-All.ps1 -StartupTimeoutSeconds 600
.\scripts\Start-All.ps1 -Stop
```

Los dos primeros son alternativas: el segundo amplía la espera por comprobación.
El script arranca Prometheus/Grafana/Jaeger y espera cada servicio `UP`; también
espera el registro de los seis clientes en Eureka. Falla antes de avanzar si un
proceso termina o vence el tiempo de espera.

Las instancias iniciadas por este lanzador quedan registradas por PID, fecha y
comando. Al repetir el arranque las reutiliza. También puede reutilizar procesos
de IntelliJ/otras terminales si están saludables y sus métricas identifican el
servicio esperado, pero no adopta sus PID ni los detiene con `-Stop`.

`-Stop` termina los procesos que creó el lanzador, sus hijos Maven/Java y la
observabilidad. PostgreSQL y Redis permanecen disponibles y sus datos se conservan.
Los logs del lanzador están en `runtime/local-services/<fecha>/`.

### IntelliJ o un servicio individual

```powershell
.\scripts\Start-Service.ps1 -Service msvc-products
```

Para una ejecución desde IntelliJ, carga las variables de su `.env` y sus perfiles
en la configuración de ese servicio. Spring no lee `runtime/*.env` automáticamente.
Inicia primero Config Server, luego Eureka, los cuatro servicios de negocio, OAuth
y finalmente Gateway.

## Acceso a la API

El cliente OAuth local es `client-gateway-app`. El callback debe coincidir entre
OAuth y Gateway. Las plantillas nuevas explicitan:

```properties
CLIENT_REDIRECT_URI=http://localhost:8080/login/oauth2/code/client-gateway-app
```

`Get-LocalToken.py` lee el secreto desde `runtime/oauth.env` y pide la contraseña
del cliente registrado sin mostrarla. Reutiliza el flujo Authorization Code/PKCE
de la E2E y admite únicamente URLs de loopback. Lee la [demo de API](API-EXAMPLES.md).

## Problemas frecuentes

| Síntoma | Comprobación |
| --- | --- |
| Swagger devuelve 404 o redirige al login | Gateway y los cuatro servicios necesitan `openapi-local`; reinicia instancias anteriores |
| El lanzador reutiliza una versión vieja | Detén esa instancia en IntelliJ/su terminal y vuelve a arrancarla |
| Puerto ocupado por otra aplicación | El lanzador no pudo confirmar salud e identidad; revisa el proceso de ese puerto |
| Fallo de login PostgreSQL tras cambiar `.env` | La contraseña del usuario en el volumen debe coincidir con el archivo |
| Error exportando a `localhost:4318` | Comprueba el Compose de observabilidad y Jaeger |
| OAuth rechaza el callback | Comprueba `CLIENT_REDIRECT_URI` y reinicia OAuth tras modificarlo |
| Token válido pero respuesta 403 | Comprueba el rol requerido: las consultas de pedidos/detalles son administrativas |
| `.env` presentes pero faltan valores | El inicializador preserva archivos existentes; completa sus placeholders manualmente |

Para ver estado, usa Eureka y `http://localhost:8080/actuator/health`. Para métricas,
abre Grafana; un servicio sin tráfico puede no tener muestras de latencia.
