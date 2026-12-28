from __future__ import annotations
import hashlib
import os
import secrets
from functools import lru_cache
from hmac import compare_digest
from cryptography.fernet import Fernet, InvalidToken

def new_subscription_token() -> str:
    return secrets.token_urlsafe(32)

def hash_subscription_token(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()

def verify_admin_token(candidate: str | None) -> bool:
    expected = os.getenv("NEXUS_ADMIN_TOKEN", "")
    if not expected or not candidate:
        return False
    return compare_digest(candidate, expected)

@lru_cache(maxsize=1)
def _fernet() -> Fernet:
    key = os.getenv("NEXUS_DATA_KEY", "")
    if not key:
        raise RuntimeError("NEXUS_DATA_KEY is not configured")
    try:
        return Fernet(key.encode("ascii"))
    except (ValueError, UnicodeEncodeError) as exc:
        raise RuntimeError("NEXUS_DATA_KEY must be a valid Fernet key") from exc

def encrypt_node_uri(uri: str) -> str:
    return _fernet().encrypt(uri.encode("utf-8")).decode("ascii")

def decrypt_node_uri(ciphertext: str) -> str:
    try:
        return _fernet().decrypt(ciphertext.encode("ascii")).decode("utf-8")
    except (InvalidToken, UnicodeEncodeError) as exc:
        raise RuntimeError("Unable to decrypt a stored node URI; check NEXUS_DATA_KEY") from exc
