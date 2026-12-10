# Mobility repository engineering instructions

## Scope and ownership

- Keep this repository focused on transportation and mobility capabilities.
- Mobility owns ride lifecycle, dispatch policy, ride-specific driver eligibility, trip safety, and fare/settlement policy.
- Reuse shared Numou capabilities for identity, tenancy, authorization, customer/profile data, workforce, documents, notifications, payment execution, accounting, general fleet management, reliability and generic geo primitives.
- Do not introduce a duplicate platform capability merely to avoid an adapter. Prove semantic compatibility and identify the authoritative owner first.
- Keep generic Geo infrastructure-neutral. Keep transportation-specific geofences, matching radii, GPS plausibility and dispatch policies in Mobility.

## Dependency direction

- Domain modules must not depend on Quarkus, REST, persistence implementations, provider SDKs or other capabilities' persistence internals.
- Application modules depend on domain types and ports, not infrastructure implementations.
- Adapters implement local ports and translate external contracts. Runtime/composition modules may wire adapters.
- Avoid making an optional integration a transitive dependency of the whole suite.
- Do not move ride-wallet invariants into generic Payment or Accounting without explicit contract and migration evidence.

## Data and reliability

- Every tenant-scoped command/query must derive tenant identity from trusted authenticated context, not an untrusted request field.
- Mutations exposed to retries require tenant-scoped idempotency and deterministic conflict behavior.
- Persist aggregate changes and outbox records atomically. Consumers must be idempotent because delivery is at-least-once and retries may reorder events.
- Keep audit and financial records append-only where the domain requires it.
- Treat location and trip traces as sensitive personal data: minimize precision, access, retention and exposure; document consent and deletion behavior.
- Never log credentials, payment secrets, raw authentication tokens, or unnecessary location/PII payloads.

## Compatibility

- Preserve public Java APIs, event schemas and database compatibility unless the PR includes a migration and rollout plan.
- Snapshot/document fields added during rolling deployments must be nullable or defaulted until all deployed readers understand them.
- Use shared Numou Money/Geo types when their semantics match; do not create parallel primitives.

## Verification

- Run the narrow module tests first, then the relevant Maven reactor.
- Runtime changes require real dependency compilation. Persistence, tenant isolation, outbox/inbox, callback and concurrency behavior require integration tests against the real database/broker/auth stack where practical.
- State exactly which commands were run and distinguish unit tests from integration tests.
- Do not describe a provider sandbox, load test, security review or production deployment as verified unless evidence exists.
- Update `docs/GAPS.md` and relevant runbooks when implementation changes production readiness.

## Pull requests

- Prefer one cohesive PR per milestone rather than a PR for every small edit.
- Include: problem, ownership/boundary decision, implementation, compatibility/migration notes, verification evidence and remaining gaps.
- Avoid unrelated formatting or broad package moves in a reliability or security fix.
