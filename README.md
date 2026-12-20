# Numou Mobility

Numou Mobility is the transportation and mobility capability suite for the Numou platform. It provides reusable domain capabilities for ride-hailing and adjacent mobility products while keeping deployment and provider integrations replaceable.

> **Repository status:** extracted from the Numou codebase; the repository is being hardened for independent development and release. See [production gaps](docs/GAPS.md) before treating the service as launch-ready.

## Capability scope

- **Rides:** quote acceptance, dispatch offers, pickup verification, trip lifecycle, cancellation, trip evidence, sharing, chat, ratings and safety signals.
- **Drivers:** registration and approval, online/availability state, ride eligibility and driver-specific operational statistics.
- **Pricing:** upfront and metered fares, surge, promotions, cancellation fees and ride settlement allocation.
- **Mobility operations:** driver location indexing, proximity matching, service-area checks, route and ETA ports, and operational workflows.
- **Runtime integration:** HTTP APIs, persistence adapters, event consumers, scheduled maintenance and observability.

The repository is intended to support multiple product shapes: a standalone ride-hailing service, an embedded capability in a modular Numou deployment, or mobility workflows integrated with logistics and commerce.

## Repository layout

| Path | Responsibility |
|---|---|
| `mobility-kernel` | Mobility-specific identifiers, vehicle/geo policies and routing abstractions |
| `mobility-pricing` | Fare and ride-pricing policies |
| `driver/mobility-driver-*` | Driver domain, application, ports and adapters |
| `ride/mobility-ride-*` | Ride lifecycle, application, ports and adapters |
| `mobility-persistence` | Persistence composition for the Mobility deployment |
| `integration/mobility-integration` | Integration adapters and event/runtime coordination |
| `mobility-api` | Quarkus HTTP/runtime composition |
| `docs/MOBILITY.md` | Product and technical capability description |
| `docs/GAPS.md` | Known gaps, launch blockers and boundary audit |
| `docs/PRODUCTION.md` | Production topology and operating guidance |

The root Maven reactor is the authoritative list of modules included in the Mobility build. Do not assume every directory in the extracted source tree is part of that reactor.

## Architecture boundaries

- Mobility owns ride, dispatch, driver ride-eligibility, trip safety and fare policy.
- Generic geo primitives belong to the shared Geo capability. Mobility may retain adapters and transportation-specific policies, but must not fork shared geometry algorithms.
- Identity, tenancy, authorization, customer profiles, workforce records, documents, notifications, payment execution, accounting and general fleet management are integrations—not new Mobility-owned platform substitutes.
- The operational ride wallet has ride-specific holds, captures, debt and settlement invariants. Do not replace it with generic payment or accounting without a contract-level compatibility review.
- Domain and application modules stay framework- and provider-neutral. Quarkus, PostgreSQL, Kafka, map vendors and push providers belong behind runtime/adapter boundaries.
- All tenant-scoped writes and externally retried commands must have explicit tenant and idempotency semantics.

See [dependency and ownership rules](docs/DEPENDENCY-BOUNDARIES.md).

## Build

This repository currently inherits the legacy `numou-framework` parent through a relative path into the original workspace. That path is no longer present in the current Core repository layout, so an independent clean checkout is not yet reproducible.

The current Core build contract is `numou-parent` plus the `numou-bom`, published as snapshot artifacts to GitHub Packages by the Core repository. Mobility also consumes `numou-geo-domain`, whose extracted repository must be aligned with the same shared-parent contract before the full reactor can be verified independently.

See [M1 dependency alignment audit](docs/DEPENDENCY-ALIGNMENT-M1.md) for the artifact inventory, blockers and clean-room acceptance criteria. Do not treat the commands below as evidence of a successful independent build until those criteria are met.

The root build now uses the shared `numou-parent` and imports `numou-bom` from Core's GitHub Packages feed. Repository-local Maven settings are selected through `.mvn/maven.config`; set `GITHUB_ACTOR` and `GITHUB_TOKEN` (with package read access) in the environment before invoking Maven. The same variables must be available to CI, with `packages: read` permission. No credentials belong in source control.

Geo is an independently published prerequisite. Build and publish `numou-geo-domain` from [numou-geo](https://github.com/andalus-ai/numou-geo) after its shared-parent migration is merged.

From a compatible Numou workspace, with Core and Geo snapshots installed or resolvable from GitHub Packages:

```bash
mvn -B -pl :numou-mobility -am verify
```

Run the complete Mobility reactor from this repository root only after the shared parent, BOM and all external capability artifacts are available:

```bash
mvn -B -ntp verify
```

Do not interpret a successful unit-test subset as proof that the Quarkus/runtime layer is production verified. The outstanding framework compilation and PostgreSQL/Kafka/OIDC integration work is tracked in [GAPS.md](docs/GAPS.md).

## CI and package publishing

Pull requests and pushes to `main` run the Java 21 Maven reactor verification workflow. The workflow needs `packages: read` access to the Core Maven packages. Mobility additionally needs read access to the Geo package. Maven CI includes a PostgreSQL 16 job that runs the opt-in driver-location concurrency suite with a non-superuser RLS application role; see [driver location state revision](docs/DRIVER-LOCATION-STATE-REVISION.md) for the local command.

The `Publish Maven packages` workflow is manually dispatchable and also runs for published GitHub Releases. It deploys the reactor to this repository's GitHub Packages Maven repository. The workflow uses the built-in `GITHUB_TOKEN`; configure package access for dependent repositories rather than committing credentials.

## Production readiness

The current gap register identifies important work still required before a real launch, including:

1. Compile and integration-test the framework/runtime layer against real Quarkus, PostgreSQL, Kafka and OIDC dependencies.
2. Verify payment-provider sandbox flows and automate/reconcile real payouts through an approved provider.
3. Complete driver KYC evidence and review workflows.
4. Wire production push notifications and masked calling.
5. Build staffed safety operations for SOS and route-deviation incidents.
6. Load/soak/chaos test dispatch and location ingestion; introduce a shared location index when measured scale requires it.
7. Complete multi-city tariffs/service areas, operational dashboards, SLOs, DR and security reviews.
8. Complete rider, driver and operations clients.

See [GAPS.md](docs/GAPS.md) for the detailed evidence and known limitations, and [PRODUCTION.md](docs/PRODUCTION.md) for deployment guidance.

## Development principles

- Prefer one cohesive PR per milestone, with focused commits inside it.
- Preserve public APIs and persisted-data compatibility unless a migration is explicit.
- Add domain tests for invariants, adapter contract tests for integrations, and Testcontainers tests for database/broker behavior.
- Record exact verification commands and results; never claim a build or integration test passed unless it was run.
- Update the gap register when implementation changes production readiness.

## License

The repository currently has no detected license file. Confirm the intended project license before external redistribution or accepting third-party contributions.
