# AWS: paso 1, instancias, cuotas y permisos en Ohio

Consulta iniciada: 2026-12-22T03:30:21.617782+00:00. Informe: 2026-12-22T03:36:41.016331+00:00.

Resultado: validacion inicial satisfactoria para preparar el laboratorio. No se detecto una necesidad de aumentar las cuotas consultadas ni una denegacion en las acciones de despliegue simuladas. No equivale a una reserva de capacidad ni a una garantia de aprovisionamiento.

## Cuenta y alcance

- Perfil CLI: `default`. Cuenta comprobada terminada en `4466`.
- Region: Ohio, `us-east-2`, habilitada sin opt-in adicional.
- Identidad de trabajo: rol `AccountFullAccessRole`, con `AdministratorAccess` adjunta; sin permissions boundary declarada en el rol y sin politicas inline.
- Plan `FREE`, estado `ACTIVE`, saldo consultado **USD 159.99**.
- La API informa vencimiento del plan el 25 de mayo de 2027. Esa fecha no demuestra por si sola la fecha de caducidad de cada credito.
- Arquitectura elegida: ocho aplicaciones Java en ECS/Fargate, RDS PostgreSQL compartido con dos bases, un nodo ElastiCache Redis y MongoDB nativo en una EC2 privada con EBS. Se mantiene Docker Hub publico y Config Server con repositorio Git.
- No se ha cambiado a Paid Plan ni creado recursos, roles, secretos, redes, instancias o stacks. Tampoco se han cambiado cuotas ni politicas.

## Instancias y motores

| Componente | Candidato validado | Evidencia |
| --- | --- | --- |
| Aplicaciones | Una tarea Fargate Linux x86 por servicio, 0.5 vCPU / 1 GiB | Cuota On-Demand consultada; combinacion inicial valida para Fargate, pendiente medir arranque/memoria |
| MongoDB | EC2 `t3.small`, 2 vCPU / 2 GiB, disco gp3 propuesto de 20 GB | `describe-instance-types`, ofertas en las tres AZ y `RunInstances --dry-run` permitido con AMI Amazon Linux 2023 x86 |
| PostgreSQL | RDS `db.t3.micro`, PostgreSQL 15, Single-AZ, gp3 desde 20 GB | `describe-orderable-db-instance-options` devuelve combinaciones PG15/gp3 en las tres AZ; entre ellas version 15.20 |
| Redis | ElastiCache `cache.t3.micro`, Redis OSS 7.1, un nodo | Catalogo regional Price List consultado hoy, documentacion de tipos soportados, motor por defecto de `describe-cache-engine-versions` y cuota de nodos |

La metadata `FreeTierEligible` de t3.small no significa uso ilimitado sin cargo. Se mantiene la estimacion de consumo del credito. Las configuraciones de una replica/nodo son para una demo y no proporcionan alta disponibilidad.

Zonas observadas: `us-east-2a`, `us-east-2b` y `us-east-2c`, todas `available`. Las ofertas de t3.small y las opciones RDS son catalogos de disponibilidad, no una reserva de hardware. Redis no ofrece aqui una prueba DryRun equivalente: se verificaron catalogo, engine, cuota y autorizacion simulada, sin crear un nodo.

## Cuotas observadas

| Recurso | Necesidad del laboratorio | Uso observado | Limite |
| --- | --- | ---: | ---: |
| Fargate On-Demand, vCPU | 4.0; hasta 8.0 con doble juego de tareas | 0 | 12 |
| EC2 Standard On-Demand, vCPU | 2 para MongoDB | 0 | 16 |
| RDS, instancias | 1 | 0 | 40 |
| ElastiCache, nodos regionales | 1 | 0 | 300 |
| Application Load Balancers | 1 | 0 | 50 |
| VPC regionales | 1 nueva, aislada del laboratorio | 1 | 5 |
| Elastic IP regionales | 1 para NAT | 0 | 5 |
| NAT Gateway por AZ | 1 en una AZ | 0 | 5 |

No hay clusters ECS, instancias EC2, instancias RDS, clusters Redis, ALB ni NAT Gateway en Ohio en las consultas realizadas. Existe una VPC por defecto con tres subnets; no se ha modificado. La infraestructura nueva se preparara como un laboratorio aislado. Las direcciones publicas administradas del ALB no son Elastic IP asignadas de la cuenta y se presupuestan por separado.

## Permisos

IAM `simulate-principal-policy`: **42 acciones principales permitidas**, mas **dos casos de `iam:PassRole` permitidos**; total 44 evaluaciones `allowed`, sin `MissingContextValues`.

Se uso `aws:RequestedRegion=us-east-2`. Los casos PassRole usan ARNs candidatos del laboratorio, uno para el execution role de ECS con `iam:PassedToService=ecs-tasks.amazonaws.com` y otro para la instancia MongoDB con `ec2.amazonaws.com`. Esos roles aun no existen; la simulacion no los crea ni valida sus futuras trust policies.

| Area | Acciones representativas permitidas en simulacion |
| --- | --- |
| ECS | CreateCluster, RegisterTaskDefinition, CreateService, UpdateService, DeleteService, DeleteCluster |
| Red y EC2 | RunInstances, CreateVpc, CreateSubnet, CreateSecurityGroup, AllocateAddress, CreateNatGateway, rutas e Internet Gateway |
| Datos | CreateDBInstance, CreateDBSubnetGroup, CreateReplicationGroup, CreateCacheSubnetGroup y eliminacion de los recursos de datos |
| Entrada | CreateLoadBalancer, CreateTargetGroup, CreateListener, DeleteLoadBalancer |
| Infraestructura | CloudFormation CreateStack, UpdateStack y DeleteStack |
| Roles | CreateRole, PutRolePolicy, AttachRolePolicy, CreateInstanceProfile, AddRoleToInstanceProfile, CreateServiceLinkedRole |
| Configuracion y logs | SSM PutParameter, Secrets Manager CreateSecret, Logs CreateLogGroup / PutRetentionPolicy |
| HTTPS | ACM RequestCertificate |

Comprobaciones adicionales contra EC2, todas con `--dry-run`:

| Comprobacion | Respuesta | Interpretacion |
| --- | --- | --- |
| CreateVpc | DryRunOperation | Permiso comprobado; ninguna VPC creada |
| CreateSecurityGroup en VPC existente | DryRunOperation | Permiso comprobado; ningun grupo creado |
| AllocateAddress | DryRunOperation | Permiso comprobado; ninguna IP asignada |
| RunInstances, t3.small privada, AMI AL2023, IMDSv2 obligatorio | DryRunOperation | Permiso comprobado para esa solicitud; ninguna instancia creada |

AWS CLI devuelve codigo de salida 254 para DryRunOperation; en este caso indica que la solicitud pasaria la comprobacion de autorizacion. No se interpreta como un fallo de permisos.

Los servicios ECS, RDS, ELB y ElastiCache aun no tienen sus respectivos service-linked roles en el inventario consultado. Se deberan crear automaticamente o declararse cuando corresponda en el primer aprovisionamiento; CreateServiceLinkedRole esta incluido en la simulacion permitida. El execution role de ECS y el instance profile de MongoDB se definiran con permisos propios limitados a su funcion. El rol administrativo actual corresponde a la sesion de trabajo.

## Limites de la validacion y pendientes antes de probar

- El simulador devuelve `AllowedByOrganizations: true` en las evaluaciones. Consultar directamente las SCP mediante Organizations `ListPoliciesForTarget` fue denegado. No se inspeccionaron todas las politicas heredadas ni las restricciones de sesion; no se intentaron modificar controles administrados de AWS.
- Las simulaciones no garantizan que una solicitud futura con otros parametros y recursos pase todos los controles. Se volvera a validar la plantilla concreta y las politicas/trust policies que se generen antes de aprovisionar.
- No existe una prueba de asignacion de capacidad sin creacion para todos los recursos. RDS, Redis y Fargate pueden devolver restricciones adicionales durante el aprovisionamiento real.
- No hay certificados ACM `ISSUED` en Ohio en la consulta realizada. Antes de probar OAuth por HTTPS con ALB se necesita definir el dominio y validar su certificado, o elegir otra entrada HTTPS y volver a revisar su coste. No se ha comprado un dominio ni solicitado un certificado.
- Amazon DocumentDB queda fuera de esta arquitectura porque la oferta actual lo lista en Paid Plan. MongoDB nativo se alojara en EC2; su configuracion, seguridad, persistencia y backups pertenecen a los siguientes pasos.
- El cierre del laboratorio debe contemplar datos, snapshots, secretos, logs y red. Detener tareas o instancias no elimina todos los costes; cualquier borrado se limitara a los recursos de la demo y se confirmara su alcance.

## Evidencia y fuentes

Respuestas completas locales: `msvc-products/target/aws-step1-checks.json`, dentro de artefactos ignorados por Git. No contienen contrasenas, claves de acceso ni cadenas de conexion. Los scripts locales de comprobacion solo ejecutaron consultas, simulaciones y operaciones EC2 con DryRun.

Tras las comprobaciones se repitieron los inventarios de instancias, Elastic IP, VPC y el grupo de seguridad de preflight: ninguna instancia/IP/grupo nuevo y la misma VPC por defecto.

- [Cuotas ECS y Fargate](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/service-quotas.html).
- [Limitaciones y alcance del simulador IAM](https://docs.aws.amazon.com/IAM/latest/UserGuide/access_policies_testing-policies.html).
- [RunInstances y DryRun](https://docs.aws.amazon.com/AWSEC2/latest/APIReference/API_RunInstances.html).
- [Tipos de nodos ElastiCache soportados](https://docs.aws.amazon.com/AmazonElastiCache/latest/dg/CacheNodes.SupportedTypes.html).
- [Service-linked roles de ECS](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/using-service-linked-roles.html).
- [Servicios admitidos por plan](https://docs.aws.amazon.com/accounts/latest/reference/supported-services-sign-up-new.html).
- [Controles administrados de la nueva experiencia AWS](https://docs.aws.amazon.com/accounts/latest/reference/scps-and-rcps-for-projects.html).
