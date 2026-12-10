# Mobility dependency and ownership boundaries

This document makes the intended integration seams explicit. It complements the detailed source audit in [GAPS.md](GAPS.md); it does not claim that every integration is already wired or verified.

## Capability ownership

| Concern | Authoritative owner | Mobility responsibility |
|---|---|---|
| Ride request, quote acceptance, offers, pickup PIN/geofence, trip state, cancellation, trace, sharing, chat, ratings and SOS | Mobility | Own the ride aggregate and trip-specific policies |
| Driver credentials, identity, tenant membership and authorization | Numou Identity/Security | Consume trusted principal and policy decisions |
| Driver workforce/employment profile and general personnel records | Numou Workforce | Keep only a Mobility driver projection/reference and ride eligibility |
| General vehicle master, maintenance and fleet assignment | Numou Fleet | Reference fleet/vehicle identity; own only ride-specific availability/eligibility |
| Generic location/geometry primitives | Numou Geo | Use shared points, distance, bounds and geometry; own matching/geofence policy |
| Fare calculation, surge, promo application and cancellation allocation | Mobility Pricing | Preserve transportation tariff semantics and fare snapshots |
| External payment collection and provider callbacks | Numou Finance Payment | Integrate through an explicit port; retain ride-specific wallet invariants until compatible |
| General ledger, tax and financial reporting | Numou Finance/Accounting | Publish settlement facts through a versioned integration contract |
| Operational notifications and delivery channels | Numou Messaging/Notification | Own ride notification intent, urgency and templates; delegate delivery |
| KYC document storage and retention | Numou Document | Own onboarding decision state and eligibility; delegate file storage |
| Routing, maps, geocoding and traffic-aware ETA | Provider adapter behind Mobility routing port or shared maps capability | Own routing requirements and fallback policy, not vendor SDK coupling |
| Event transport, outbox/inbox and retry infrastructure | Numou Reliability/Foundation | Publish/consume versioned Mobility events and enforce idempotent handlers |

## Required integration contracts

Each cross-capability integration should document:

1. **Identity:** stable external identifier, owning capability and lifecycle/deletion behavior.
2. **Tenant context:** trusted tenant propagation and authorization at the receiving boundary.
3. **Idempotency:** key scope, retention, duplicate response and conflict semantics.
4. **Failure model:** timeout, retryability, backoff, dead-letter/reconciliation and operator recovery.
5. **Versioning:** event/API schema version, compatibility window and rollout order.
6. **Data minimization:** only the fields required by the receiving capability; avoid copying personal or location data into events.
7. **Observability:** correlation/causation identifiers and bounded-cardinality metrics without tenant/user IDs as metric labels.

## Specific non-equivalences to preserve

- A ride is not a generic reservation: a ride request may be quoted, dispatched, offered to multiple drivers, accepted, picked up and actively tracked. Do not collapse this lifecycle into a generic reservation status.
- Driver online/eligible-to-accept is not the same as employment status or vehicle maintenance availability.
- A ride operational wallet is not a payment gateway or a general ledger. Holds, captures, cash collection, debt, platform allocation and payout reconciliation require their own invariants.
- Straight-line distance is not a production traffic-aware ETA. Keep a routing port and make provider/fallback quality explicit.
- Driver location is sensitive, high-volume, ephemeral operational data. It must not become a generic profile attribute or be copied indiscriminately into durable business events.

## Extraction rule

Extract a shared capability only when at least two real consumers require the same semantics and lifecycle, and contract tests demonstrate compatibility. Similar names or duplicated helper methods alone are insufficient evidence.
