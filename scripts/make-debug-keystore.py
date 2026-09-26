#!/usr/bin/env python3
"""Regenerates the shared debug keystore (keystore/debug.keystore).

The committed keystore is the source of truth — run this ONLY when deliberately
rotating the debug key. Rotating changes the SHA-1, which invalidates the
fingerprint registered in the Firebase console (Google sign-in + App Check stop
working until you re-add the new SHA-1 there).

Equivalent to:
    keytool -genkeypair -v -keystore keystore/debug.keystore \\
      -storepass android -alias androiddebugkey -keypass android \\
      -keyalg RSA -keysize 2048 -validity 10000 \\
      -dname "CN=Android Debug,O=Android,C=US"

Requires: pip install cryptography
After rotating: run `./gradlew :app:printDebugSha1` and update the Firebase console.
"""
from __future__ import annotations

import datetime
import pathlib
import sys

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.hazmat.primitives.serialization import pkcs12
from cryptography.x509.oid import NameOID

KEYSTORE = pathlib.Path(__file__).resolve().parent.parent / "keystore" / "debug.keystore"


def main() -> int:
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    name = x509.Name(
        [
            x509.NameAttribute(NameOID.COMMON_NAME, "Android Debug"),
            x509.NameAttribute(NameOID.ORGANIZATION_NAME, "Android"),
            x509.NameAttribute(NameOID.COUNTRY_NAME, "US"),
        ]
    )
    now = datetime.datetime.now(datetime.timezone.utc)
    cert = (
        x509.CertificateBuilder()
        .subject_name(name)
        .issuer_name(name)
        .public_key(key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - datetime.timedelta(days=1))
        .not_valid_after(now + datetime.timedelta(days=10_000))
        .sign(key, hashes.SHA256())
    )
    KEYSTORE.parent.mkdir(parents=True, exist_ok=True)
    KEYSTORE.write_bytes(
        pkcs12.serialize_key_and_certificates(
            name=b"androiddebugkey",
            key=key,
            cert=cert,
            cas=None,
            encryption_algorithm=serialization.BestAvailableEncryption(b"android"),
        )
    )
    print(f"wrote {KEYSTORE}")
    print("SHA-1:  ", cert.fingerprint(hashes.SHA1()).hex(":").upper())
    print("SHA-256:", cert.fingerprint(hashes.SHA256()).hex(":").upper())
    print("Reminder: update the SHA-1 in the Firebase console after a rotation.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
