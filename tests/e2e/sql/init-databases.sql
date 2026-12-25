\set ON_ERROR_STOP on
\getenv app_password E2E_DB_PASSWORD
CREATE ROLE customer_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'app_password';
CREATE ROLE products_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'app_password';
CREATE ROLE orders_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'app_password';
CREATE ROLE details_order_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'app_password';
CREATE DATABASE "msvc-customers" OWNER customer_app;
CREATE DATABASE "msvc-products" OWNER products_app;
CREATE DATABASE "msvc-orders" OWNER orders_app;
CREATE DATABASE "msvc-details-order" OWNER details_order_app;
