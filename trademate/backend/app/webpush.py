"""
Web Push notifications, implemented with the `cryptography` package only.

Standards used (the same ones Chrome on Android expects):
- RFC 8291 + RFC 8188: the message is encrypted ("aes128gcm") so that only your
  phone can read it - Google's push servers that carry it cannot.
- RFC 8292 (VAPID): the server signs each request with its own key so push
  services know the message really comes from your TradeMate.

The VAPID private key is created on first use in data/vapid_private.pem.
If you delete it, the phone must enable notifications again.
"""
from __future__ import annotations

import base64
import json
import os
import struct
import time
from pathlib import Path
from urllib.parse import urlparse

from cryptography.hazmat.primitives import hashes, hmac, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.asymmetric.utils import decode_dss_signature
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

RECORD_SIZE = 4096


def b64u(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def b64u_decode(text: str) -> bytes:
    return base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))


def _hmac(key: bytes, data: bytes) -> bytes:
    h = hmac.HMAC(key, hashes.SHA256())
    h.update(data)
    return h.finalize()


def _public_bytes(key: ec.EllipticCurvePublicKey) -> bytes:
    return key.public_bytes(serialization.Encoding.X962, serialization.PublicFormat.UncompressedPoint)


# --- VAPID key ---------------------------------------------------------------------
def load_or_create_vapid_key(path: Path) -> ec.EllipticCurvePrivateKey:
    if path.exists():
        return serialization.load_pem_private_key(path.read_bytes(), password=None)
    key = ec.generate_private_key(ec.SECP256R1())
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                       serialization.NoEncryption()))
    try:
        os.chmod(path, 0o600)
    except OSError:
        pass
    return key


def application_server_key(key: ec.EllipticCurvePrivateKey) -> str:
    """The public key the browser needs to subscribe (base64url, 65 bytes)."""
    return b64u(_public_bytes(key.public_key()))


def vapid_authorization(key: ec.EllipticCurvePrivateKey, endpoint: str, contact: str,
                        now: float | None = None) -> str:
    """'Authorization' header value: vapid t=<signed JWT>, k=<public key>."""
    u = urlparse(endpoint)
    header = b64u(json.dumps({"typ": "JWT", "alg": "ES256"}, separators=(",", ":")).encode())
    claims = {"aud": f"{u.scheme}://{u.netloc}", "exp": int((now or time.time()) + 12 * 3600), "sub": contact}
    payload = b64u(json.dumps(claims, separators=(",", ":")).encode())
    signing_input = f"{header}.{payload}".encode()
    der = key.sign(signing_input, ec.ECDSA(hashes.SHA256()))
    r, s = decode_dss_signature(der)
    signature = r.to_bytes(32, "big") + s.to_bytes(32, "big")
    return f"vapid t={header}.{payload}.{b64u(signature)}, k={application_server_key(key)}"


# --- message encryption (RFC 8291) ---------------------------------------------------
def encrypt(plaintext: bytes, p256dh: str, auth: str, salt: bytes | None = None,
            sender_key: ec.EllipticCurvePrivateKey | None = None) -> bytes:
    """Encrypt one push message for one browser subscription."""
    ua_public_bytes = b64u_decode(p256dh)
    auth_secret = b64u_decode(auth)
    ua_public = ec.EllipticCurvePublicKey.from_encoded_point(ec.SECP256R1(), ua_public_bytes)
    sender_key = sender_key or ec.generate_private_key(ec.SECP256R1())  # new key every message
    as_public_bytes = _public_bytes(sender_key.public_key())
    salt = salt or os.urandom(16)

    shared = sender_key.exchange(ec.ECDH(), ua_public)
    prk_key = _hmac(auth_secret, shared)
    ikm = _hmac(prk_key, b"WebPush: info\x00" + ua_public_bytes + as_public_bytes + b"\x01")
    prk = _hmac(salt, ikm)
    cek = _hmac(prk, b"Content-Encoding: aes128gcm\x00\x01")[:16]
    nonce = _hmac(prk, b"Content-Encoding: nonce\x00\x01")[:12]

    if len(plaintext) > RECORD_SIZE - 17 - 86:
        raise ValueError("Push message too long")
    ciphertext = AESGCM(cek).encrypt(nonce, plaintext + b"\x02", None)  # \x02 = last record
    header = salt + struct.pack("!IB", RECORD_SIZE, len(as_public_bytes)) + as_public_bytes
    return header + ciphertext


def build_request(subscription: dict, payload: dict, key: ec.EllipticCurvePrivateKey,
                  contact: str, ttl: int = 86400) -> tuple[str, dict, bytes]:
    """Returns (url, headers, body) ready to POST to the push service."""
    endpoint = subscription["endpoint"]
    if urlparse(endpoint).scheme != "https":
        raise ValueError("Push endpoint must be https")
    body = encrypt(json.dumps(payload, ensure_ascii=False).encode(),
                   subscription["keys"]["p256dh"], subscription["keys"]["auth"])
    headers = {
        "Authorization": vapid_authorization(key, endpoint, contact),
        "Content-Encoding": "aes128gcm",
        "Content-Type": "application/octet-stream",
        "TTL": str(ttl),
        "Urgency": "high",
    }
    return endpoint, headers, body
