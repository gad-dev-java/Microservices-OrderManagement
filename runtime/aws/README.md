# Variables para el laboratorio AWS

Estas plantillas documentan los valores de cada task ECS. ECS no lee estos .env
automaticamente: el paso de infraestructura asignara environment y referencias
secrets de SSM SecureString o Secrets Manager.

No sustituir contrasenas ni claves privadas en archivos versionados. Si se guardan
valores localmente, usar nombres terminados en `.env` en esta carpeta; estan
ignorados por Git. No reutilizar las claves de las pruebas para desplegar.

Config Server usa `SPRING_PROFILES_ACTIVE=git,aws`; el resto usa `aws`. Los nombres
`.ordermanagement.internal` son la propuesta de DNS privado que se creara en el
paso 3. Los dominios `.invalid` se deben sustituir por los dominios HTTPS reales.

El callback y el issuer deben coincidir en OAuth y gateway. El client secret tambien
debe coincidir. El AUTH token Redis se entrega a los cinco servicios que usan cache,
y cada servicio de datos recibe exclusivamente sus credenciales.

Ver [como, donde y por que se configura cada valor](../../docs/AWS-STEP-2.md).
