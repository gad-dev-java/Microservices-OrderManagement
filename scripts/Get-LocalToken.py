"""Obtain a local OAuth access token using the same real Authorization Code/PKCE flow as the E2E."""
import argparse
import getpass
import importlib.util
import os
from pathlib import Path
import sys
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[1]


def local_url(value):
    parsed = urlsplit(value)
    if parsed.scheme not in ("http", "https") or parsed.hostname not in ("localhost", "127.0.0.1", "::1"):
        raise argparse.ArgumentTypeError("This helper only accepts local loopback URLs")
    if parsed.username or parsed.password:
        raise argparse.ArgumentTypeError("Do not include credentials in URLs")
    return value.rstrip("/")


def oauth_settings():
    source = ROOT / "runtime/oauth.env"
    settings = {}
    for line in source.read_text(encoding="utf-8-sig").splitlines():
        if "=" not in line or line.lstrip().startswith("#"):
            continue
        name, value = line.split("=", 1)
        if name.strip() not in ("OAUTH_CLIENT_SECRET", "CLIENT_REDIRECT_URI", "SERVER_HOSTNAME"):
            continue
        value = value.strip()
        if len(value) >= 2 and value[0] == value[-1] and value[0] in ("'", '"'):
            value = value[1:-1]
        settings[name.strip()] = value
    secret = settings.get("OAUTH_CLIENT_SECRET", "")
    if not secret or secret.startswith("REPLACE_"):
        raise ValueError("Complete OAUTH_CLIENT_SECRET in runtime/oauth.env")
    return settings


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--email", required=True, help="Email of a customer already registered locally")
    parser.add_argument("--oauth-url", type=local_url, default="http://localhost:9100")
    parser.add_argument("--gateway-url", type=local_url, default="http://localhost:8080")
    parser.add_argument("--redirect-uri", type=local_url, help="Override if the registered client uses another local redirect")
    args = parser.parse_args()
    try:
        settings = oauth_settings()
        hostname = settings.get("SERVER_HOSTNAME", "127.0.0.1")
        redirect = local_url(args.redirect_uri or settings.get("CLIENT_REDIRECT_URI") or
                             f"http://{hostname}:8080/login/oauth2/code/client-gateway-app")
        os.environ["OAUTH_CLIENT_SECRET"] = settings["OAUTH_CLIENT_SECRET"]
        source = ROOT / "tests/e2e/journey.py"
        spec = importlib.util.spec_from_file_location("order_management_oauth", source)
        journey = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(journey)
        journey.GATEWAY = args.gateway_url
        journey.OAUTH = args.oauth_url
        journey.REDIRECT = redirect
        password = getpass.getpass("Contrasena del cliente local: ")
        journey.SENSITIVE.add(password)
        token, _claims = journey.oauth_token(args.email, password)
        # Only the requested token goes to stdout, so PowerShell can capture it in a variable.
        print(token)
        return 0
    except Exception:
        print("No se pudo obtener el token. Comprueba usuario/contrasena, disponibilidad de OAuth y "
              "CLIENT_REDIRECT_URI. Este debe coincidir con el cliente registrado; reinicia OAuth tras cambiarlo.",
              file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
