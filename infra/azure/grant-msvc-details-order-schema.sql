-- Run as the database administrator in a DataGrip console connected to
-- msvc-details-order on db-order-management.postgres.database.azure.com.
-- Each database has its own public schema; grants in postgres do not apply here.
BEGIN;

DO $$
BEGIN
    IF current_database() <> 'msvc-details-order' THEN
        RAISE EXCEPTION 'Wrong database: %. Connect this console to msvc-details-order.', current_database();
    END IF;
END;
$$;

GRANT CONNECT ON DATABASE "msvc-details-order" TO details_order_app;
GRANT USAGE, CREATE ON SCHEMA public TO details_order_app;

DO $$
BEGIN
    IF NOT has_database_privilege('details_order_app', current_database(), 'CONNECT')
       OR NOT has_schema_privilege('details_order_app', 'public', 'USAGE')
       OR NOT has_schema_privilege('details_order_app', 'public', 'CREATE') THEN
        RAISE EXCEPTION 'Permisos no aplicados. Ejecuta el archivo completo como administrador, no como usuario de la aplicacion.';
    END IF;
END;
$$;

COMMIT;

SELECT current_database() AS database_name,
       has_database_privilege('details_order_app', current_database(), 'CONNECT') AS can_connect,
       has_schema_privilege('details_order_app', 'public', 'USAGE') AS can_use_schema,
       has_schema_privilege('details_order_app', 'public', 'CREATE') AS can_create_tables;
