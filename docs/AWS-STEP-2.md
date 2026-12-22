# Paso 2: configuracion de la aplicacion para ECS/Fargate

Estado: cambios locales aplicados en Microservices-OrderManagement y
`D:/github/configs-msvcs`. No se han creado recursos AWS, secretos, certificados ACM
ni registros DNS. Los cambios de configuracion aun deben publicarse en Git antes
de que un Config Server conectado a GitHub pueda consumirlos.

## Perfil AWS y repositorio Git

Cada uno de los siete clientes de Config Server tiene ahora
`src/main/resources/application-aws.yml`. Ese perfil exige
`configserver:${CONFIG_SERVER_URL}` sin `optional:`, selecciona la etiqueta
`${CONFIG_GIT_LABEL:master}`, configura timeouts y desactiva Spring Docker Compose.
El arranque falla si Config Server no esta disponible. El perfil local conserva
su importacion opcional y sus dependencias de desarrollo.

En ECS se deben configurar estos perfiles:

| Aplicacion | SPRING_PROFILES_ACTIVE |
| --- | --- |
| config-server | `git,aws` |
| eureka-server y los seis microservicios | `aws` |

Config Server conserva `https://github.com/gad-dev-java/configs-msvcs` y `master`
como valores por defecto. Su `application-git.yml` permite sustituirlos con
`CONFIG_GIT_URI` y `CONFIG_GIT_LABEL`. Su perfil AWS limita Actuator a salud y
habilita sondas y cierre ordenado.

Se crearon siete archivos `<servicio>-aws.yml` en el repositorio de configs y
copias identicas en `config-server/src/main/resources/config/`. La copia sirve al
perfil native y a las pruebas; en AWS se seguira leyendo el repositorio Git.
Los archivos AWS se superponen a los archivos base para conservar rutas,
circuit breakers y nombres de servicios. Los ajustes estan en los perfiles de
cada aplicacion porque una configuracion especifica de servicio puede prevalecer
sobre un archivo compartido `application-aws.yml`.

Antes del despliegue hay que publicar los cambios de ambos repositorios y comprobar
desde la red interna que `/<servicio>/aws/master` contiene los nuevos property
sources `-aws.yml`. Tener Config Server disponible no demuestra que los archivos
nuevos ya esten publicados. La modificacion previa de `msvc-products.yml` en el
repositorio de configs se ha conservado.

## Redis: conexion automatica, TLS y claves separadas

Se modificaron las clases `RedisConfig` de customer, products, orders,
details-order y oauth. Se elimino la construccion manual de Jedis que solo leia
host y puerto. Spring Boot crea ahora el `RedisConnectionFactory`, utilizando
las propiedades completas de conexion. Se mantiene Jedis como cliente y los
serializadores anteriores.

En AWS, cada perfil configura:

```yaml
spring:
  data:
    redis:
      client-type: jedis
      host: ${REDIS_HOST}
      port: ${REDIS_PORT:6379}
      username: ${REDIS_USERNAME:}
      password: ${REDIS_PASSWORD}
      ssl:
        enabled: true
      connect-timeout: 3s
      timeout: 5s
```

El nodo propuesto es Redis con cluster mode deshabilitado; se usara su endpoint
primario y AUTH token. Si se elige ACL, se puede proporcionar REDIS_USERNAME.
El puerto 6379 corresponde a ElastiCache; el 10000 comentado antes correspondia
a Azure Managed Redis.

El cache mantiene TTL de diez minutos y serializacion JSON. Sus claves tienen
el formato `<spring.application.name>::<cache>::<key>`, evitando colisiones entre
servicios que compartan un nombre de cache. Los prefijos separan claves, no
implementan autorizacion. Esta regla corresponde a Spring Cache; escrituras
directas futuras con RedisTemplate necesitan su propio namespace.

Sin el perfil AWS, las conexiones locales y del CI siguen admitiendo Redis sin
TLS ni contrasena. El cambio de prefijo deja las entradas antiguas sin utilizar;
pueden expirar por su TTL, sin borrar claves ajenas.

## Eureka y direcciones privadas

Los clientes AWS requieren `EUREKA_URL`, habilitan registro/consulta y usan
`prefer-ip-address: true`. El identificador incluye nombre, IP privada y puerto
para distinguir tareas y revisiones. Los clientes Feign y las rutas `lb://`
siguen usando Eureka; no se han sustituido por direcciones publicas.

Se corrigio `DefaultZone` a `defaultZone` en orders y details-order en ambos
repositorios: esa clave del mapa es sensible a mayusculas. Eureka Server conserva
el modo standalone, sin registrarse ni consultar peers.

Para el paso 3 se proponen nombres privados estables mediante ECS service
discovery / Cloud Map:

```text
CONFIG_SERVER_URL=http://config-server.ordermanagement.internal:8888
EUREKA_URL=http://eureka-server.ordermanagement.internal:8761/eureka/
```

Son nombres propuestos, aun no creados. Cloud Map solo resolvera los puntos de
arranque; Eureka seguira descubriendo las aplicaciones. En el paso 3 hay que
validar permisos, crear el namespace privado y sus registros, incluir su coste
y permitir los puertos necesarios entre security groups. Las IP anunciadas por
Eureka deben ser las privadas de las tareas y accesibles desde los demas servicios.

## OAuth, gateway y HTTPS

En `msvc-oauth/.../security/SecurityConfig.java`, la URL de retorno ya no se
construye siempre con HTTP y el puerto 8080. Se lee `client.redirect-uri`, con
el comportamiento local anterior como fallback. El perfil AWS exige la variable
`OAUTH_CLIENT_REDIRECT_URI` tanto en OAuth como en gateway.

El AuthorizationServerSettings aplica explicitamente
`spring.security.oauth2.authorizationserver.issuer`. Se corrigio la clave base
mal escrita `authorization server` a `authorizationserver` en ambos repositorios.

Ejemplo de valores a sustituir por los dominios reales:

```text
OAUTH_ISSUER_URI=https://auth.example.invalid
OAUTH_CLIENT_REDIRECT_URI=https://api.example.invalid/login/oauth2/code/client-gateway-app
```

El issuer debe ser la misma URL publica HTTPS en OAuth y gateway, no la IP privada
de una tarea. El callback debe coincidir exactamente en el cliente registrado y
el gateway. El client secret debe coincidir tambien; cada aplicacion lo recibe
como secreto. Los dominios `.invalid` de las plantillas son ejemplos y no funcionan.

Ambos perfiles reconocen las cabeceras del ALB mediante
`server.forward-headers-strategy: framework` y usan cookies Secure, HttpOnly y
SameSite=Lax. Solo el ALB debe poder acceder a sus puertos publicables. En el paso
3 se configuraran las reglas por dominio y el certificado. El gateway descubre
al proveedor mediante su issuer HTTPS, por lo que necesita salida a esa URL y
OAuth debe estar listo antes de arrancarlo.

El identificador `kid` de la clave JWK se obtiene ahora de su thumbprint publico.
La misma clave mantiene el mismo identificador entre reinicios de tareas; una
clave distinta produce otro. La generacion y verificacion de firmas siguen a
cargo de las bibliotecas existentes. No se han generado ni guardado claves nuevas.

Las sesiones y autorizaciones OAuth siguen en memoria. Este laboratorio usara
una replica; despues de reinicios puede ser necesario volver a iniciar sesion.
No se presenta esta adaptacion como un despliegue OAuth con alta disponibilidad.

## PostgreSQL y MongoDB

Customer y products reciben el mismo POSTGRES_HOST, pero conservan bases y usuarios
separados. La URL JDBC de AWS exige `sslmode=verify-full` y el bundle publico de
RDS Ohio. Se descargaron sus certificados desde el endpoint HTTPS oficial de AWS
y se incorporaron en `certs/us-east-2-bundle.pem` en ambos servicios. Los Dockerfile
los copian a `/app/certs/us-east-2-bundle.pem`; `RDS_CA_BUNDLE` permite otra ruta.
Son certificados publicos de confianza, no claves privadas.

Se mantienen las migraciones Flyway existentes, pools JDBC acotados y logs SQL
desactivados en AWS. Products conserva `ddl-auto: validate`; customer conserva
`ddl-auto: none`, como su configuracion anterior. No se han alterado migraciones
publicadas ni esquemas existentes. Los roles de PostgreSQL y las bases se
crearan en el paso 3 antes de arrancar las aplicaciones.

Orders y details-order reciben MONGO_HOST y, por defecto, puerto 27017 del servidor
compartido. Sus bases, usuarios y contrasenas permanecen separados. En AWS, la
base de autenticacion por defecto es la de cada servicio; las variables
ORDERS_MONGO_AUTH_DATABASE y DETAILS_ORDER_MONGO_AUTH_DATABASE permiten ajustarla
si los usuarios se crean en otra base. El paso 3 debe crear esos usuarios con
permisos limitados a su base. MongoDB quedara dentro de la red privada; estos
ajustes no configuran por si solos TLS del servidor MongoDB.

## Salud y variables de ECS

Los perfiles AWS exponen solo salud, sin detalles, y habilitan:

- `/actuator/health/liveness`: estado de vida, sin depender de que una BD responda.
- `/actuator/health/readiness`: disponibilidad; incluye db/redis o mongo/redis
  segun el servicio. OAuth incluye Redis; gateway y servidores usan readinessState.

OAuth y gateway permiten consultar salud sin iniciar sesion, para que funcionen
las sondas. Se mantienen las reglas de autorizacion de las APIs. El cierre es
graceful; el stopTimeout de ECS se definira en la infraestructura.

Hay ocho plantillas en `runtime/aws/*.env.example`. Los archivos reales
`runtime/aws/*.env` estan ignorados por Git. Estas plantillas son una referencia:
ECS no lee automaticamente archivos .env. Los valores deben declararse en la
task definition o en la infraestructura que la genere.

| Variables | Aplicaciones |
| --- | --- |
| SPRING_PROFILES_ACTIVE, CONFIG_SERVER_URL, CONFIG_GIT_LABEL | Clientes de Config Server; el servidor usa su plantilla propia |
| EUREKA_URL | Customer, products, orders, details-order, oauth, gateway |
| REDIS_HOST, REDIS_PORT, REDIS_PASSWORD | Los cinco servicios con Redis |
| POSTGRES_HOST, CUSTOMER_DB_USERNAME / PASSWORD | Customer |
| POSTGRES_HOST, PRODUCTS_DB_USERNAME / PASSWORD | Products |
| MONGO_HOST, ORDERS_MONGO_USERNAME / PASSWORD | Orders |
| MONGO_HOST, DETAILS_ORDER_MONGO_USERNAME / PASSWORD | Details-order |
| OAUTH_ISSUER_URI, OAUTH_CLIENT_REDIRECT_URI, OAUTH_CLIENT_SECRET | OAuth y gateway |
| OAUTH_PUBLIC_KEY | OAuth, customer y orders |
| OAUTH_PRIVATE_KEY | Solo OAuth |

Hostnames, perfiles y URLs se pueden pasar como `environment`. Contrasenas,
AUTH token, client secret y clave privada se inyectaran usando `secrets` con
referencias a SSM SecureString o Secrets Manager. No deben sustituirse sus valores
reales dentro de los YAML del repositorio ni subirse los archivos .env.

## Verificacion local y pendientes

Se ejecuto Maven verify en los ocho proyectos: **208 pruebas, sin fallos ni errores**
en las ejecuciones finales. Incluyen:

- Config Server leyendo los siete perfiles AWS desde un repositorio Git local de prueba.
- Config Client fallando al arrancar sin Config Server en el perfil AWS.
- Configuracion Jedis con TLS, usuario, contrasena y timeouts, y aislamiento de claves.
- Callback HTTPS, issuer publico y estabilidad del kid al recrear el JWKSource.
- Salud anonima de OAuth y gateway y proteccion de rutas del gateway con su cadena real.
- Pruebas existentes de servicios, controladores y persistencia; products usa PostgreSQL 15 con Testcontainers.

Se construyeron localmente las imagenes de customer y products y se comprobo el
bundle RDS dentro de ambas. Sus nuevos .dockerignore limitan el contexto al
Dockerfile, el jar y los certificados, evitando incluir archivos locales ajenos.
Se corrigieron dos comparaciones de timestamp en CustomerControllerTest para
validar una hora reciente en lugar de exigir el mismo segundo exacto.

Las pruebas no se conectaron a RDS ni ElastiCache reales y no verificaron el flujo
completo a traves de un ALB. Esas comprobaciones requieren el paso 3 y la prueba
del laboratorio. Antes de iniciar esa etapa siguen pendientes publicar los
cambios, definir HTTPS y crear las dependencias de datos/red.

## Referencias

- [Spring Boot 3.4: conexiones Redis](https://docs.spring.io/spring-boot/3.4/reference/data/nosql.html).
- [Spring Cloud Config Client](https://docs.spring.io/spring-cloud-config/reference/client.html).
- [Spring Cloud Netflix: defaultZone y registro](https://docs.spring.io/spring-cloud-netflix/reference/spring-cloud-netflix.html).
- [ECS service discovery y DNS privado](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/service-discovery.html).
- [RDS: certificados y verificacion TLS](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/UsingWithRDS.SSL.html).
- [Bundle publico de Ohio](https://truststore.pki.rds.amazonaws.com/us-east-2/us-east-2-bundle.pem).
