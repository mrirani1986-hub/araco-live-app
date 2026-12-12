"""Web Push encryption (RFC 8291) and VAPID signing (RFC 8292)."""
import base64
import json
import os
import struct

import pytest
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.asymmetric.utils import encode_dss_signature

from app import webpush as wp


def decrypt(body: bytes, ua_key, auth: bytes) -> bytes:
    """Receiver side, written from the RFC independently of wp.encrypt's code path."""
    salt, rs, idlen = body[:16], struct.unpack("!I", body[16:20])[0], body[20]
    as_public = body[21:21 + idlen]
    ciphertext = body[21 + idlen:]
    assert rs == 4096 and idlen == 65
    sender = ec.EllipticCurvePublicKey.from_encoded_point(ec.SECP256R1(), as_public)
    shared = ua_key.exchange(ec.ECDH(), sender)
    ua_public = ua_key.public_key().public_bytes(serialization.Encoding.X962,
                                                 serialization.PublicFormat.UncompressedPoint)
    from cryptography.hazmat.primitives.kdf.hkdf import HKDF
    ikm = HKDF(hashes.SHA256(), 32, auth, b"WebPush: info\x00" + ua_public + as_public).derive(shared)
    cek = HKDF(hashes.SHA256(), 16, salt, b"Content-Encoding: aes128gcm\x00").derive(ikm)
    nonce = HKDF(hashes.SHA256(), 12, salt, b"Content-Encoding: nonce\x00").derive(ikm)
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    padded = AESGCM(cek).decrypt(nonce, ciphertext, None)
    assert padded.endswith(b"\x02")
    return padded[:-1]


def subscription():
    ua = ec.generate_private_key(ec.SECP256R1())
    pub = ua.public_key().public_bytes(serialization.Encoding.X962, serialization.PublicFormat.UncompressedPoint)
    auth = os.urandom(16)
    return ua, auth, {"endpoint": "https://fcm.googleapis.com/fcm/send/abc123",
                      "keys": {"p256dh": wp.b64u(pub), "auth": wp.b64u(auth)}}


def test_encrypt_roundtrip_with_standard_hkdf():
    ua, auth, sub = subscription()
    msg = json.dumps({"title": "🔔 XAUUSD", "body": "الذهب فوق 2700"}, ensure_ascii=False).encode()
    body = wp.encrypt(msg, sub["keys"]["p256dh"], sub["keys"]["auth"])
    assert decrypt(body, ua, auth) == msg


def test_each_message_uses_fresh_keys():
    _, _, sub = subscription()
    a = wp.encrypt(b"x", sub["keys"]["p256dh"], sub["keys"]["auth"])
    b = wp.encrypt(b"x", sub["keys"]["p256dh"], sub["keys"]["auth"])
    assert a[:16] != b[:16] and a[21:86] != b[21:86]


def test_vapid_jwt_is_valid_es256(tmp_path):
    key = wp.load_or_create_vapid_key(tmp_path / "v.pem")
    assert wp.load_or_create_vapid_key(tmp_path / "v.pem").private_numbers() == key.private_numbers()
    header = wp.vapid_authorization(key, "https://fcm.googleapis.com/fcm/send/x", "mailto:a@example.com",
                                    now=1_800_000_000)
    token = header.split("t=")[1].split(",")[0]
    k = header.split("k=")[1]
    h, p, sig = token.split(".")
    claims = json.loads(wp.b64u_decode(p))
    assert claims == {"aud": "https://fcm.googleapis.com", "exp": 1_800_000_000 + 43200, "sub": "mailto:a@example.com"}
    assert json.loads(wp.b64u_decode(h))["alg"] == "ES256"
    raw = wp.b64u_decode(sig)
    pub = ec.EllipticCurvePublicKey.from_encoded_point(ec.SECP256R1(), wp.b64u_decode(k))
    pub.verify(encode_dss_signature(int.from_bytes(raw[:32], "big"), int.from_bytes(raw[32:], "big")),
               f"{h}.{p}".encode(), ec.ECDSA(hashes.SHA256()))  # raises if invalid
    assert len(wp.b64u_decode(k)) == 65


def test_build_request_headers(tmp_path):
    _, _, sub = subscription()
    url, headers, body = wp.build_request(sub, {"title": "t"}, wp.load_or_create_vapid_key(tmp_path / "v.pem"),
                                          "mailto:a@example.com")
    assert url == sub["endpoint"]
    assert headers["Content-Encoding"] == "aes128gcm" and headers["TTL"] == "86400"
    assert headers["Authorization"].startswith("vapid t=")


def test_rejects_non_https_endpoint(tmp_path):
    _, _, sub = subscription()
    sub["endpoint"] = "http://evil.local/x"
    with pytest.raises(ValueError):
        wp.build_request(sub, {}, wp.load_or_create_vapid_key(tmp_path / "v.pem"), "mailto:a@example.com")
