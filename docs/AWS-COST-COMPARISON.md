# Cotizacion AWS del proyecto completo

Consulta: 22 de diciembre de 2026. Region: Ohio (`us-east-2`). USD, sin impuestos. Tarifas publicas On-Demand recuperadas con AWS Price List API; mes de referencia de 730 horas. No se aplican descuentos de reservas, Spot, promociones ni pruebas gratuitas.

Cuenta revisada, terminada en 4466: plan FREE activo, saldo USD 159,99. La API indica vencimiento del plan el 25 de mayo de 2027; esa fecha no demuestra por si sola la caducidad de cada credito. Los tiempos calculados abajo expresan capacidad de consumo, sujetos a elegibilidad y vigencia del saldo y del plan.

## Alcance comun

Se incluyen los ocho servicios: config-server, eureka-server, customer, products, orders, details-order, oauth y gateway. PostgreSQL compartido como servidor, con bases y usuarios separados para customer y products. MongoDB compartido como servidor, con bases separadas para orders y details-order. Una cache Redis compartida con prefijos por servicio. Se mantienen Docker Hub publico y GitHub Actions; no se incluye ECR.

Es un dimensionamiento inicial para una demo con pocos usuarios, una replica de cada servicio y sin alta disponibilidad. Debe validarse con mediciones de memoria, arranque y carga. No se ha desplegado ningun recurso ni cambiado el plan de la cuenta.

## Comparacion

| Escenario | USD/mes estimados | Duracion teorica de USD 159,99 |
|---|---:|---:|
| EC2 continua | 85.67 | 1.87 meses |
| EC2 120 h/mes | 27.26 | 5.87 meses |
| EC2 60 h/mes | 21.52 | 7.44 meses |
| Fargate + administrados continuo | 302.67 | 0.53 meses |
| Fargate 120 h/mes + administrados continuos | 177.32 | 0.90 meses |
| Fargate + RDS + Redis + MongoDB EC2 continuo | 261.81 | 0.61 meses |
| Fargate 120 h/mes + RDS + Redis + MongoDB EC2 continuos | 136.47 | 1.17 meses |

La reserva de USD 5 incluida en cada escenario es un margen de planificacion para almacenamiento de logs, pequenos backups adicionales y trafico no modelado. No es una tarifa de AWS ni un limite de gasto. Un uso mayor puede superarla. Se presupuesta la ingestion de logs a tarifa bruta aunque hubiera franquicias aplicables.

## Opcion 1: una EC2 y Docker Compose

EC2 m7i-flex.large Linux x86, 2 vCPU y 8 GiB, con los ocho servicios y PostgreSQL, MongoDB y Redis en contenedores. Disco persistente gp3 de 64 GB, una IP publica estatica y proxy HTTPS en la propia maquina. Sin ALB ni NAT Gateway. Limitar heaps de las JVM y caches de las bases para evitar agotar la RAM; 8 GiB es un punto de partida, no una garantia de capacidad.

| Componente | Continuo, USD/mes |
|---|---:|
| EC2 m7i-flex.large (2 vCPU / 8 GiB) | 69.90 |
| EBS gp3 64 GB | 5.12 |
| Una IPv4 reservada todo el mes | 3.65 |
| Snapshots: 20 GB incrementales retenidos | 1.00 |
| CloudWatch Logs: 2 GB ingeridos | 1.00 |
| Reserva orientativa para otros consumos | 5.00 |
| **Total** | **85.67** |

Para demos de 60 o 120 horas al mes se detiene completamente la instancia EC2 fuera del horario. Detener solo los contenedores no evita el cobro de EC2. Disco, snapshots y la IP reservada siguen cobrandose y ya estan incluidos todo el mes. Al detener la maquina el proyecto queda inaccesible.

Mantener los puertos de las bases dentro de la red de Docker; publicar HTTPS para gateway y restringir la administracion. Los backups consistentes y las restauraciones de PostgreSQL/MongoDB deben probarse. Un snapshot de disco sin coordinacion con las bases no reemplaza esa prueba. Esta opcion concentra los fallos y la administracion en una maquina.

## Opcion 2: ECS/Fargate y servicios administrados

Ocho tareas Linux x86 de 0,5 vCPU y 1 GiB cada una, RDS PostgreSQL db.t3.micro Single-AZ con 20 GB gp3, un nodo Redis cache.t3.micro y una instancia DocumentDB db.t3.medium. Una replica por servicio, sin redundancia de bases. Las tareas privadas se presupuestan en una AZ con un NAT Gateway; ALB publico en dos AZ, exponiendo solo gateway. No se presupuestan endpoints privados adicionales.

Se supone una media de 1 LCU mientras hay tareas, 10 GB mensuales procesados por NAT, 10 GB de datos DocumentDB y un millon de operaciones I/O. Son hipotesis de uso, no minimos obligatorios. Se incluyen como minimo dos IPv4 del ALB y una del NAT; escalar el balanceador puede requerir mas direcciones. Se deben evitar recorridos entre AZ o cotizarlos segun el trafico real.

| Componente | Continuo, USD/mes |
|---|---:|
| Fargate: 8 tareas x 0,5 vCPU y 1 GiB | 144.16 |
| RDS PostgreSQL db.t3.micro | 13.14 |
| RDS gp3 20 GB | 2.30 |
| ElastiCache Redis cache.t3.micro | 12.41 |
| ALB, una unidad | 16.42 |
| ALB, media de 1 LCU mientras hay tareas | 5.84 |
| NAT Gateway, una unidad | 32.85 |
| NAT, 10 GB procesados | 0.45 |
| IPv4: dos para ALB y una para NAT | 10.95 |
| CloudWatch Logs: 2 GB ingeridos | 1.00 |
| Reserva orientativa para otros consumos | 5.00 |
| DocumentDB db.t3.medium, una instancia | 56.94 |
| DocumentDB almacenamiento: 10 GB estimados | 1.00 |
| DocumentDB: un millon de I/O | 0.20 |
| **Total** | **302.67** |

**Restriccion del plan:** AWS lista DocumentDB entre los servicios del Paid Plan. Esta variante completa queda condicionada al acceso correspondiente y a validar la compatibilidad de consultas y drivers: DocumentDB es compatible con APIs de MongoDB, pero no es el mismo motor. No se ha cambiado el plan. Se ha excluido la posible prueba de 30 dias de DocumentDB para no depender de una promocion cuya elegibilidad individual no esta verificada.

Variante para conservar MongoDB nativo y evitar esa dependencia de DocumentDB: una EC2 privada t3.small con 2 GiB, disco gp3 de 20 GB y 10 GB estimados de snapshots, encendida todo el mes, en lugar de DocumentDB. Conserva Fargate, RDS y ElastiCache. La tabla de comparacion muestra su precio. MongoDB requiere administracion y backups propios; el resto de servicios tambien queda sujeto a las restricciones concretas de aprovisionamiento de la cuenta FREE.

Reducir Fargate a 120 horas solo reduce las tareas y su consumo LCU. En ese escenario RDS, Redis, DocumentDB o EC2 de MongoDB, NAT, ALB e IP siguen todo el mes. NAT no es obligatorio para todo diseno ECS: se puede estudiar una variante con tareas publicas y security groups restrictivos, o endpoints privados, y volver a cotizarla. No se presenta este presupuesto como el minimo posible de ECS.

## Recomendacion

Con este saldo y el objetivo de portfolio, empezar por EC2 + Compose, con apagado fuera de las demos. Permite desplegar todo el proyecto, conservar MongoDB nativo y mostrar CI/CD, contenedores, HTTPS, gestion de secretos, logs y backups. El despliegue continuo consume el credito mucho mas rapido. Despues conviene un laboratorio breve con ECS/Fargate y RDS para aprender servicios administrados y documentarlo en el CV; destruir la infraestructura del laboratorio al terminar para evitar costes fijos.

No se incluyen compra de dominio, Route 53, WAF, secretos en Secrets Manager, endpoints privados, replicacion/HA, soporte de pago, exceso de backups, CPUs de rafaga excedidas en instancias T3 ni soporte extendido de motores antiguos. Elegir versiones con soporte vigente. El trafico real, las descargas de imagenes, la distribucion entre AZ y los limites del plan pueden cambiar el resultado. La cuota consultada de Fargate On-Demand es 12 vCPU; las tareas propuestas requieren 4.0 vCPU, sin contar replicas temporales durante despliegues.

## Tarifas y trazabilidad

Fuente: `aws pricing get-products --region us-east-1`, filtrando por la region de consumo Ohio. El endpoint de catalogo en us-east-1 no significa desplegar recursos en esa region. Se seleccionan los terminos On-Demand y los SKU estandar, evitando variantes Outposts, Multi-AZ, Windows, ARM y soporte extendido.

| Concepto | USD por unidad | Unidad API | SKU |
|---|---:|---|---|
| EC2 m7i-flex.large | 0.0957600000 | Hrs | `NF94DUQA29AU4W9G` |
| EBS gp3 | 0.0800000000 | GB-Mo | `M6UGCCQ3CDJQAA37` |
| IPv4 publica | 0.0050000000 | Hrs | `8HFJK44D9234XNWA` |
| Snapshot EBS estandar | 0.0500000000 | GB-Mo | `EZ8T7N34G3H5Y4ER` |
| Fargate vCPU Linux x86 | 0.0404800000 | hours | `UGSJ89BUWB7SMJ6A` |
| Fargate GB RAM Linux x86 | 0.0044450000 | hours | `HH5EE3ZFWSFKGKWM` |
| RDS PostgreSQL db.t3.micro | 0.0180000000 | Hrs | `FGFQT92QQRRPUS26` |
| RDS gp3 | 0.1150000000 | GB-Mo | `JQQGK6D789TWJF8B` |
| Redis cache.t3.micro | 0.0170000000 | Hrs | `P2F8QVX9WY4V5A9U` |
| DocumentDB db.t3.medium estandar | 0.0780000000 | Hrs | `NTXDZECD6SMC57ND` |
| DocumentDB almacenamiento estandar | 0.1000000000 | GB-Mo | `PYXEUK4AWJD6VF62` |
| DocumentDB I/O | 0.0000002000 | IOs | `9PEFXEHNGAKGE7AX` |
| ALB hora | 0.0225000000 | Hrs | `HCVPZW9WEWSJKJWJ` |
| ALB LCU | 0.0080000000 | LCU-Hrs | `S3YDM2U7G69S4W5C` |
| NAT Gateway hora | 0.0450000000 | Hrs | `SRB9S9CM9RDPW97X` |
| NAT Gateway GB | 0.0450000000 | GB | `G4MQY9GDKJ9HD52T` |
| CloudWatch Logs ingestion estandar | 0.5000000000 | GB | `5T6Z6V26DSR7SZ49` |
| EC2 MongoDB t3.small | 0.0208000000 | Hrs | `BQPEB7HYTVEZPKJW` |

Formulas: EC2 = tarifa/hora x horas encendida; discos = tarifa GB-mes x GB; Fargate = 8 x horas x (0,5 x tarifa vCPU-h + 1 x tarifa GB-h); IP = cantidad x 730 x tarifa/h; duracion teorica del saldo = 159,991386 / total mensual. Las sumas usan Decimal, antes de redondear para mostrar; sumar importes individuales redondeados puede introducir diferencias de un centavo.

Fuentes oficiales: [EC2](https://aws.amazon.com/ec2/pricing/on-demand/), [EBS](https://aws.amazon.com/ebs/pricing/), [Fargate](https://aws.amazon.com/fargate/pricing/), [RDS PostgreSQL](https://aws.amazon.com/rds/postgresql/pricing/), [ElastiCache](https://aws.amazon.com/elasticache/pricing/), [DocumentDB](https://aws.amazon.com/documentdb/pricing/), [ALB](https://aws.amazon.com/elasticloadbalancing/pricing/), [VPC, NAT e IPv4](https://aws.amazon.com/vpc/pricing/), [CloudWatch](https://aws.amazon.com/cloudwatch/pricing/), [servicios por plan](https://docs.aws.amazon.com/accounts/latest/reference/supported-services-sign-up-new.html), [ofertas de bases de datos](https://aws.amazon.com/free/database/).
