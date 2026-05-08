# Notification Web Admin

`textus-user-notification` exposes an operator-facing Static Form admin page at
`/web/textus-user-notification/admin/notifications` through
`WebDescriptor.admin.pages`. The page is declared with
`audience: application`, so CNCF Application Admin (`/web/admin`) can gather it
as an application-operator entry when this component is deployed.

This page is an operational navigation surface. It links to existing search
operations and generic Entity admin list/detail pages for Notification,
NotificationDeliveryAttempt, NotificationPreference, and NotificationUserState.
It is separate from the user-facing inbox at `/web/notifications` and from
System Admin (`/web/system/admin`) runtime diagnostics.

The admin page does not own notification delivery behavior, user read state, or
custom CRUD semantics. Those remain in the domain operations and CNCF generic
admin surfaces.
