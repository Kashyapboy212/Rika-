"""Ad-free pass verification for JARVIS (Google Play). Runs on your backend, never in the app.

POST {"packageName", "productId", "purchaseToken"} ->
     {"active", "expiresAt", "tokenHash", "signature"}

It asks the Google Play Developer API about the purchase (with a service account only this
backend holds), acknowledges it so Play doesn't refund it after 3 days, and signs a short receipt
the app checks with the public key built into it. Purchase tokens are never logged or stored.

Deploy, for example, as a Google Cloud Run function (functions-framework entry point `verify`).
Environment:
  PACKAGE_NAME             app.shilex.android
  PRODUCT_ID               ad_free_pass
  RECEIPT_PRIVATE_KEY_PEM  ECDSA P-256 private key (from Secret Manager), see make_keys.py
  Credentials: the runtime's service account must be granted access to the app in
  Play Console > Users and permissions (view financial data, manage orders).
"""

from __future__ import annotations

import base64
import hashlib
import json
import os
import urllib.parse
from datetime import datetime

import functions_framework
import google.auth
import google.auth.transport.requests
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

API = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications"
SCOPE = "https://www.googleapis.com/auth/androidpublisher"
ACTIVE = {"SUBSCRIPTION_STATE_ACTIVE", "SUBSCRIPTION_STATE_IN_GRACE_PERIOD"}


def receipt_text(package: str, token_hash: str, expires_at: int) -> bytes:
    # Must match PassRules.receiptText in the app.
    return f"{package}|{token_hash}|{expires_at}".encode()


def sign(text: bytes) -> str:
    key = serialization.load_pem_private_key(os.environ["RECEIPT_PRIVATE_KEY_PEM"].encode(), password=None)
    assert isinstance(key, ec.EllipticCurvePrivateKey)
    return base64.b64encode(key.sign(text, ec.ECDSA(hashes.SHA256()))).decode()


def session() -> google.auth.transport.requests.AuthorizedSession:
    credentials, _ = google.auth.default(scopes=[SCOPE])
    return google.auth.transport.requests.AuthorizedSession(credentials)


def expiry_millis(line_items: list[dict], product: str) -> int:
    times = [item["expiryTime"] for item in line_items if item.get("productId") == product and "expiryTime" in item]
    if not times:
        return 0
    latest = max(datetime.fromisoformat(t.replace("Z", "+00:00")) for t in times)
    return int(latest.timestamp() * 1000)


@functions_framework.http
def verify(request):
    if request.method != "POST":
        return ("", 405)
    body = request.get_json(silent=True) or {}
    package, product, token = body.get("packageName"), body.get("productId"), body.get("purchaseToken", "")
    if package != os.environ["PACKAGE_NAME"] or product != os.environ["PRODUCT_ID"] or not token or len(token) > 4096:
        return (json.dumps({"active": False}), 400, {"Content-Type": "application/json"})
    token_hash = hashlib.sha256(token.encode()).hexdigest()
    http = session()
    quoted = urllib.parse.quote(token, safe="")
    reply = http.get(f"{API}/{package}/purchases/subscriptionsv2/tokens/{quoted}", timeout=15)
    if reply.status_code != 200:
        # Unknown or revoked token: not active. (Status only; never the token.)
        print(f"verify: Play API status {reply.status_code}")
        return (json.dumps({"active": False}), 200, {"Content-Type": "application/json"})
    data = reply.json()
    expires_at = expiry_millis(data.get("lineItems", []), product)
    now_ms = int(datetime.now().timestamp() * 1000)
    active = data.get("subscriptionState") in ACTIVE and expires_at > now_ms
    if active and data.get("acknowledgementState") == "ACKNOWLEDGEMENT_STATE_PENDING":
        ack = http.post(f"{API}/{package}/purchases/subscriptions/{product}/tokens/{quoted}:acknowledge", json={}, timeout=15)
        print(f"verify: acknowledge status {ack.status_code}")
    if not active:
        return (json.dumps({"active": False}), 200, {"Content-Type": "application/json"})
    result = {
        "active": True,
        "expiresAt": expires_at,
        "tokenHash": token_hash,
        "signature": sign(receipt_text(package, token_hash, expires_at)),
    }
    return (json.dumps(result), 200, {"Content-Type": "application/json"})
