# Security Policy

T3 Watch holds a session for your T3 Code server on your watch, so security reports are taken seriously.

## Reporting a vulnerability

Please **do not open a public issue**. Use [GitHub private vulnerability reporting](https://github.com/YacobBY/t3-watch/security/advisories/new) with steps to reproduce and the impact you see.

Problems in T3 Code itself belong to its maintainers: see [T3 Code's security policy](https://github.com/pingdotgg/t3code/blob/main/SECURITY.md).

## How the app protects your session

- The watch redeems the pairing code itself; the phone companion only relays the link and never sees a token.
- `filesystem:read` is one of them: the pictures agents put in their answers are files on your computer. A pairing link without it works too; those pictures then stay hidden.
- Sessions use DPoP with a key generated in the Android Keystore; the session store is encrypted with a Keystore AES key and excluded from backups.
- Notification access on the phone is optional. The phone app checks which app posted a notification, never what it says, and sends the watch an empty message. The watch reads the details from your server itself.
- An alert offers **Allow once** only when it shows the whole command; on a locked watch Android asks for the PIN first.
- The watch asks for the smallest scopes it needs and appears as "T3 Watch" in T3 Code's Sharing & access, where you can revoke it.
- A session paired over HTTPS is never sent over plain HTTP, and every alternative route is checked against the server's environment ID before credentials are sent.

## Supported versions

Only the latest release is supported.
