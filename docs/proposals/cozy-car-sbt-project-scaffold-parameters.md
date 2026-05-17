# Cozy `car-sbt-project` scaffold parameter proposal

## Purpose

`cozy car-sbt-project` is useful as a starting point for a CAR component project, but current scaffolding is still strongly tied to the built-in `Sample` / `Notice` example. For real component development, users must manually rewrite project metadata, package names, component factory wiring, web descriptors, and basic repository files.

This note proposes CLI parameters and scaffold fixes that would let Cozy generate a domain-specific, compiling SBT project directly.

## Current Command Surface

As of the local `cozy --help` output:

```bash
cozy car-sbt-project [model-file] --save=<dir> [--style=car|car-sar] [--no-project-files] [--overwrite-project-files]
```

Current behavior:

- If `model-file` is omitted, Cozy creates a sample model.
- `--style=car` creates a single CAR component project.
- `--style=car-sar` creates an application root with `component/` and `subsystem/`.
- Existing differing project files are written as `.bak` files unless overwrite flags are used.

## Observed Gaps

In `textus-user-notification`, the scaffold needed these manual changes after generation:

- Replace `Sample` component model with `UserNotification`.
- Replace package `domain` with `org.simplemodeling.textus.usernotification`.
- Replace SBT `organization`, `name`, `version`.
- Replace `cozyManifestMetadata` values.
- Move `domain.impl.ComponentFactory` to the target package.
- Rewrite `ComponentFactory` to refer to generated services from the model.
- Rewrite ServiceLoader class name.
- Rewrite `src/main/car/web/web.yaml` from notice-board sample routes to actual operation routes.
- Add `.gitignore`.
- Add README with Cozy generation and build commands.
- Add a basic ComponentFactory / ServiceLoader test.

## High-Priority Parameters

### `--component=<name>`

Sets the CML component name and generated component class stem.

Example:

```bash
--component=UserNotification
```

Expected output:

- CML: `## UserNotification`
- generated Scala: `UserNotificationComponent`
- factory references: `UserNotificationComponent.name`, `UserNotificationComponent.componentId`

### `--package=<package>`

Sets the CML `### PACKAGE`, source path, generated build metadata package, and custom factory package.

Example:

```bash
--package=org.simplemodeling.textus.usernotification
```

Expected output:

- CML package: `org.simplemodeling.textus.usernotification`
- custom factory package: `org.simplemodeling.textus.usernotification.impl`
- build version package: `org.simplemodeling.textus.usernotification.meta`
- ServiceLoader entry: `org.simplemodeling.textus.usernotification.impl.ComponentFactory`

### `--name=<artifact-name>`

Sets SBT project `name` and artifact metadata.

Example:

```bash
--name=textus-user-notification
```

Expected output:

- `name := "textus-user-notification"`
- `cozyManifestMetadata("component") = "textus-user-notification"`
- generated web operation prefix should use this component name when applicable

### `--organization=<organization>`

Sets SBT `organization`.

Example:

```bash
--organization=org.textus
```

Expected output:

```scala
organization := "org.textus"
```

### `--version=<version>`

Sets SBT initial `version`.

Example:

```bash
--version=0.1.0-SNAPSHOT
```

Expected output:

```scala
version := "0.1.0-SNAPSHOT"
```

### `--bounded-context=<name>` and `--domain=<name>`

Sets manifest metadata without hand-editing `build.sbt`.

Example:

```bash
--bounded-context=user-notification --domain=notification
```

Expected output:

```scala
cozyManifestMetadata ++= Map(
  "component" -> "textus-user-notification",
  "boundedContext" -> "user-notification",
  "domain" -> "notification"
)
```

## Model-Driven Parameters

### `--services=<csv>`

When no model file is provided, generate a domain-specific starter model with service names instead of the `Notice` sample.

Example:

```bash
--services=Notification,Delivery,Preference
```

Expected output:

- `# SERVICE ## Notification`
- `# SERVICE ## Delivery`
- `# SERVICE ## Preference`
- factory shared services:

```scala
Vector(
  UserNotificationComponent.NotificationService,
  UserNotificationComponent.DeliveryService,
  UserNotificationComponent.PreferenceService,
  UserNotificationComponent.AggregateService,
  UserNotificationComponent.ViewService,
  UserNotificationComponent.EntityService
)
```

### `--entities=<csv>`

When no model file is provided, generate starter entities and entity CRUD surfaces.

Example:

```bash
--entities=Notification,NotificationDeliveryAttempt,NotificationPreference
```

Expected output:

- CML entity shells for each entity.
- aggregate/view/entity service generation for each entity.
- web admin descriptors for each entity.

### `--operations=<spec>`

Optional compact operation declaration for generated starter CML.

Example:

```bash
--operations=Notification:createNotification:command:create:Notification,Notification:getNotification:query:load:Notification,Notification:searchNotifications:query:search:Notification
```

This is lower priority than `--component`, `--package`, and SBT metadata, but would reduce manual CML boilerplate for new components.

## Web Descriptor Parameters

### `--web=false|admin|forms`

Controls whether `src/main/car/web/web.yaml` is generated.

Suggested behavior:

- `false`: do not generate `web.yaml`.
- `admin`: generate protected admin routes for operations and entity admin metadata.
- `forms`: generate basic form definitions for command/search operations.

### `--web-expose-default=<public|protected|private>`

Sets default exposure for generated web operations.

Example:

```bash
--web=admin --web-expose-default=protected
```

## Repository Convenience Parameters

### `--gitignore`

Generate a minimal JVM/SBT `.gitignore`.

Recommended contents:

```gitignore
target/
.bsp/
.metals/
.scala-build/
.idea/
.DS_Store
```

### `--readme`

Generate a README using the selected component and package.

Recommended sections:

- component name
- scaffold command used
- model path
- build commands
- generated-source location

### `--tests`

Generate a minimal ComponentFactory / ServiceLoader test.

Expected coverage:

- bundle factory creates the primary component
- component name matches `--component`
- componentlets match selected style
- ServiceLoader file contains generated factory class

### `--project-yaml`

Generate Git-managed component registration metadata in `project.yaml`.

`.cozy/` should not be the place for information that must be committed to Git. It should stay local-only and contain machine-specific paths, cache configuration, and developer preferences.

Recommended split:

- `project.yaml`: component registration metadata, publication identity, packaging shape, artifact module names.
- `.cozy/config.yaml`: local absolute paths such as publication output directories, local warehouse repositories, and delegate project paths.

Example `project.yaml`:

```yaml
project:
  name: textus-user-notification
  title: Textus User Notification Component
  path: components/textus/user-notification
  kind: car

publication:
  source_manifest:
    enabled: false

packaging:
  kind: car
  car:
    source_dir: src/main/car

warehouse:
  repository_artifacts:
    include:
      - car
    modules:
      - textus-user-notification
```

Example local `.cozy/config.yaml`:

```yaml
generation:
  delegate:
    project_dir: /Users/asami/src/dev2025/cozy

publication:
  output: /Users/asami/src/dev2025/simplemodeling-org/src/main/publication

warehouse:
  repository: /Users/asami/src/maven-repository
```

When `--project-yaml` is enabled, generated `.gitignore` should include:

```gitignore
.cozy/
```

## Bug Fixes

### Fix invalid `build.sbt` delimiter in generated scaffold

Observed generated output used `}` instead of `)` for `cozyManifestMetadata ++= Map(...)`:

```scala
cozyManifestMetadata ++= Map(
  "component" -> "sample-component",
  "boundedContext" -> "default",
  "domain" -> "default"
},
```

Expected:

```scala
cozyManifestMetadata ++= Map(
  "component" -> "sample-component",
  "boundedContext" -> "default",
  "domain" -> "default"
),
```

Impact: generated project may fail to parse before users can compile, depending on whether this bug is still present in the generator version.

### Generate package-aware `BuildVersion.scala`

Current scaffold writes:

```scala
package domain.meta
```

For non-sample projects, this should be derived from `--package`:

```scala
package org.simplemodeling.textus.usernotification.meta
```

### Generate package-aware ServiceLoader registration

Current scaffold assumes:

```scala
domain.impl.ComponentFactory
```

For non-sample projects, this should be derived from `--package`:

```scala
org.simplemodeling.textus.usernotification.impl.ComponentFactory
```

### Avoid hard-coded `Sample` / `Notice` identifiers when project metadata is provided

If `--component`, `--services`, or `--entities` are provided, generated CML, Scala source paths, web descriptors, and README should consistently avoid sample identifiers.

## Suggested Minimal CLI

The smallest useful improvement would be:

```bash
cozy car-sbt-project \
  --save=. \
  --style=car \
  --component=UserNotification \
  --package=org.simplemodeling.textus.usernotification \
  --organization=org.textus \
  --name=textus-user-notification \
  --version=0.1.0-SNAPSHOT \
  --bounded-context=user-notification \
  --domain=notification \
  --project-yaml \
  --gitignore \
  --readme \
  --tests
```

This command should produce a compiling project without manual package, SBT metadata, ServiceLoader, committed project metadata, or basic repository edits.

## Optional Full Starter CLI

For domain-specific starter model generation:

```bash
cozy car-sbt-project \
  --save=. \
  --style=car \
  --component=UserNotification \
  --package=org.simplemodeling.textus.usernotification \
  --organization=org.textus \
  --name=textus-user-notification \
  --version=0.1.0-SNAPSHOT \
  --bounded-context=user-notification \
  --domain=notification \
  --services=Notification,Delivery,Preference \
  --entities=Notification,NotificationDeliveryAttempt,NotificationPreference \
  --web=admin \
  --web-expose-default=protected \
  --project-yaml \
  --gitignore \
  --readme \
  --tests
```

## Priority

1. Fix generated `build.sbt` syntax.
2. Add `--component`, `--package`, `--organization`, `--name`, `--version`.
3. Derive ServiceLoader and `BuildVersion.scala` from package/name parameters.
4. Add `--bounded-context` and `--domain`.
5. Add `--project-yaml` and keep `.cozy/` for local-only settings.
6. Add `.gitignore`, README, and basic test generation flags.
7. Add model-driven service/entity starter generation.
8. Add configurable web descriptor generation.
