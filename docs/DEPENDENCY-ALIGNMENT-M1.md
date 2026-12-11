# Mobility M1 — Independent Maven Dependency Alignment

**Status:** audit complete; independent Maven build is still blocked.  
**Baseline:** `main` at `c51c5220bfeac9ad2b4355af7a178d0523ece718` (M0 foundation merge).  
**Scope:** dependency topology and build prerequisites only. This document does not claim that the Maven reactor compiles.

## Findings

### 1. The root parent still points at the pre-extraction workspace

The current root `pom.xml` declares:

- Parent: `tech.kayys.numou:numou-framework:0.1.0-SNAPSHOT`.
- Relative parent path: `../core/framework/pom.xml`.

The current Core repository (`andalus-ai/numu`) no longer has that path. Its current Maven layout is:

- `core/parent/pom.xml`: repository-neutral `numou-parent:0.1.0-SNAPSHOT`.
- `core/bom/pom.xml`: `numou-bom:0.1.0-SNAPSHOT`.
- `core/pom.xml`: the `numou-framework` reactor aggregator, which includes the shared parent and BOM as modules.

The Core repository's snapshot publishing workflow targets GitHub Packages at
`https://maven.pkg.github.com/andalus-ai/numu`. It is manually dispatched and guarded by an explicit confirmation input. A consumer must not assume that a fresh Core commit has already been published.

**Required Mobility change:** change the root parent to `numou-parent`, set an empty `relativePath` so Maven resolves it as an external artifact, and import `numou-bom` in root `dependencyManagement`. Keep the Mobility child modules parented to the local `numou-mobility` aggregator. Do not make the aggregator itself a runtime dependency.

### 2. Core artifacts consumed by Mobility

The inspected Mobility POMs show direct use of these Core-owned artifact families:

| Artifact family | Mobility use | Owner |
|---|---|---|
| `numou-foundation` / foundation adapters | Shared primitives and foundation adapters | Core |
| `numou-aggregate-kernel` | Aggregate/domain support | Core |
| `numou-aggregate-persistence` | Persistence composition | Core |
| `numou-wallet-postgres-adapter` | Operational ride-wallet persistence integration | Core Finance/Wallet |
| `numou-security-adapter` | Authentication/authorization integration | Core Security |
| `numou-observability-*` | Metrics and tracing integration | Core |
| `numou-reliability-*` | Reliability contracts and adapters | Core |

This is an initial inventory from the root, kernel, driver-domain and API POMs; it is not yet a complete effective-dependency graph. The complete graph must be generated after the parent and BOM can be resolved.

### 3. Geo is a separate build prerequisite

`mobility-kernel` directly consumes `numou-geo-domain`. The extracted repository is
`andalus-ai/numou-geo`, and its current root POM still declares
`numou-framework:0.1.0-SNAPSHOT` with the old `../core/framework/pom.xml`
relative path.

Therefore, migrating only Mobility's parent is insufficient to prove a clean-room build. Geo must first adopt the shared parent/BOM and publish its domain artifact (or provide a reproducible source-build path). Mobility must continue to depend on Geo's published public contract; it must not copy Geo source or create a parallel geometry implementation.

## Ownership and dependency rules

- Core owns shared parent conventions, the platform BOM, foundation, aggregate infrastructure, security, reliability and observability artifacts.
- Geo owns provider-neutral geographic primitives. Mobility consumes `numou-geo-domain` and retains transportation-specific GPS plausibility, driver-index resolution, service-area and dispatch policies.
- Mobility owns driver ride eligibility, dispatch policy, ride lifecycle, trip safety, fare policy and operational ride-wallet invariants.
- Identity, Workforce, Fleet, Finance/Accounting, Notification, Document, Maps/Routing and Reliability remain capability integrations. A boundary listed in documentation is not proof that a corresponding artifact is a direct Maven dependency.
- Runtime/provider dependencies (Quarkus, PostgreSQL, Kafka, OIDC and map/push providers) must remain behind runtime or adapter modules. Do not leak them into domain modules.

## Clean-room build acceptance criteria

Do not mark M1 complete until all of the following are true:

1. The root POM resolves `numou-parent` and imports `numou-bom` without a relative path into another checkout.
2. Core snapshots are available to CI through the configured GitHub Packages repository, with read access granted to this repository; credentials come from the workflow token, never committed settings.
3. Geo publishes a compatible `numou-geo-domain` artifact and its own parent no longer requires the old workspace path.
4. A fresh runner with an empty Maven local repository can resolve all parent, BOM and dependency artifacts.
5. `mvn -B -ntp verify` succeeds for the complete Mobility reactor.
6. The PostgreSQL wallet integration profile remains explicit/opt-in until its database fixture and reactive Vert.x test context are reliable. A default unit-test pass must not be reported as PostgreSQL integration verification.
7. CI records the exact Maven command, JDK version and test result.

## Next implementation sequence

| Order | Work | Exit evidence |
|---|---|---|
| M1a | Align Mobility root parent and BOM with Core's published shared build artifacts | Effective POM resolves in a clean local repository |
| M1b | Align and publish Geo's domain artifact using the same shared build contract | Geo clean-room build and published artifact resolution |
| M1c | Add Mobility CI with GitHub Packages read access and a clean Maven repository | Full reactor `verify` green on pull requests |
| M1d | Generate and review the effective dependency graph; remove accidental platform/runtime leakage from domain modules | Reproducible dependency report and architecture checks |

M1a/M1b must be coordinated with the Core and Geo repositories. Do not paper over missing artifacts with copied source, committed Maven settings, a machine-specific relative path, or a workflow that silently skips unresolved modules.
