/*
 * @since   Dec. 28, 2026
 * @version Dec. 28, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.usernotification

import java.nio.file.{Files, Path}
import java.sql.{Connection, DriverManager}
import java.time.Instant
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.model.datatype.{EntityCollectionId, EntityId}
import org.simplemodeling.textus.usernotification.entity.{Notification, NotificationUserState}
import scala.jdk.CollectionConverters.*
import scala.util.Using

final class UserNotificationDatabaseUpgradeSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _account_collection = EntityCollectionId("major", "minor", "user_account")
  private val _created_at = Instant.parse("2026-07-01T08:00:00Z")
  private val _updated_at = _created_at.plusSeconds(30)
  private val _read_at = _created_at.plusSeconds(20)
  private val _valid_principal = "923018e2d4730efe6bb3184a99577111"
  private val _valid_owner = s"id_$_valid_principal"
  private val _ambiguous_principal = "7Principal"
  private val _ambiguous_owner = s"id_$_ambiguous_principal"

  "User Notification database upgrade" should {
    "preserve source and row identity while binding only verified owners idempotently" in {
      Given("an old notification snapshot and paired accounts with one exact and one ambiguous owner")
      val root = Files.createTempDirectory("user-notification-upgrade-spec")
      try {
        val source = root.resolve("notification-060.db")
        val accounts = root.resolve("user-account.db")
        val first = root.resolve("notification-061.db")
        val second = root.resolve("notification-061-second.db")
        val notice = _id(Notification.collectionId, _created_at.plusSeconds(60), "notice")
        val ambiguous = _id(Notification.collectionId, _created_at.plusSeconds(70), "ambiguous")
        val state = _id(NotificationUserState.collectionId, _created_at.plusSeconds(80), "read")
        _create_notification_snapshot(source, notice, ambiguous, state)
        _create_account_snapshot(accounts)
        val sourcebytes = Files.readAllBytes(source)

        When("the source is upgraded with exact-owner binding and the result is upgraded again")
        val firstresult = UserNotificationDatabaseUpgrade.upgradeWithUserAccounts(
          source, first, accounts, "textus-user-account"
        )
        val secondresult = UserNotificationDatabaseUpgrade.upgradeWithUserAccounts(
          first, second, accounts, "textus-user-account"
        )

        Then("the source is untouched and the first upgrade preserves IDs and audit/read timestamps")
        Files.readAllBytes(source) should contain theSameElementsInOrderAs sourcebytes
        firstresult shouldBe UserNotificationDatabaseUpgrade.Result(
          rewrittenRows = 3,
          boundOwners = 2,
          alreadyBoundOwners = 0,
          unmatchedOwners = 1
        )
        val upgradednotice = _row(first, "notification", notice.print)
        upgradednotice("id") shouldBe notice.print
        upgradednotice("created_at") shouldBe _created_at.toString
        upgradednotice("updated_at") shouldBe _updated_at.toString
        upgradednotice("owner_id") shouldBe _valid_owner
        upgradednotice("cncf_owner_reference_v1") should include (s"\"principalId\":\"$_valid_principal\"")
        val upgradedstate = _row(first, "notification_user_state", state.print)
        upgradedstate("id") shouldBe state.print
        upgradedstate("readAt") shouldBe _read_at.toString
        upgradedstate("created_at") shouldBe _created_at.toString
        upgradedstate("updated_at") shouldBe _updated_at.toString
        upgradedstate("cncf_owner_reference_v1") should include (s"\"principalId\":\"$_valid_principal\"")
        _row(first, "notification", ambiguous.print) should not contain key ("cncf_owner_reference_v1")

        And("the second upgrade changes no rows and has the same complete persisted contents")
        secondresult shouldBe UserNotificationDatabaseUpgrade.Result(
          rewrittenRows = 0,
          boundOwners = 0,
          alreadyBoundOwners = 2,
          unmatchedOwners = 1
        )
        _database_rows(second) shouldBe _database_rows(first)
      } finally {
        _delete_tree(root)
      }
    }
  }

  private def _create_notification_snapshot(
    path: Path,
    notice: EntityId,
    ambiguous: EntityId,
    state: EntityId
  ): Unit =
    Using.resource(DriverManager.getConnection(s"jdbc:sqlite:$path")) { connection =>
      Using.resource(connection.createStatement()) { statement =>
        statement.executeUpdate(
          """CREATE TABLE notification (
            |id TEXT PRIMARY KEY, updated_by TEXT, aliveness INTEGER, notificationType TEXT,
            |status TEXT, created_at TEXT, title TEXT, updated_at TEXT, dedupeKey TEXT,
            |created_by TEXT, group_id TEXT, body TEXT, name TEXT, channel TEXT,
            |activationStatus INTEGER, trace_id TEXT, permission TEXT, correlation_id TEXT,
            |post_status INTEGER, owner_id TEXT, short_id TEXT, privilege_id TEXT,
            |recipientUserId TEXT, revision INTEGER, deletedAt TEXT
            |)""".stripMargin
        )
        statement.executeUpdate(
          """CREATE TABLE notification_user_state (
            |id TEXT PRIMARY KEY, userAccountId TEXT, name TEXT, updated_by TEXT,
            |notificationId TEXT, aliveness INTEGER, privilege_id TEXT, readAt TEXT,
            |created_at TEXT, updated_at TEXT, created_by TEXT, group_id TEXT,
            |activationStatus INTEGER, trace_id TEXT, permission TEXT, correlation_id TEXT,
            |post_status INTEGER, owner_id TEXT, short_id TEXT, revision INTEGER
            |)""".stripMargin
        )
      }
      _insert_notification(connection, notice, _valid_principal, _valid_owner)
      _insert_notification(connection, ambiguous, _ambiguous_principal, _ambiguous_owner)
      _insert_state(connection, state, notice, _valid_principal, _valid_owner)
    }

  private def _create_account_snapshot(path: Path): Unit =
    Using.resource(DriverManager.getConnection(s"jdbc:sqlite:$path")) { connection =>
      Using.resource(connection.createStatement())(_.executeUpdate("CREATE TABLE user_account (id TEXT PRIMARY KEY)"))
      Using.resource(connection.prepareStatement("INSERT INTO user_account (id) VALUES (?)")) { insert =>
        Vector(
          _id(_account_collection, _created_at, _valid_principal),
          _id(_account_collection, _created_at, _ambiguous_principal),
          _id(_account_collection, _created_at, _ambiguous_owner)
        ).foreach { id =>
          insert.setString(1, id.print)
          insert.executeUpdate()
        }
      }
    }

  private def _insert_notification(
    connection: Connection,
    id: EntityId,
    principal: String,
    owner: String
  ): Unit = {
    val sql =
      """INSERT INTO notification (
        |id, updated_by, aliveness, notificationType, status, created_at, title,
        |updated_at, dedupeKey, created_by, group_id, body, name, channel,
        |activationStatus, trace_id, permission, correlation_id, post_status,
        |owner_id, short_id, privilege_id, recipientUserId, revision
        |) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, 1, ?, ?, ?, ?, 1)""".stripMargin
    Using.resource(connection.prepareStatement(sql)) { insert =>
      val values = Vector(
        id.print, owner, "artscene.compat.notification", "Queued", _created_at.toString,
        "Persisted notification", _updated_at.toString, s"fixture.${id.entropy.getOrElse("notice")}",
        owner, owner, "Upgrade fixture", principal, "in_app", "fixture-trace",
        "{\"owner\":{\"read\":true,\"write\":true,\"execute\":false}}",
        "fixture-correlation", owner, id.entropy.getOrElse("notice"), owner, principal
      )
      values.zipWithIndex.foreach { case (value, index) => insert.setString(index + 1, value) }
      insert.executeUpdate() shouldBe 1
    }
  }

  private def _insert_state(
    connection: Connection,
    id: EntityId,
    notice: EntityId,
    principal: String,
    owner: String
  ): Unit = {
    val sql =
      """INSERT INTO notification_user_state (
        |id, userAccountId, name, updated_by, notificationId, aliveness,
        |privilege_id, readAt, created_at, updated_at, created_by, group_id,
        |activationStatus, trace_id, permission, correlation_id, post_status,
        |owner_id, short_id, revision
        |) VALUES (?, ?, ?, ?, ?, 1, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, 1, ?, ?, 1)""".stripMargin
    Using.resource(connection.prepareStatement(sql)) { insert =>
      val values = Vector(
        id.print, principal, principal, owner, notice.print, owner, _read_at.toString,
        _created_at.toString, _updated_at.toString, owner, owner, "fixture-trace",
        "{\"owner\":{\"read\":true,\"write\":true,\"execute\":false}}",
        "fixture-correlation", owner, id.entropy.getOrElse("read")
      )
      values.zipWithIndex.foreach { case (value, index) => insert.setString(index + 1, value) }
      insert.executeUpdate() shouldBe 1
    }
  }

  private def _row(path: Path, table: String, id: String): Map[String, String] =
    Using.resource(DriverManager.getConnection(s"jdbc:sqlite:$path")) { connection =>
      Using.resource(connection.prepareStatement(s"SELECT * FROM \"$table\" WHERE id = ?")) { select =>
        select.setString(1, id)
        Using.resource(select.executeQuery()) { rows =>
          rows.next() shouldBe true
          val metadata = rows.getMetaData
          (1 to metadata.getColumnCount).flatMap { index =>
            Option(rows.getObject(index)).map(value => metadata.getColumnLabel(index) -> value.toString)
          }.toMap
        }
      }
    }

  private def _database_rows(path: Path): Map[String, Vector[Vector[Option[String]]]] =
    Using.resource(DriverManager.getConnection(s"jdbc:sqlite:$path")) { connection =>
      Vector("notification", "notification_user_state").map { table =>
        val rows = Using.resource(connection.createStatement()) { statement =>
          Using.resource(statement.executeQuery(s"SELECT * FROM \"$table\" ORDER BY id")) { result =>
            val metadata = result.getMetaData
            val columns = (1 to metadata.getColumnCount).toVector
            Iterator.continually(result.next()).takeWhile(identity).map { _ =>
              columns.map(index => Option(result.getObject(index)).map(_.toString))
            }.toVector
          }
        }
        table -> rows
      }.toMap
    }

  private def _id(collection: EntityCollectionId, time: Instant, entropy: String): EntityId =
    EntityId.restore(collection.major, collection.minor, collection, time, entropy).TAKE

  private def _delete_tree(root: Path): Unit =
    if (Files.exists(root))
      Using.resource(Files.walk(root)) { paths =>
        paths.iterator().asScala.toVector.sortBy(_.getNameCount).reverse.foreach(Files.deleteIfExists)
      }
}
