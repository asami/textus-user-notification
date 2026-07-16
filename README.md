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

## Development Server

Use the installed `cncf` launcher by default:

```bash
scripts/run-server.sh
```

When the launcher itself is under development as an sbt project, point
`CNCF_LAUNCHER_DEV_DIR` at that checkout:

```bash
CNCF_LAUNCHER_DEV_DIR=<cncf-launcher-checkout> \
scripts/run-server.sh
```

If the launcher project provides an executable wrapper, `CNCF_LAUNCHER_CMD`
can still point at that command.

When a local CNCF runtime checkout is needed, put it in Git-ignored
`.cncf/launcher.yaml`:

```yaml
runtime:
  dev-dir: /path/to/cloud-native-component-framework
```

The component repository does not resolve the CNCF runtime version or assemble
the runtime classpath during standard server startup. That belongs to the
`cncf` launcher and launcher configuration. Keep Git-managed launcher settings
in `conf/cncf/launcher.yaml` and CNCF runtime settings in
`conf/cncf/config.yaml`; use `.cncf/launcher.yaml` and `.cncf/config.yaml` for
local overrides.

## Initial Scope

- `Notification`: user-addressed message records.
- `NotificationDeliveryAttempt`: delivery attempt tracking for external or in-app channels.
- `NotificationPreference`: per-user channel/type preferences.

## 配備フロー

公開済み stable は `0.1.1`。Phase 16 は生成sourceとcontractを意図的に
変更するため、互換adapterを追加せず次のbreaking development versionを使う。

```scala
version := "0.6.0-SNAPSHOT"
```

`build.sbt` と `project.yaml` の component version は同じ値にする。
配布時はCAR publish workflowでrelease版へ変更し、生成される
`component-descriptor.json` にも同じversionが入ることを検証する。

Git に登録するコンポーネント情報は `project.yaml` で管理する。
Git管理する Cozy operation defaults は `conf/cozy/config.yaml` に置き、
`.cozy/config.yaml` は個人環境のローカルパスだけを置く。

```yaml
project:
  name: textus-user-notification
  title: Textus User Notification Component
  kind: car
  path: components/textus/user-notification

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

共通のローカル出力方針は `conf/cozy/config.yaml`、個人環境のローカル出力先は
Git 管理外の `.cozy/config.yaml` に置く。

```yaml
publication:
  output: /Users/asami/src/dev2025/simplemodeling-org/src/main/publication

warehouse:
  repository: /Users/asami/src/maven-repository
```

配備時の標準手順:

```bash
sbt test
sbt cozyBuildCAR
sbt cozyDistributeCAR
sbt cozyPublishProject
sbt cozyIndexWarehouse
```

`cozyDistributeCAR` は CNCF が component repository として参照する CAR を
以下の形で配置する。

```text
/Users/asami/src/maven-repository/repository/car/textus-user-notification/<version>/textus-user-notification-<version>.car
```

CAR はデフォルトで依存ライブラリを同梱しない。`textus-user-notification`
の CAR は `component/main.jar`、`config/`、`web/` を中心に構成し、実行時の
Scala/CNCF/HTTP/DB driver 等は CNCF サーバー側の runtime classpath から供給する。
コンポーネント固有の追加ライブラリが必要な場合は、CAR に jar を同梱せず、
`project.yaml` の `packaging.car.dependencies.shared` または
`packaging.car.dependencies.local` に Maven coordinate を定義する。
Maven repository で公開できない商用・社内・一時 jar は例外として CAR の `lib/`
に配置できる。

`cozyPublishProject` と `cozyIndexWarehouse` は SimpleModeling.org で
コンポーネント情報と配布 artifact 情報を公開するための source を更新する。
