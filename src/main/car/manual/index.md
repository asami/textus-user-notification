# Textus User Notification Reference Manual

## Component Contract

`UserNotification` owns notification messages, recipient read/dismiss state,
delivery attempts, and per-user notification preferences. It references Textus
user-account subjects by identifier but does not own authentication, account
profiles, or application business events.

The component exposes three services:

- `Notification`: create notifications and provide recipient or administrative
  read operations.
- `Delivery`: record and inspect delivery attempts.
- `Preference`: store and query per-user channel preferences.

Consuming components publish notification intent through these operations or a
configured CNCF notification SPI. They must not write notification tables
directly.

## Domain Model

`Notification` stores the shared message, audience description, notification
type, channel, priority, lifecycle status, action URL, and source metadata.
Multicast and broadcast messages remain single shared records.

The action URL uses the CML `uri` contract because it may be either an
application-relative route such as `/web/notifications` or an absolute URI.
Malformed URI syntax is rejected at the generated input boundary.

`NotificationUserState` stores one recipient's read and dismissed timestamps.
This keeps per-user state separate from the shared notification and prevents a
single recipient action from mutating another recipient's inbox state.

`NotificationDeliveryAttempt` records one attempt through a delivery channel,
including provider identity, attempt number, completion state, provider message
identifier, and structured error details.

`NotificationPreference` records whether a user enables a notification type on
a channel and carries optional quiet-hours, locale, and time-zone settings.
Quiet-hour endpoints use the CML `localtime` contract and ISO local-time text.
When both endpoints are present, an earlier start defines a same-day interval,
a later start defines an interval crossing midnight, and equal endpoints disable
the quiet interval. The preference time zone supplies the local clock. A missing
endpoint currently means that no quiet interval is applied.

Audience kind, channel, and priority use closed CML powertypes. Their canonical
values are published by generated Help and OpenAPI; clients must not invent
values outside those vocabularies. Notification type, lifecycle status,
account subject identifiers, and provider identifiers remain distinct domain
contracts. The deployment selects delivery providers independently from the
closed channel vocabulary.

## Notification Service

- `createNotification`: creates a direct, multicast, or broadcast notification.
- `getNotification`: reads one notification under administrative authority.
- `searchNotifications`: searches notification records under administrative
  authority.
- `getNotificationSummary`: returns aggregate notification counts.
- `searchMyNotifications`: searches notifications visible to the current CNCF
  principal.
- `getMyNotification`: reads one notification only when visible to the current
  principal.
- `markNotificationRead`: records recipient read state.
- `dismissNotification`: records recipient dismissal state.
- `markAllMyNotificationsRead`: marks the current principal's visible inbox as
  read according to the operation filters.

The `My` operations derive recipient scope from `ExecutionContext`. A client
must not substitute a request parameter for the authenticated subject.

## Delivery Service

- `createDeliveryAttempt`: records one provider delivery attempt.
- `searchDeliveryAttempts`: searches delivery records by the declared filters.

A delivery worker owns actual provider communication. It records success or a
structured failure through this service. Provider failures do not alter
recipient identity or silently remove the original notification.

## Preference Service

- `createNotificationPreference`: idempotently sets the preference identified by
  user, channel, and notification type.
- `searchNotificationPreferences`: reads preferences through the declared
  filters.

The operation updates the existing preference when the same user, channel, and
notification type are submitted again. The recipient may manage only their own
preference; an authorized manager may manage another recipient's preference.
The operation performs that subject check before its internal entity upsert.

Preference evaluation belongs before external delivery. In-app inbox retention
and legally required notices may have deployment-specific rules that override
ordinary opt-out behavior; those rules must be explicit in the consuming
assembly or notification policy.

## Audience and Security

Direct notifications identify one account subject. Multicast and broadcast
notifications describe an audience and derive per-user state separately.
Administrative reads and delivery inspection require privileged authority.
Recipient reads and mutations are scoped to the authenticated principal.

Notification bodies and metadata can contain personal or internal information.
Deployments must apply appropriate transport security, log redaction, retention,
and deletion policy. Credentials and authentication tokens do not belong in a
notification body, action URL, deduplication key, or metadata field.

The notification body uses canonical locale-aware CML `text`. Plain input and
structured multi-locale input share one `I18nText` contract, with 1 through
8192 characters allowed independently in each locale entry. Display projection
uses the execution locale and does not collapse the stored locale set.

## Idempotency and Delivery

Use `dedupeKey` when a producer can retry the same business event. The key must
be stable for that event and distinct from unrelated notifications. Delivery
workers should also make provider submission idempotent where the external
provider supports it and retain provider message identifiers for diagnosis.

The notification record and its delivery attempts are separate facts. A queued
or persisted in-app notification may exist even when an external email, SMS, or
push attempt fails.

## Persistence and Integration

The component uses its configured CNCF application datastore. Both standalone
and multi-user deployments require persistent storage when notifications must
survive restarts. A consuming assembly selects the required notification and
delivery providers through CNCF configuration.

The authoritative request fields, multiplicities, and automatic REST paths are
projected from the packaged CML by CNCF help and OpenAPI. Use those projections
for transport integration; this manual defines behavior and ownership rather
than duplicating generated schemas.

The recipient-facing Web inbox is `/web/notifications`. It owns read, dismiss,
mark-all-read, action-link, and preference navigation. Applications may embed
the CNCF notification page-context values for their header badge, but must not
copy notification records or user-state persistence into the consuming CAR.

## Runtime Configuration

The consuming assembly must provide:

- a durable CNCF application datastore when inbox or delivery history must
  survive restarts;
- a stable local subject in standalone mode, or authenticated account subjects
  in multi-user mode;
- producer and operator authorization policy;
- selected delivery providers and their retry/rate-limit policy;
- canonical notification type, channel, locale, and time-zone values;
- retention, redaction, and quiet-hours policy.

Provider credentials belong to the selected provider configuration and must not
be copied into notification records or operation payloads.

## Failure Contract and Limitations

Notification creation, recipient-state mutation, preference persistence, and
delivery-attempt recording fail without silently changing another recipient's
state. Clients should retry only with a stable deduplication key or another
operation-specific idempotency strategy.

This CAR records inbox and delivery facts; it is not itself an email, SMS, or
push transport. It does not resolve arbitrary audience queries, own account
authentication, or define application-specific mandatory-notice policy. A
configured worker/provider and the consuming application remain responsible for
those decisions.

## Discovery and Versioning

Use the standard runtime surfaces after assembly startup:

- `cncf command meta.help org.simplemodeling.textus.UserNotification --format yaml`;
- `/help/org.simplemodeling.textus.UserNotification`;
- `/man/org.simplemodeling.textus.UserNotification`;
- `/openapi.json`;
- `/mcp` when MCP is enabled.

The legacy `/help/textus-user-notification` and
`/man/textus-user-notification` paths remain compatibility aliases.

Pin the CAR version in the assembly. Operation payloads and generated automatic
REST routes follow the packaged CML and may change between incompatible CAR
versions.
