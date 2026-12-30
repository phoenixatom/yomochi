# Sending from anywhere

A Kobo sleeps most of the time and its Wi‑Fi sleeps with it, so nothing can
reach it directly from outside. Instead, books wait in an encrypted mailbox:

1. The app encrypts the book and puts it in the Kobo's mailbox.
2. The Kobo looks in its mailbox when its Wi‑Fi comes on, and every two
   minutes while it's awake and online.
3. It decrypts the book, saves it like one sent over Wi‑Fi, and deletes it from
   the mailbox. Books nobody collects are deleted after 7 days.

It's off until someone turns it on for a Kobo. The mailbox can't read the
books: it only sees their size and when they were sent.

## Link code

A Kobo's link code is 20 characters of Crockford base32, shown as
`XXXX-XXXX-XXXX-XXXX-XXXX`: 19 random ones (95 bits) and a check digit, which is
character number (first byte of SHA‑256 of the other 19, mod 32) of
`0123456789ABCDEFGHJKMNPQRSTVWXYZ`. The Kobo makes it. The app gets it over Wi‑Fi
when you turn on remote sending, or you type it in (it's in the Kobo's menu).

To normalize: uppercase, drop everything but letters and digits, then `O` → `0`,
`I` and `L` → `1`. With HKDF‑SHA256, the normalized code as key material, no salt
and 32 bytes of output:

| Value | How |
|---|---|
| `token` | HKDF, info `yomochi/1 token` |
| `key` | HKDF, info `yomochi/1 key` |
| `box` | first 16 bytes of SHA‑256(`token`), as lowercase hex |

## Mailbox API

Every request has `Authorization: Bearer <token as unpadded base64url>`. The
server checks that the token hashes to `box`, so it needs no accounts and
stores no credentials.

| Request | Response |
|---|---|
| `GET /v1/box/{box}` | `{"items": [{"id", "size", "uploaded"}]}`, oldest first (`uploaded` in ms) |
| `PUT /v1/box/{box}/{item}` | 201. `item` is 32 random hex digits chosen by the sender |
| `GET /v1/box/{box}/{item}` | The encrypted book |
| `DELETE /v1/box/{box}/{item}` | 204 |

Errors are `{"error": "message"}`: 401 wrong token, 404 no such item, 411 no
length, 413 too big, 429 too many requests, 507 mailbox full. Limits: 95 MB a
book, 20 books and 300 MB a mailbox.

## Encrypted book

    "YOM1" | salt (16 bytes) | chunk 0 | chunk 1 | …

The plaintext is a 2‑byte big‑endian length, that many bytes of JSON
(`{"name": "Dune.epub"}`), then the file. It's cut into chunks of 1 MiB, the last
one possibly shorter. Each chunk is AES‑256‑GCM (ciphertext, then the 16‑byte
tag) with:

- key: HKDF‑SHA256 of `key`, with `salt`, info `yomochi/1 file`, 32 bytes
- nonce: 7 zero bytes, the chunk number (4 bytes, big‑endian), then 1 for the
  last chunk or 0 for the others

A missing, reordered or cut‑off chunk fails to decrypt.
