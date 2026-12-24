-- Run as the database administrator in a DataGrip console connected to
-- msvc-customers on db-order-management.postgres.database.azure.com.
-- Each database has its own public schema; grants in postgres do not apply here.
BEGIN;

DO $$
BEGIN
    IF current_database() <> 'msvc-customers' THEN
        RAISE EXCEPTION 'Wrong database: %. Connect this console to msvc-customers.', current_database();
    END IF;
END;
$$;

GRANT CONNECT ON DATABASE "msvc-customers" TO customer_app;
GRANT USAGE, CREATE ON SCHEMA public TO customer_app;

DO $$
BEGIN
    IF NOT has_database_privilege('customer_app', current_database(), 'CONNECT')
       OR NOT has_schema_privilege('customer_app', 'public', 'USAGE')
       OR NOT has_schema_privilege('customer_app', 'public', 'CREATE') THEN
        RAISE EXCEPTION 'Permisos no aplicados. Ejecuta el archivo completo como administrador, no como usuario de la aplicacion.';
    END IF;
END;
$$;

COMMIT;

SELECT current_database() AS database_name,
       has_database_privilege('customer_app', current_database(), 'CONNECT') AS can_connect,
       has_schema_privilege('customer_app', 'public', 'USAGE') AS can_use_schema,
       has_schema_privilege('customer_app', 'public', 'CREATE') AS can_create_tables;
