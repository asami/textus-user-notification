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

`sbt compile` delegates model generation to `cozy` and writes generated Scala sources under `target/scala-3.3.8/src_managed`.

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

公開済み stable は `0.6.0`。開発中の `0.6.1-SNAPSHOT` は、CNCF 0.5.11、
SimpleModeling Model 0.2.3、Cozy 0.3.9、Scala 3.3.8 を使う。Cozy 0.3.9 の
生成経路は公開済み SimpleModeler 1.1.32 を使用する。

### 旧 SQLite データの移行

同じ環境で取得した通知 0.6.0 と User Account の SQLite スナップショットを使う。
User Account の正規 ID を読み取り専用で読み、旧行の所有者・作成者・通知先または
既読アカウントと一致したときだけ、移行先に認証元付きの所有者参照を保存する。
旧所有者表記が複数のアカウントに対応する場合や記録が一致しない場合は、照合できなかった
件数を出す。移行は別ファイルへ書き、通知・設定・既読の ID と既読時刻を引き継ぐ。

`--authentication-binding` には移行先サブシステムで実際に選択される User Account の
認証バインディング名を指定する。

```bash
sbt --batch \
  'Test / runMain org.simplemodeling.textus.usernotification.UserNotificationDatabaseUpgrade legacy.db upgraded.db --user-accounts user-account-snapshot.db --authentication-binding textus-user-account'
```

スタンドアロンでは通知DBの元ファイルと移行先の2引数を指定する。
マルチユーザーの移行先では通知と既読状態のコレクションを SQLite の厳密な所有者参照に設定する。

```yaml
textus.component.org.simplemodeling.textus.user-notification.datastore.sqlite.exact-owner-collections: "entity:major.minor.notification,entity:major.minor.notification_user_state"
```

### CAR の構成と配備

`build.sbt` は `project.yaml` のコンポーネント版を参照する。配布時は CAR の
`component-descriptor.json` と ABI マニフェストにも同じ版が入ることを確認する。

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
/Users/asami/src/maven-repository/repository/car/org/simplemodeling/textus/textus-user-notification/<version>/textus-user-notification-<version>.car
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
