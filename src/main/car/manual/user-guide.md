# Textus User Notification User Guide

## Purpose

Textus User Notification provides an inbox and delivery-tracking component for
standalone and multi-user Textus applications. Producers create notifications;
recipients read or dismiss their own messages; delivery workers record attempts;
and preference clients manage channel choices.

## Deploy the Component

1. Include the `textus-user-notification` CAR in the subsystem assembly.
2. Bind its application datastore to persistent storage.
3. Configure an in-app provider and any external email, SMS, or push providers.
4. Connect the assembly's notification SPI or call the public component
   operations from an authorized producer.
5. Verify generated CNCF help or OpenAPI before integrating a transport client.

Standalone mode can use a stable local subject for its inbox. Multi-user mode
must provide the authenticated account subject through CNCF
`ExecutionContext`.

## First Successful Flow

Verify the in-app path before enabling an external delivery provider:

1. Start the assembly with a persistent application datastore and an
   authenticated test subject.
2. Call `Notification.createNotification` with a direct audience,
   `recipientUserId`, `notificationType`, `channel`, `title`, `body`, and
   `status` as declared by the generated schema.
3. Call `Notification.searchMyNotifications` under the recipient's execution
   context and confirm that the new notification is visible.
4. Call `Notification.markNotificationRead` with the notification `id` and
   verify that the current recipient's state changes.
5. Call `Notification.getNotificationSummary` and confirm the unread count is
   updated.

Discover the exact transport contract with
`cncf command meta.help org.simplemodeling.textus.UserNotification --format yaml`
and `/openapi.json`. This guide is served canonically at
`/man/org.simplemodeling.textus.UserNotification`; the legacy
`/man/textus-user-notification` path remains a compatibility alias.

## Create a Notification

Call `Notification.createNotification` with the declared message and audience
fields. Select a canonical notification type and channel configured by the
deployment. For retried business events, provide a stable `dedupeKey` on each
direct recipient delivery. An authorized replay with identical business input
returns the original notification ID. Different input under the same publisher,
recipient, and key is a conflict. Changes to delivery status do not change the
event identity. Supply a dedupe key through `Notification.createNotification` or
the notification provider. Generic Entity write operations reject a supplied
dedupe key. An older matching row without a verified publisher binding also
causes a conflict.

Send to each resolved recipient separately when requesting deduplication.
Unkeyed broadcast and multicast entries remain available as shared inbox
messages under the consuming assembly's existing authorization policy.
A direct submission to another account requires publisher authority. An
authenticated subject can submit a direct notification to itself.
The server reserves the metadata keys `textusDeliveryReceipt` and
`textusDeliveryScope`. A keyed reservation retains this receipt and its
recipient identity. The authenticated recipient can open that notification in
their inbox when the subject belongs to the selected UserAccount provider or
standalone local identity in the same tenant and organization boundary. Lifecycle updates
remain available. The generated Entity operations reject replacement and
physical deletion of these reservations.

`title` and `body` are locale-aware values. A plain string is the single-locale
form. A structured value may carry multiple locale entries, and each body entry
must contain 1 through 8192 characters. Recipient-facing operations select the
effective body using the CNCF execution locale without deleting the other
stored locale entries.

Use an action URL only for an application route the recipient is authorized to
open. It accepts an application-relative URI such as `/web/tasks/123` or an
absolute URI. Do not place credentials, tokens, or sensitive query parameters
in the URI. Keep optional metadata bounded and avoid duplicating the source
aggregate or task record.

## Read the Inbox

Recipient clients should use:

- `searchMyNotifications` to render the current user's inbox;
- `getMyNotification` to open one visible notification;
- `markNotificationRead` when the user views it;
- `dismissNotification` when the user removes it from the active inbox;
- `markAllMyNotificationsRead` for the corresponding bulk action.

These operations use the authenticated principal. Do not build an ordinary
user inbox from administrative `searchNotifications` results.

The component-owned inbox is available at `/web/notifications`. It uses the
recipient-scoped operations above and provides unread/all views, notification
detail, mark-all-read, dismiss, action links, and a link to the notification
preference operation. Consuming applications should link to this page and use
the CNCF notification page-context badge instead of duplicating inbox records
or unread counts in application JavaScript.

In standalone mode the page-context query uses the authenticated stable local
subject even when there is no browser session cookie. In multi-user mode it
uses the authenticated account session.

## Deliver Through External Channels

The component records delivery state but the configured provider performs the
external send. For each attempt:

1. load the notification and evaluate the recipient preference;
2. submit through the selected provider;
3. call `createDeliveryAttempt` with the attempt number and result;
4. retain the provider message identifier on success;
5. retain bounded error code and message details on failure.

Retries must follow deployment policy and provider rate limits. A failed
external delivery does not require deleting the in-app notification.

## Manage Preferences

Use `createNotificationPreference` to set a user's enabled state for one
notification type and channel. Submitting the same user, type, and channel again
updates the existing preference instead of creating a duplicate. Optional
quiet-hours endpoints use ISO local-time text such as `22:00` and are interpreted
in the preference time zone. A start before the end defines a same-day interval;
a start after the end crosses midnight. Equal endpoints, or an incomplete pair,
currently mean that no quiet interval is applied. Locale and time-zone values
use the formats published by generated Help and OpenAPI and remain subject to
the deployment's allowed-value policy.

Before sending an external notification, search the relevant preferences and
apply the explicit notification policy. Required notices and in-app retention
rules must be documented by the consuming application rather than silently
overriding user choices.

## Administrative Use

Authorized operators may use `getNotification`, `searchNotifications`,
`getNotificationSummary`, and `searchDeliveryAttempts` for diagnosis and
operations. Restrict these surfaces because messages, audiences, provider
errors, and metadata can contain personal or internal information.

## Operational Checks

Before production use, verify:

- inbox and delivery records survive a runtime restart;
- one recipient cannot read or mutate another recipient's state;
- ordinary users cannot invoke administrative searches;
- retries do not create duplicate user-visible messages;
- preference and quiet-hours policy is applied before external delivery;
- logs redact message content and personal/provider identifiers as required;
- retention and deletion procedures cover shared notifications and per-user
  state consistently.

Exact fields and automatic REST paths are versioned with the CAR. Use CNCF
runtime help and OpenAPI projections instead of hard-coding undocumented
transport details.

## Troubleshooting

- **A notification is created but absent from the inbox:** verify the audience
  kind, recipient subject identifier, lifecycle status, and authenticated
  subject used by `searchMyNotifications`.
- **One user's read state affects another user:** confirm that clients call the
  recipient-scoped operations and do not mutate generated notification entities
  directly.
- **External delivery does not occur:** this CAR records delivery state; verify
  that a delivery worker/provider is assembled and that it records attempts
  through `createDeliveryAttempt`.
- **Retries create duplicates:** use a stable `dedupeKey` for one business
  event and verify producer/provider idempotency policy.
- **Quiet hours appear incorrect:** check the preference time zone, canonical
  quiet-hours format, and the policy applied by the delivery worker.
- **Notifications disappear after restart:** replace in-memory storage with a
  durable application datastore binding.
- **Administrative searches are denied:** verify operator authority instead of
  weakening the recipient-scoped security boundary.
