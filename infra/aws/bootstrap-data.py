"""Run as root on the new private lab EC2 through Initialize-LabData.ps1/SSM.

No AWS SDK or embedded credentials: fetch only the named secrets with the instance role.
Credentials stay out of command arguments and SSM output. This is not a rotation tool.
"""
import base64
import json
import os
from pathlib import Path
import subprocess
import socket
import ssl
import sys
import time
import urllib.request


def run(args, *, env=None, stdin=None):
    result = subprocess.run(args, input=stdin, env=env, text=True, capture_output=True)
    if result.returncode:
        # Do not forward SQL, Docker environment, or other potentially sensitive diagnostics.
        raise RuntimeError(f"{args[0]} failed (exit {result.returncode}); inspect the private host without printing credentials")
    return result.stdout.strip()


def secret(arn):
    result = run(['aws', 'secretsmanager', 'get-secret-value', '--secret-id', arn,
                  '--region', 'us-east-2', '--output', 'json', '--no-cli-pager'])
    return json.loads(json.loads(result)['SecretString'])


def literal(value):
    return "'" + value.replace("'", "''") + "'"


def identifier(value):
    return '"' + value.replace('"', '""') + '"'


def main():
    cfg = json.loads(base64.b64decode(sys.argv[1]))
    if not Path('/opt/ordermanagement/host-ready').exists():
        raise RuntimeError('Host initialization has not completed; inspect cloud-init, then retry.')
    cert = Path('/opt/ordermanagement/us-east-2-bundle.pem')
    urllib.request.urlretrieve('https://truststore.pki.rds.amazonaws.com/us-east-2/us-east-2-bundle.pem', cert)
    admin = secret(cfg['RdsAdminSecretArn'])
    pg_env = dict(os.environ, PGHOST=cfg['PostgresHost'], PGPORT='5432', PGDATABASE='postgres',
                  PGUSER=admin['username'], PGPASSWORD=admin['password'], PGSSLMODE='verify-full',
                  PGSSLROOTCERT=str(cert), PGCONNECT_TIMEOUT='15')

    def sql(text):
        return run(['psql', '-X', '-qAt', '-v', 'ON_ERROR_STOP=1'], env=pg_env, stdin=text)

    for db, key in [('msvc-customers', 'CustomerDbSecretArn'), ('msvc-products', 'ProductsDbSecretArn')]:
        app = secret(cfg[key])
        user = app['username']
        if sql('SELECT 1 FROM pg_roles WHERE rolname=' + literal(user) + ';') != '1':
            sql('CREATE ROLE ' + identifier(user) + ' LOGIN PASSWORD ' + literal(app['password']) + ';')
        else:
            sql('ALTER ROLE ' + identifier(user) + ' PASSWORD ' + literal(app['password']) + ';')
        sql('GRANT ' + identifier(user) + ' TO ' + identifier(admin['username']) + ';')
        if sql('SELECT 1 FROM pg_database WHERE datname=' + literal(db) + ';') != '1':
            sql('CREATE DATABASE ' + identifier(db) + ' OWNER ' + identifier(user) + ';')
        sql('REVOKE ALL ON DATABASE ' + identifier(db) + ' FROM PUBLIC;')
        sql('GRANT CONNECT, TEMPORARY ON DATABASE ' + identifier(db) + ' TO ' + identifier(user) + ';')
        # Verify each app identity against its own database over verify-full TLS.
        app_env = dict(pg_env, PGDATABASE=db, PGUSER=user, PGPASSWORD=app['password'])
        run(['psql', '-X', '-qAt', '-v', 'ON_ERROR_STOP=1'], env=app_env, stdin='SELECT 1;')

    root = secret(cfg['MongoAdminSecretArn'])
    orders = secret(cfg['OrdersMongoSecretArn'])
    details = secret(cfg['DetailsMongoSecretArn'])
    env_file = Path('/opt/ordermanagement/mongo.env')
    flags = os.O_WRONLY | os.O_CREAT | os.O_TRUNC
    with os.fdopen(os.open(env_file, flags, 0o600), 'w') as handle:
        os.chmod(env_file, 0o600)
        for key, value in {
            'MONGO_INITDB_ROOT_USERNAME': root['username'], 'MONGO_INITDB_ROOT_PASSWORD': root['password'],
            'ORDERS_USER': orders['username'], 'ORDERS_PASSWORD': orders['password'],
            'DETAILS_USER': details['username'], 'DETAILS_PASSWORD': details['password']
        }.items():
            if '\n' in value or '\r' in value:
                raise RuntimeError('Unexpected newline in generated credential')
            handle.write(key + '=' + value + '\n')
    inspect = subprocess.run(['docker', 'container', 'inspect', 'om-lab-mongo'], capture_output=True)
    if inspect.returncode:
        run(['docker', 'run', '-d', '--name', 'om-lab-mongo', '--restart', 'unless-stopped',
             '--env-file', str(env_file), '-p', cfg['MongoHost'] + ':27017:27017',
             '-v', '/var/lib/ordermanagement-mongo:/data/db', 'mongo:8.0',
             'mongod', '--bind_ip_all', '--auth', '--wiredTigerCacheSizeGB', '0.25'])
    else:
        run(['docker', 'start', 'om-lab-mongo'])
    # Credentials are read inside mongosh from the container environment, never put in argv.
    auth = '''const a=db.getSiblingDB('admin');
if (!a.auth(process.env.MONGO_INITDB_ROOT_USERNAME,process.env.MONGO_INITDB_ROOT_PASSWORD)) quit(2);
'''
    ping = auth + "if(a.runCommand({ping:1}).ok!==1) quit(3);"
    for _ in range(90):
        attempt = subprocess.run(['docker', 'exec', 'om-lab-mongo', 'mongosh', '--quiet', '--eval', ping], capture_output=True)
        if attempt.returncode == 0:
            break
        time.sleep(2)
    else:
        raise RuntimeError('MongoDB startup timed out')
    # Official entrypoint briefly starts a local temporary mongod. Wait for the final PID 1 server.
    for _ in range(60):
        pid = run(['docker', 'exec', 'om-lab-mongo', 'cat', '/proc/1/comm'])
        if pid == 'mongod':
            break
        time.sleep(2)
    else:
        raise RuntimeError('MongoDB entrypoint did not finish')
    init = auth + '''
for (const [name,u,p] of [['msvc-orders',process.env.ORDERS_USER,process.env.ORDERS_PASSWORD],
                         ['msvc-details-order',process.env.DETAILS_USER,process.env.DETAILS_PASSWORD]]) {
  const target=db.getSiblingDB(name);
  if (!target.getUser(u)) target.createUser({user:u,pwd:p,roles:[{role:'readWrite',db:name}]});
}
'''
    run(['docker', 'exec', 'om-lab-mongo', 'mongosh', '--quiet', '--eval', init])
    for db, user_var, password_var in [('msvc-orders', 'ORDERS_USER', 'ORDERS_PASSWORD'),
                                      ('msvc-details-order', 'DETAILS_USER', 'DETAILS_PASSWORD')]:
        verify = f'''const d=db.getSiblingDB({json.dumps(db)});
if (!d.auth(process.env.{user_var},process.env.{password_var})) quit(4);
d.__lab_probe.insertOne({{ready:true}}); d.__lab_probe.drop();'''
        run(['docker', 'exec', 'om-lab-mongo', 'mongosh', '--quiet', '--eval', verify])
    # Verify Redis AUTH over hostname-verified TLS, with Python stdlib (no client install).
    redis_password = secret(cfg['RedisSecretArn'])['auth_token']
    with socket.create_connection((cfg['RedisHost'], 6379), timeout=10) as tcp:
        with ssl.create_default_context().wrap_socket(tcp, server_hostname=cfg['RedisHost']) as tls:
            with tls.makefile('rb') as reader:
                password = redis_password.encode('utf-8')
                tls.sendall(b'*2\r\n$4\r\nAUTH\r\n$' + str(len(password)).encode() + b'\r\n' + password + b'\r\n')
                if reader.readline() != b'+OK\r\n':
                    raise RuntimeError('Redis AUTH failed')
                tls.sendall(b'*1\r\n$4\r\nPING\r\n')
                if reader.readline() != b'+PONG\r\n':
                    raise RuntimeError('Redis TLS PING failed')
    # Get MongoDB readiness without returning credentials.
    run(['docker', 'exec', 'om-lab-mongo', 'mongosh', '--quiet', '--eval', ping])
    Path('/opt/ordermanagement/data-ready').touch()
    print('DATA_READY: PostgreSQL app logins verified with TLS; MongoDB app users verified in their own databases.')
    print('REDIS_READY: TLS certificate/hostname verified, AUTH and PING succeeded.')
    print('Schemas/tables will be created by Flyway when customer and products start in step 4.')


if __name__ == '__main__':
    try:
        main()
    except Exception as exc:
        # The message never includes CLI stdout/stderr or secret values.
        print('Lab data initialization failed: ' + str(exc), file=sys.stderr)
        sys.exit(1)
