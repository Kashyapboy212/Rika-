"""Creates the receipt signing key pair once. Keep the private key in your secret store
(e.g. Google Secret Manager) and never commit it. Put the printed public key in
~/.gradle/gradle.properties as PURCHASE_VERIFY_PUBLIC_KEY=... so release builds embed it."""

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import ec
import base64

key = ec.generate_private_key(ec.SECP256R1())
with open("receipt-private.pem", "wb") as f:  # .gitignore'd (*.pem)
    f.write(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))
public = key.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)
print("receipt-private.pem written (move it to your secret store, then delete this copy).")
print("PURCHASE_VERIFY_PUBLIC_KEY=" + base64.b64encode(public).decode())
