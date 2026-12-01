# Waypoint

URL Shortener at Scale

Features:

Short URL generation
Analytics dashboard
Click tracking
Custom aliases
QR codes

Advanced:

Redis caching
Rate limiting
Docker
AWS deployment

I'll learn:

Database indexing
Caching
Load handling
API design

## Design notes and known limitations

**Short codes are Hashids, not secrets.** A code is the database ID (a sequence
starting at 100000) encoded with a salted Hashids alphabet, minimum 10 characters.
Consecutive IDs produce unrelated-looking codes, and a code cannot be decoded
without the salt. But Hashids is *obfuscation, not encryption*:
- Anyone who learns the salt can enumerate every link by walking the IDs.
- The salt is believed to be recoverable from a handful of known code/ID pairs
  (a documented weakness of Hashids; not tested here), and anyone can create
  links and watch their IDs grow, which reveals roughly how many links exist.
- Treat every link as public. If links ever need to be unguessable, switch to
  random codes (e.g. 8-10 chars from a CSPRNG) stored in their own column.

**Which URLs can be shortened.** Only `http`/`https`; no loopback, private,
link-local, CGNAT or reserved IPv4/IPv6 literals (including spellings such as
`2130706433` or `0x7f.0.0.1`); no `localhost`, `*.local` or `*.internal` names;
nothing pointing back at this service's own host. Hostnames are **not** resolved
(slow, and defeated by DNS rebinding), so a public name that resolves to a
private address is not caught. Waypoint never fetches the target itself.

**Rate limiting.** Per client address, in memory: 10 requests/minute on
`/api/shorturl/*` and 120/minute on `/r/*` (override with
`API_RATE_LIMIT_CAPACITY`, `REDIRECT_RATE_LIMIT_CAPACITY` and the matching
`*_WINDOW` variables). `X-Forwarded-For` is ignored unless you set
`FORWARD_HEADERS_STRATEGY=native` *and* list your proxies in `TRUSTED_PROXIES`
(a regex); only requests from those addresses may name the real client. The
buckets are per instance, so limits are not yet shared across replicas.

**Not-found.** Unknown or malformed codes return a real `404`. Database or
cache failures return `5xx`, never "not found".

