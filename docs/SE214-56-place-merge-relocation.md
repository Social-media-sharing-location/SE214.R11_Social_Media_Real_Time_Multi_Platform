# SE214-56 — Place merge and relocation

The implementation follows the PM/BA decision recorded on Jira SE214-56 (comment 10070). The additive HTTP contract is in `docs/sprint-0/PB-02_OpenAPI.json`.

## Admin endpoints

- `POST /api/places/{sourceId}/merge` — `Idempotency-Key` (1–128 chars), body `{ "targetPlaceId": "…", "reason": "…" }`. The actor is selected by the authenticated request context and revalidated against auth-service as an ACTIVE System Admin. The caller selects source and target explicitly; this does not auto-detect or auto-merge candidates. The operation rejects non-identical normalized addresses, ineligible record states, and conflicting Official Fanpages.
- `POST /api/places/{sourceId}/relocate` — `Idempotency-Key`, body `{ "location": { "address": "…", "latitude": 10.75, "longitude": 106.7 }, "reason": "…" }`. Creates an independent active Place; the old Place remains resolvable with `businessStatus=RELOCATED` and `relocatedToPlaceId`.

## Merge invariants

All post-service database updates (Place links, typed Posts, Proposal references/jobs, review cooldown ledger, Fanpage review replies, score summaries, idempotency response, and audit snapshot) are in one PostgreSQL transaction. Both Place rows are locked in database ID order. Post/review visibility and stable post/review IDs remain unchanged. The score and attribute summaries are recomputed from the latest published REVIEW per author; older Reviews and their Community Ratings stay in history and are not double-counted. The single Official Fanpage, approved verification association, self-declared profile, and declared amenities follow the target. Duplicate official pages return HTTP 409.

The Fanpage association is owned by fanpage-service and changes in its own local transaction. Its merge endpoint is private service-to-service and state-idempotent: if a response is lost after its transaction commits, retrying the same merge returns the existing target association, allowing the post-service transaction to finish without creating a second official page. There is no cross-service distributed transaction. A reported downstream failure rolls back post-service changes; retry with the same key is safe.

## Relocation invariants

The new Place starts without historical REVIEWs, rating summaries, or old Place links. Existing content and score remain at the old ID for historical reads; mutations on a RELOCATED Place remain blocked by the existing Place rules. The Fanpage stays bound to the old Place until it completes verification for the new Place.

## Verification

`PlaceChangePostgresTest` uses isolated PostgreSQL schemas for the clean Flyway chain and exercises merge references/privacy, author-level de-duplication, summary recalculation, address conflict, idempotent retries, concurrent same-key requests, admin state checks, relocation, and the documented HTTP routes. `G4FanpageVerificationAndRolePostgresTest` verifies Official Fanpage/profile/amenity association transfer and dual-official conflict handling.
