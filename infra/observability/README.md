# Observabilidad local

Los ocho servicios se ejecutan en Windows con `scripts/Start-Service.ps1` y el perfil `observability-local`. Este Compose ejecuta Prometheus, Grafana y Jaeger en Docker Desktop.

| Servicio | Puerto local |
| --- | --- |
| config-server | 8888 |
| eureka-server | 8761 |
| msvc-customer | 18032 |
| msvc-products | 18031 |
| msvc-orders | 18033 |
| msvc-details-order | 18034 |
| msvc-oauth | 9100 |
| msvc-gateway | 8080 |

Los `pom.xml` incluyen Actuator, el registro Prometheus de Micrometer y el starter OpenTelemetry de Spring Boot 4. Orders, Details Order y OAuth tambien incluyen `io.github.openfeign:feign-micrometer` para observar sus llamadas Feign y propagar el contexto de traza.

Las exportaciones quedan desactivadas por defecto en cada `application.yml`. Los archivos `application-observability-local.yml` las habilitan exclusivamente para el perfil local, con muestreo 100%, histogramas HTTP, etiquetas de aplicacion/entorno y exportacion OTLP/HTTP a Jaeger.

En los archivos privados `runtime/*.env`, activar `SPRING_PROFILES_ACTIVE=observability-local`. Config Server debe conservar ambos perfiles: `SPRING_PROFILES_ACTIVE=git,observability-local`. Los archivos `.env` reales siguen ignorados; el cambio de perfil no modifica sus credenciales. No activar este perfil en Azure.

Arrancar Config Server, luego Eureka, los cuatro servicios de negocio, OAuth y Gateway, cada uno en su terminal mediante `scripts/Start-Service.ps1`. PostgreSQL y Redis locales son administrados por el Compose de cada servicio, como antes.

Gateway y OAuth tienen una cadena de seguridad adicional, activa solo en `observability-local`, que permite leer `/actuator/prometheus`. Las demas rutas conservan su configuracion de seguridad. La exportacion OTLP de logs queda desactivada en esta etapa; los logs siguen en consola con correlacion cuando hay una traza activa.

## Arranque

Desde la raiz del repositorio, con `infra/observability/.env` completado:

```powershell
docker compose --env-file infra/observability/.env -f infra/observability/compose.yaml up -d
```

- Grafana: http://localhost:3000, usuario `admin` y contrasena de `.env`.
- Prometheus: http://localhost:9090/targets. Los ocho servicios deben aparecer UP.
- Jaeger: http://localhost:16686. Receptor OTLP/HTTP: http://localhost:4318/v1/traces.

## Compatibilidad de Jaeger y Grafana

Jaeger queda fijado en **2.20.0**. El plugin de Jaeger usado por Grafana 13.4.1 todavia consulta rutas v1 como `/api/services` y `/api/traces?service=...`, retiradas desde Jaeger 2.21. Con Jaeger 2.23.0 se recibian trazas y se podian abrir por ID, pero el plugin no podia listar servicios ni buscar trazas. No actualizar esta imagen sin volver a validar esas operaciones en Grafana.

Problema documentado por el proyecto Grafana: https://github.com/grafana/grafana-jaeger-datasource/issues/87

## Telemetria interna de Jaeger

`jaeger_query.enable_tracing: false` y `OTEL_TRACES_EXPORTER=none`, aplicados solo al contenedor Jaeger, desactivan su autoinstrumentacion y el exportador SDK propio que intentaba conectarse a localhost:4317.

Las trazas de Gateway y Products siguen entrando por el receptor HTTP 4318 y pasan por la pipeline `traces` a `jaeger_storage_exporter`. Estos ajustes no desactivan la recoleccion de las aplicaciones ni cambian sus perfiles.

## Comprobacion desde Grafana

1. Ir a Connections > Data sources > Jaeger: la comprobacion de salud debe ser correcta.
2. En Explore seleccionar Jaeger y buscar el servicio `msvc-gateway` en los ultimos 15 minutos.
3. Abrir una traza correspondiente a una consulta de Products. Debe contener spans de `msvc-gateway` y `msvc-products` bajo el mismo traceId.
4. En Explore seleccionar Prometheus y consultar `up{job=~"msvc-gateway|msvc-products"}`. Ambos valores deben ser 1.

Para generar una peticion nueva:

```powershell
Invoke-RestMethod http://localhost:8080/api/v1/products
```

Esperar unos segundos para la exportacion por lotes. Si faltan trazas recientes, comprobar que los servicios involucrados tienen activo `observability-local`.

Validacion de la correccion: salud de ambas fuentes OK; listado de los dos servicios mediante el plugin; busqueda con resultados; consulta de una traza por el backend de Grafana con estado 200 y siete spans compartidos; logs de Jaeger sin errores de exportacion interna durante la comprobacion.

Jaeger usa almacenamiento en memoria: recrearlo borra sus trazas. Los volumenes nombrados de Prometheus y Grafana conservan sus datos.

## Dashboard de los ocho servicios

URL: http://localhost:3000/d/order-gateway-products

Se carga automaticamente en la carpeta **Order Management**, con titulo **Order Management · Microservicios**. El selector Servicio permite los ocho servicios o una seleccion de ellos; el rango inicial es 30 minutos y se refresca cada 10 segundos. Se conserva el UID y la URL anteriores para no romper marcadores.

El dashboard incluye diez paneles:

- Estado del scrape de Prometheus.
- Peticiones y errores 5xx del rango seleccionado, por servicio.
- Latencia p95 de los ultimos cinco minutos.
- Peticiones por segundo.
- Errores 4xx y 5xx por segundo, separados.
- Latencias p50, p95 y p99.
- Porcentaje de respuestas 4xx y 5xx.
- Memoria JVM heap usada, comprometida y maxima reportada.
- Memoria JVM non-heap usada y comprometida.

Las consultas HTTP excluyen `/actuator` y sus subrutas. Una consulta que recorre varios servicios se registra en cada uno: las series se muestran separadas y no deben sumarse como usuarios o peticiones unicas. Eureka incluye sus llamadas HTTP de registro y descubrimiento; Config Server incluye las consultas de configuracion.

Los errores 4xx representan respuestas de cliente; los 5xx representan respuestas de servidor. Un cero de errores se genera a partir de un contador de peticiones existente, sin inventar datos de un servicio ausente. Los percentiles necesitan trafico reciente; durante inactividad pueden mostrar Sin trafico o huecos. Los contadores con `increase` son estimaciones y pueden extrapolarse. El maximo de heap corresponde a los pools de JVM, no a la memoria total de un contenedor.

Archivos versionados:

- `grafana/dashboards/gateway-products.json`: paneles, consultas y filtro.
- `grafana/provisioning/dashboards/dashboards.yml`: carga automatica en Grafana.
- `compose.yaml`: monta el directorio de dashboards como solo lectura.

El JSON es la fuente de verdad. Las ediciones persistentes se hacen en ese archivo; `allowUiUpdates: false` evita guardar una copia divergente desde la interfaz. Grafana revisa cambios del JSON cada 30 segundos. Para cambiar el proveedor o el montaje, recrear solo Grafana:

```powershell
docker compose --env-file infra/observability/.env -f infra/observability/compose.yaml up -d --no-deps grafana
```

En ausencia de trafico, generar consultas GET de Products desde Gateway. Para comprobar la grafica de errores tambien se puede consultar una ruta Products con UUID invalido; devuelve 4xx sin crear ni modificar datos.

## Validacion de la ampliacion

- Maven verify de los seis servicios modificados: 126 tests, sin fallos.
- Ocho targets UP y metricas JVM/HTTP disponibles.
- Diez paneles y 17 consultas comprobadas para el filtro conjunto y los ocho filtros individuales: 153 consultas con datos.
- Trazas de los ocho servicios consultadas mediante Grafana.
- Traza compartida Gateway -> Products y traza Feign OAuth -> Customer verificadas. Esta ultima se genero con un usuario ficticio inexistente, sin crear cuentas ni pedidos.

Las comprobaciones incluyeron lecturas de rutas con UUID invalido. Generaron 4xx y, en Details Order, un 503 por su fallback existente; esos eventos pueden verse en el rango reciente del dashboard. No se modifico ese comportamiento de negocio. La disponibilidad del scrape no sustituye el endpoint de salud ni una prueba completa de compra/login.
