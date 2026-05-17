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

## 配備フロー

`textus-user-notification` を配布用 CAR として登録する場合は、release 版の
version を `build.sbt` に設定する。現在の正式版は以下。

```scala
version := "0.1.0"
```

Git に登録するコンポーネント情報は `project.yaml` で管理する。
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

ローカル出力先は Git 管理外の `.cozy/config.yaml` に置く。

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
