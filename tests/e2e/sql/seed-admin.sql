\set ON_ERROR_STOP on
\getenv admin_email E2E_ADMIN_EMAIL
\getenv admin_password E2E_ADMIN_PASSWORD
CREATE EXTENSION IF NOT EXISTS pgcrypto;
INSERT INTO customers (name, last_name, password, email, phone)
VALUES ('Administrador', 'Pruebas', crypt(:'admin_password', gen_salt('bf')), :'admin_email', '912345678');
INSERT INTO customers_roles (id_customer, id_role)
SELECT c.id_customer, r.id_role FROM customers c CROSS JOIN roles r
WHERE c.email = :'admin_email' AND r.name = 'ROLE_ADMIN';
DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM customers_roles cr JOIN roles r USING (id_role)
        JOIN customers c USING (id_customer) WHERE c.email = 'e2e-admin@example.invalid' AND r.name = 'ROLE_ADMIN') THEN
        RAISE EXCEPTION 'E2E administrator fixture was not initialized';
    END IF;
END $$;
