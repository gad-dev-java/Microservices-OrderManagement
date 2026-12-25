"""Real HTTP journey, executed inside the isolated Compose network. Standard library only."""
import base64
from contextlib import contextmanager
from decimal import Decimal
import hashlib
from html.parser import HTMLParser
from http.cookiejar import CookieJar
import json
import os
from pathlib import Path
import re
import secrets
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

GATEWAY = "http://msvc-gateway:8080"
OAUTH = "http://msvc-oauth:9100"
REDIRECT = GATEWAY + "/login/oauth2/code/client-gateway-app"
SERVICES = {"config-server": 8888, "eureka-server": 8761, "msvc-customer": 18032,
            "msvc-products": 18031, "msvc-orders": 18033, "msvc-details-order": 18034,
            "msvc-oauth": 9100, "msvc-gateway": 8080}
SENSITIVE = {value for name, value in os.environ.items()
             if value and (name.endswith("PASSWORD") or name.endswith("SECRET") or name.endswith("KEY"))}
STEPS = []


def redact(text):
    for value in sorted(SENSITIVE, key=len, reverse=True):
        text = text.replace(value, "[REDACTED]")
    return re.sub(r"eyJ[\w-]+\.[\w-]+\.[\w-]+", "[TOKEN REDACTED]", text)


def require(condition, message):
    if not condition:
        raise AssertionError(message)


@contextmanager
def step(name):
    start = time.monotonic()
    result = {"name": name, "failure": None}
    try:
        yield
    except Exception as error:
        result["failure"] = redact(str(error))
        raise
    finally:
        result["seconds"] = round(time.monotonic() - start, 3)
        STEPS.append(result)
        print(("FAIL" if result["failure"] else "PASS") + " - " + name, flush=True)


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, request, response, code, message, headers, new_url):
        return None


class Session:
    def __init__(self):
        self.opener = urllib.request.build_opener(
            urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(CookieJar()), NoRedirect())

    def request(self, method, url, *, payload=None, form=None, token=None, headers=None):
        headers = {"Accept": "application/json", **(headers or {})}
        data = None
        if payload is not None:
            data = json.dumps(payload).encode()
            headers["Content-Type"] = "application/json"
        if form is not None:
            data = urllib.parse.urlencode(form).encode()
            headers["Content-Type"] = "application/x-www-form-urlencoded"
        if token:
            headers["Authorization"] = "Bearer " + token
        request = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            response = self.opener.open(request, timeout=15)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            return response.status, response.headers, response.read(4 * 1024 * 1024)


def json_body(response, expected=200):
    require(response[0] == expected, f"Expected HTTP {expected}, received {response[0]}")
    return json.loads(response[2], parse_float=Decimal)


def data_body(response, expected=200):
    document = json_body(response, expected)
    require(document.get("status") == expected, "Business response status does not match HTTP status")
    require(document.get("data") is not None, "Business response contains no data")
    return document["data"]


def wait_until(probe, description, seconds=180):
    end = time.monotonic() + seconds
    while True:
        try:
            value = probe()
            if value:
                return value
        except (OSError, ValueError, urllib.error.URLError):
            pass
        if time.monotonic() >= end:
            raise AssertionError("Timeout waiting for " + description)
        time.sleep(2)


def wait_for_stack(session):
    for service, port in SERVICES.items():
        def healthy():
            response = session.request("GET", f"http://{service}:{port}/actuator/health")
            return response[0] == 200 and json.loads(response[2]).get("status") == "UP"
        wait_until(healthy, service + " health UP")
    for service, port in SERVICES.items():
        if not service.startswith("msvc-"):
            continue
        def registered():
            response = session.request("GET", "http://eureka-server:8761/eureka/apps/" + service.upper())
            if response[0] != 200:
                return False
            instances = json.loads(response[2])["application"]["instance"]
            if isinstance(instances, dict):
                instances = [instances]
            return any(item["status"] == "UP" and item["port"]["$"] == port for item in instances)
        wait_until(registered, service + " registered in Eureka")


class LoginForm(HTMLParser):
    def __init__(self):
        super().__init__()
        self.action = None
        self.hidden = {}

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if tag == "form" and attrs.get("method", "").lower() == "post":
            self.action = attrs.get("action", "/login")
        if tag == "input" and attrs.get("type") == "hidden" and attrs.get("name"):
            self.hidden[attrs["name"]] = attrs.get("value", "")


def oauth_token(email, password):
    """Authorization Code + PKCE, real login form/cookies and real token endpoint."""
    session = Session()
    state = secrets.token_urlsafe(24)
    verifier = secrets.token_urlsafe(48)
    SENSITIVE.update((state, verifier))
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip("=")
    parameters = {"response_type": "code", "client_id": "client-gateway-app", "redirect_uri": REDIRECT,
                  "scope": "openid profile", "state": state, "code_challenge": challenge,
                  "code_challenge_method": "S256"}
    url = OAUTH + "/oauth2/authorize?" + urllib.parse.urlencode(parameters)
    logged_in = False
    code = None
    for _ in range(12):
        response = session.request("GET", url, headers={"Accept": "text/html"})
        if response[0] == 200:
            require(not logged_in, "OAuth returned a login/consent page after submitting credentials")
            parser = LoginForm()
            parser.feed(response[2].decode())
            require(parser.action is not None, "OAuth did not provide a login form")
            action = urllib.parse.urljoin(url, parser.action)
            require(urllib.parse.urlsplit(action).netloc == urllib.parse.urlsplit(OAUTH).netloc,
                    "Unexpected login form origin")
            for value in parser.hidden.values():
                if value:
                    SENSITIVE.add(value)
            form = {**parser.hidden, "username": email, "password": password}
            response = session.request("POST", action, form=form, headers={"Accept": "text/html"})
            logged_in = True
        require(response[0] in (302, 303), f"Unexpected OAuth response: HTTP {response[0]}")
        location = urllib.parse.urljoin(url, response[1].get("Location", ""))
        target = urllib.parse.urlsplit(location)
        registered_redirect = urllib.parse.urlsplit(REDIRECT)
        if (target.scheme, target.netloc, target.path) == (
                registered_redirect.scheme, registered_redirect.netloc, registered_redirect.path):
            query = urllib.parse.parse_qs(target.query)
            require("error" not in query, "OAuth authorization failed")
            require(secrets.compare_digest(query.get("state", [""])[0], state), "OAuth state mismatch")
            code = query.get("code", [None])[0]
            require(bool(code), "OAuth returned no authorization code")
            SENSITIVE.add(code)
            break
        require((target.scheme, target.netloc) == (urllib.parse.urlsplit(OAUTH).scheme, urllib.parse.urlsplit(OAUTH).netloc),
                "Unexpected OAuth redirect origin")
        url = location
    require(logged_in and code, "OAuth did not finish authorization")
    client_secret = urllib.parse.quote(os.environ["OAUTH_CLIENT_SECRET"], safe="")
    basic = base64.b64encode(("client-gateway-app:" + client_secret).encode()).decode()
    SENSITIVE.add(basic)
    response = session.request("POST", OAUTH + "/oauth2/token",
                               form={"grant_type": "authorization_code", "code": code,
                                     "redirect_uri": REDIRECT, "code_verifier": verifier},
                               headers={"Authorization": "Basic " + basic})
    tokens = json_body(response)
    for value in tokens.values():
        if isinstance(value, str) and len(value) > 30:
            SENSITIVE.add(value)
    token = tokens.get("access_token")
    require(bool(token) and tokens.get("token_type", "").lower() == "bearer", "OAuth returned no bearer access token")
    # Decode claims to assert identity; signature/issuer validation happens in Gateway and Orders.
    encoded = token.split(".")[1]
    claims = json.loads(base64.urlsafe_b64decode(encoded + "=" * (-len(encoded) % 4)))
    require(claims.get("sub") == email and claims.get("iss") == OAUTH, "Unexpected access token subject/issuer")
    return token, claims


def journey():
    session = Session()
    with step("Eight healthy services and six Eureka registrations"):
        wait_for_stack(session)
    with step("Register a customer through Gateway"):
        customer = data_body(session.request("POST", GATEWAY + "/api/v1/customers", payload={
            "name": "Cliente", "last_name": "Pruebas", "email": os.environ["E2E_CUSTOMER_EMAIL"],
            "password": os.environ["E2E_CUSTOMER_PASSWORD"], "phone": "987654321"}), 201)
        customer_uuid = customer["uuid"]
    with step("Authenticate the customer with Authorization Code and PKCE"):
        token, claims = oauth_token(os.environ["E2E_CUSTOMER_EMAIL"], os.environ["E2E_CUSTOMER_PASSWORD"])
        require("ROLE_USER" in claims["roles"] and "ROLE_ADMIN" not in claims["roles"], "Unexpected customer roles")
        require(claims["uuid_customer"] == customer_uuid, "Token belongs to another customer")
    with step("Consult Products through Gateway and read the Redis-backed result twice"):
        def discover_products():
            response = session.request("GET", GATEWAY + "/api/v1/products?size=5&stock=2")
            return response if response[0] == 200 else None
        page = data_body(wait_until(discover_products, "Products discovery through Gateway"))
        require(isinstance(page.get("content"), list), "Products did not return its JSON content list")
        products = page["content"]
        require(bool(products), "Product catalogue is empty")
        require(page["page"]["totalElements"] >= len(products), "Product pagination metadata is inconsistent")
        product = products[0]
        product_uuid = product["uuid_product"]
        for _ in range(2):
            loaded = data_body(session.request("GET", GATEWAY + "/api/v1/products/" + product_uuid))
            require(loaded["uuid_product"] == product_uuid and loaded["stock"] >= 2, "Product data mismatch")
        price = Decimal(str(product["price"]))
    with step("Reject anonymous order creation"):
        response = session.request("POST", GATEWAY + "/api/v1/orders")
        require(response[0] in (302, 401), "Anonymous order creation was not rejected")
    with step("Create an order owned by the authenticated customer"):
        creation_headers = {"Idempotency-Key": secrets.token_hex(24)}
        created = session.request("POST", GATEWAY + "/api/v1/orders", token=token, headers=creation_headers)
        order = data_body(created, 201)
        order_uuid = order["uuid_order"]
        require(order["uuid_customer"] == customer_uuid, "Order owner mismatch")
        require(order["status_order"] == "PENDING" and order["total_price"] == 0, "Unexpected initial order")
    with step("Retry order creation through Gateway with the same Idempotency-Key"):
        replay = session.request("POST", GATEWAY + "/api/v1/orders", token=token, headers=creation_headers)
        require(json_body(replay, 201) == json_body(created, 201), "Retry changed the original creation response")
        require(replay[1].get("Location") == created[1].get("Location"), "Retry changed the order location")
    with step("Keep administrator-only reads protected from ROLE_USER"):
        response = session.request("GET", GATEWAY + "/api/v1/orders/" + order_uuid, token=token)
        require(response[0] == 403, "ROLE_USER unexpectedly accessed an administrator-only order read")
    with step("Authenticate a separate administrator with real OAuth"):
        admin, admin_claims = oauth_token(os.environ["E2E_ADMIN_EMAIL"], os.environ["E2E_ADMIN_PASSWORD"])
        require("ROLE_ADMIN" in admin_claims["roles"], "Administrator fixture has no admin role")
    with step("Read and cache the initial persisted order"):
        initial = data_body(session.request("GET", GATEWAY + "/api/v1/orders/" + order_uuid, token=admin))
        require(initial["status_order"] == "PENDING" and initial["total_price"] == 0, "Initial order was not persisted")
    with step("Create an order detail with two units using Orders and Products Feign calls"):
        detail = data_body(session.request("POST", GATEWAY + "/api/v1/order-details", token=token,
                          payload={"uuid_order": order_uuid, "uuid_product": product_uuid, "amount": 2}), 201)
        detail_uuid = detail["uuid_detail"]
        require(detail["uuid_order"] == order_uuid and detail["amount"] == 2, "Order detail linkage/amount mismatch")
        require(detail["unit_price"] == price and detail["product_name"] == product["name"], "Order detail price/product mismatch")
    with step("Verify the persisted order detail through Gateway"):
        for _ in range(2):
            persisted = data_body(session.request("GET", GATEWAY + "/api/v1/order-details/" + detail_uuid, token=admin))
            require(persisted == detail, "Persisted/cached detail differs from the created detail")
    with step("Update the order total from the persisted detail"):
        query = urllib.parse.urlencode({"uuidOrderDetail": detail_uuid, "uuidOrder": order_uuid})
        updated = data_body(session.request("PUT", GATEWAY + "/api/v1/orders?" + query, token=token), 201)
        require(updated["status_order"] == "DELIVERED", "Order was not updated to the existing DELIVERED contract")
        require(updated["total_price"] == price * 2, "Order total is not unit price times quantity")
    with step("Verify persisted totals and cache invalidation with repeated reads"):
        for _ in range(2):
            result = data_body(session.request("GET", GATEWAY + "/api/v1/orders/" + order_uuid, token=admin))
            require(result["uuid_customer"] == customer_uuid and result["status_order"] == "DELIVERED", "Final order identity/status mismatch")
            require(result["total_price"] == price * 2, "Final read returned a stale/incorrect order total")

    with step("Replay creation after updating the order without reverting its current state"):
        replay = session.request("POST", GATEWAY + "/api/v1/orders", token=token, headers=creation_headers)
        require(json_body(replay, 201) == json_body(created, 201), "Replay did not preserve the creation snapshot")
        persisted = data_body(session.request("GET", GATEWAY + "/api/v1/orders/" + order_uuid, token=admin))
        require(persisted["status_order"] == "DELIVERED" and persisted["total_price"] == price * 2,
                "Replay modified the existing order")


def main():
    failure = None
    try:
        journey()
    except Exception as error:
        failure = redact(str(error))
        print("E2E failed: " + failure, flush=True)
    finally:
        report = Path("/reports")
        report.mkdir(parents=True, exist_ok=True)
        suite = ET.Element("testsuite", name="order-management-e2e", tests=str(len(STEPS)),
                           failures=str(sum(item["failure"] is not None for item in STEPS)),
                           time=str(round(sum(item["seconds"] for item in STEPS), 3)))
        for item in STEPS:
            case = ET.SubElement(suite, "testcase", classname="OrderJourney", name=item["name"], time=str(item["seconds"]))
            if item["failure"]:
                ET.SubElement(case, "failure", message=item["failure"]).text = item["failure"]
        ET.ElementTree(suite).write(report / "junit.xml", encoding="utf-8", xml_declaration=True)
        (report / "summary.json").write_text(json.dumps({"passed": failure is None, "steps": STEPS}, indent=2))
    return 1 if failure else 0


if __name__ == "__main__":
    raise SystemExit(main())
