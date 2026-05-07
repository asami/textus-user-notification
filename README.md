# textus-user-notification

Textus user notification component.

This project was scaffolded with:

```bash
cozy car-sbt-project --save=. --style=car --overwrite-project-files
```

The executable model lives at `src/main/cozy/user-notification.cml`.

## Development

```bash
sbt --batch compile
sbt --batch test
```

`sbt compile` delegates model generation to `cozy` and writes generated Scala sources under `target/scala-3.3.7/src_managed`.

## Initial Scope

- `Notification`: user-addressed message records.
- `NotificationDeliveryAttempt`: delivery attempt tracking for external or in-app channels.
- `NotificationPreference`: per-user channel/type preferences.
