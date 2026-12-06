# Global Waypoints protocol version 1

Both backends use the play-phase custom payload channel `globalwaypoint:main`. Its body is one UTF-8 JSON object (no BOM, length prefix, compression or Java object serialization). Minecraft frames the payload. On Fabric the codec copies the complete payload body. On Paper Plugin Messaging passes the same byte array. Both send only when the remote channel is registered.

## Envelope

| Field | Type | Meaning |
| --- | --- | --- |
| version | integer | Protocol major version, currently 1 |
| type | string | Case-sensitive packet type |
| session | UUID string | Backend-issued ID for this connection |
| request | UUID string | HELLO nonce, mutation correlation ID or snapshot ID |
| server | UUID string | Stable ID from the storage file |
| rights | integer | Mask of view, create, edit, delete, manage, reload at bits 0–5 |
| capabilities | integer | Optimistic revisions, snapshot pages and visibility filtering at bits 0–2 |
| world | string | Authoritative key of the player's current server world |
| sequence | integer | Monotonic delta sequence for this subscription |
| part, parts | integer | Zero-based page index and total page count |
| id | UUID string | Subject of update/delete/delta |
| revision | integer | Expected point revision in client mutations, collection revision in server packets |
| draft | object | Proposed point fields in CREATE or UPDATE |
| points | array | Snapshot page, a single delta record or optional RESULT record |
| error | string | Error code. Missing on success |

Optional reference fields are omitted on encoding. Unused numeric fields are zero. UUIDs use canonical hyphenated strings. Coordinates are signed integer block coordinates, RGB is a 24-bit unsigned integer, dates are ISO-8601 UTC strings. Server records carry `id, data, createdBy, createdAt, updatedAt, revision`. The point data object carries `name, world, x, y, z, color, icon, description, visibility, enabled`. The default icon is `default`. The supported visibility values are `PUBLIC` and `MANAGERS`.

## Exchange

1. After entering play and observing channel registration, send `HELLO` with a fresh request UUID. The server echoes it in `SERVER_INFO`. A peer on an unsupported version receives `incompatible`; a peer without a backend never receives global data. The client attempts discovery up to three times.
2. Use the negotiated session ID in `SYNC_REQUEST`. `FULL_SYNC` pages share a snapshot UUID, collection revision and sequence. Pages are sent in order in one game-thread operation, so no delta may interleave with the snapshot. The client atomically replaces its projection after all pages arrive.
3. `PERMISSIONS` announces changed permission masks or a new server-world key. A permission change is followed by a new filtered snapshot. The client hides stale HUD data and asks for a fresh world context after a world transition.
4. Send `CREATE`, `UPDATE`, or `DELETE` with a fresh request UUID. UPDATE/DELETE carry the record UUID and last observed revision. CREATE uses the player's server world. UPDATE preserves the existing record world. The server validates current permissions and position, serializes writes, then broadcasts `WAYPOINT_ADDED`, `WAYPOINT_UPDATED` or `WAYPOINT_REMOVED` to each affected subscription before sending `RESULT` to the initiator. Retransmit with the original request UUID. Revision conflicts return `conflict` and an authorized current record when available.
5. The client ignores older deltas and requests a snapshot on a gap. It never advances its sequence for inconsistent deltas. A successful reload issues a new session in `SERVER_INFO` with the previous session UUID in `request`. The client clears projections and pending operations before requesting a fresh snapshot. A new play connection also discards its previous session. A recognized packet in the wrong direction receives `ERROR` with `unexpected_packet`; mutation failures use `RESULT.error`. Malformed or unsolicited packets are dropped.

## Limits

Maximum payload body 16,384 bytes. Up to 1,024 points, eight per page. Name and description limits are 64 and 256 UTF-16 code units. A client retains one bounded snapshot for up to 100 client ticks and retries synchronization up to four times. Reopening Global after exhausted snapshot retries restarts the exchange. A mutation waits 160 ticks and retries once using the same request UUID. Server limits are ten packets per player per one-second window, 8,192 completed or queued request IDs per session and 128 queued writes/reloads globally. A full request history requires a reconnect; IDs are never evicted during an active session.

The exact HELLO bytes in `global-core/src/test/resources/hello.json` are checked against the shared codec in both builds.
