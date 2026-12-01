# ADR-013 A gateway secret instead of a private network

**Status:** Accepted on 17 November 2026. Settles the "API gateway" decision that SAD v2 deferred.

## Context

The services were meant to be reachable only through the website. A test showed that anyone could call them directly on their Azure address. The usual fix, internal ingress in a private network, stopped working after Azure moved the container environment to the new "Express" type: an app with internal ingress could no longer be reached after a deploy. A private network with a fixed outbound IP or a managed API gateway costs money, and the budget is €0.

## Options considered

| Option | Pros | Cons |
| --- | --- | --- |
| Internal ingress (private network) | The standard way; services not on the internet at all | Broken in the Express environment after a deploy |
| Azure API Management or a paid gateway | Rate limits, routing and keys in one place | Costs money |
| nginx in the front-end as the gateway, adding a secret header that every service checks | Free; works with external ingress; one place that forwards all traffic | The services are still on the internet; the secret must be kept safe and rotated |

## Decision

The front-end's **nginx** is the gateway. It forwards `/api/`, `/api/account/` and `/api/messaging/` to the services and adds the header `X-CareBridge-Gateway` with a secret (`GATEWAY_SECRET`). Every service compares it in constant time and refuses a request without it (403), except its health check and the Account Service's public key. All apps use external ingress. Sign-in tokens and roles are still checked on every request, so the secret is an extra layer, not the only one.

## Consequences

Direct calls to the services are refused, at no cost. The secret is shared by four apps and must be changed in all of them at once. A real private network remains the better solution when there is budget; the PostgreSQL firewall cannot be narrowed for the same reason (no fixed outbound IP at €0), which is recorded as an open point in the GDPR checklist.
