# Laboratorio temporal: ECS y Fargate en AWS

Decision del usuario: desplegar el proyecto completo en AWS durante unas horas,
comprobar su funcionamiento y cerrar el laboratorio. No mantener servicios
administrados permanentemente entre pruebas.

Region: Ohio (`us-east-2`). Cuenta seleccionada: terminada en `4466`, plan Free.

## Arquitectura elegida

- Ocho servicios Java en ECS/Fargate: config-server, eureka-server, customer,
  products, orders, details-order, oauth y gateway.
- Una tarea Linux x86 por servicio, inicialmente 0.5 vCPU y 1 GiB; validar memoria
  y arranque antes de considerar definitivo ese dimensionamiento.
- Un RDS PostgreSQL db.t3.micro Single-AZ, gp3 de 20 GB, con bases y usuarios
  separados para customer y products.
- Un nodo ElastiCache Redis cache.t3.micro, compartido con prefijos por servicio,
  autenticacion y TLS.
- MongoDB nativo en una EC2 privada t3.small con disco persistente EBS gp3 propuesto
  de 20 GB; bases separadas para orders y details-order. Amazon DocumentDB no se
  incluye, para conservar el plan Free.
- Docker Hub publico y las etiquetas SHA existentes; Config Server conserva el
  repositorio Git remoto y Eureka sigue proporcionando discovery.
- ALB publico y tareas/datos internos. Presupuesto inicial con un NAT Gateway;
  dominio y certificado HTTPS pendientes de definir. No se ha comprado un dominio.
- DNS privado propuesto mediante Cloud Map para Config Server y Eureka; se validaran
  permisos, recursos y coste al preparar la infraestructura del paso 3.
- CloudFormation para infraestructura reproducible; secretos externos al repositorio,
  logs en CloudWatch y despliegue manual de GitHub Actions con OIDC en una etapa posterior.

## Estado de los pasos

1. **Validacion inicial realizada:** instancias, cuotas y permisos en Ohio. Resultado
   y limitaciones en [AWS-STEP-1.md](AWS-STEP-1.md). No se crearon recursos ni se
   modificaron roles, politicas, cuotas o el plan de la cuenta.
2. **Adaptacion local realizada:** perfil AWS, Redis con TLS/autenticacion y prefijos,
   Eureka con IP privada, issuer/callback OAuth configurables y certificados RDS.
   Maven verify pasa en los ocho proyectos: 208 pruebas. Cambios, variables y limites
   en [AWS-STEP-2.md](AWS-STEP-2.md). Pendiente publicar los cambios de ambos
   repositorios antes de que el Config Server remoto pueda consumirlos.
3. Pendiente: preparar CloudFormation, roles limitados a su funcion y configuracion
   de secretos/red/HTTPS. Validar la plantilla y las politicas generadas antes de crear recursos.
4. Pendiente: publicar las imagenes y aprovisionar por dependencias, con comprobaciones
   de salud y un dimensionamiento acotado para la demo.
5. Pendiente: probar autenticacion, operaciones de negocio, comunicacion, persistencia
   y cache; guardar resultados y consumo observado.
6. Pendiente: conservar los datos elegidos y confirmar la eliminacion de los recursos
   de la demo. Verificar que no quedan recursos facturables involuntarios.

## Presupuesto

El objetivo orientativo comunicado es reservar alrededor de USD 5 para una primera
sesion de 2-4 horas con poco trafico. No es un tope automatico ni una garantia: el
tiempo incluye configuracion, arranque y resolucion de errores desde que cada
recurso factura. Compra de dominio y cambios en la entrada HTTPS quedan fuera de
esa estimacion hasta definirlos.

La [comparacion de costes](AWS-COST-COMPARISON.md) conserva escenarios mensuales
anteriores; no representan la decision de dejar recursos encendidos todo el mes.

Crear recursos, preparar la aplicacion y ejecutar la limpieza son etapas distintas.
Se completaron la validacion inicial del paso 1 y la adaptacion local del paso 2.
Las pruebas de conexion a servicios AWS y del flujo completo siguen pendientes.
