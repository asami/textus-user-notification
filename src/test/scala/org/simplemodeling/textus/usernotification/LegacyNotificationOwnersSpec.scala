/*
 * @since   Dec. 28, 2026
 * @version Dec. 28, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.usernotification

import io.circe.syntax.*
import java.sql.DriverManager
import java.time.Instant
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.model.datatype.{EntityCollectionId, EntityId}
import org.simplemodeling.textus.usernotification.datatype.UserNotificationAccountSubjectId
import org.simplemodeling.textus.usernotification.entity.{Notification, NotificationUserState}
import scala.util.Using

final class LegacyNotificationOwnersSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private val _account_collection = EntityCollectionId("major", "minor", "user_account")
  private val _account_created = Instant.parse("2026-07-01T08:00:00Z")
  private val _notice_created = _account_created.plusSeconds(60)
  private val _principal = "7Principal"
  private val _legacy_owner = "id_7Principal"

  "Notification 0.6.0 owner migration" should {
    "match direct notifications and their read state to the exact account principal" in {
      Given("a paired User Account snapshot and old rows bearing the same owner and creator")
      val accounts = _index(_id(_account_collection, _account_created, _principal))
      val notice = _id(Notification.collectionId, _notice_created, "notice")
      val state = _id(NotificationUserState.collectionId, _notice_created, "read")

      When("the notification recipient and the read-state account are checked independently")
      val direct = accounts.find(Notification.collectionId, _record(notice, "recipientUserId", _principal, _legacy_owner))
      val read = accounts.find(NotificationUserState.collectionId, _record(state, "userAccountId", _principal, _legacy_owner))

      Then("the two row identities are bound to the same case-sensitive authenticated principal")
      direct shouldBe Some(LegacyNotificationOwners.Match(notice, _legacy_owner, _principal))
      read shouldBe Some(LegacyNotificationOwners.Match(state, _legacy_owner, _principal))
    }

    "leave rows with incomplete or contradictory ownership evidence unmatched" in {
      Given("a known account and notification rows with missing or conflicting evidence")
      val accounts = _index(_id(_account_collection, _account_created, _principal))
      val notice = _id(Notification.collectionId, _notice_created, "notice")
      val predating = _id(Notification.collectionId, _account_created.minusSeconds(1), "olderNotice")
      val rows = Vector(
        _record(notice, "recipientUserId", "other-account", _legacy_owner),
        _record(notice, "recipientUserId", "7principal", _legacy_owner),
        _record(notice, "recipientUserId", _principal, "different-creator"),
        _record(notice, "userAccountId", _principal, _legacy_owner),
        _record(predating, "recipientUserId", _principal, _legacy_owner),
        Record.dataAuto("id" -> notice.print, "recipientUserId" -> _principal,
          "owner_id" -> _legacy_owner, "created_by" -> _legacy_owner)
      )

      When("the rows are compared against the trusted account")
      val matches = rows.map(accounts.find(Notification.collectionId, _))

      Then("none receives an exact owner reference")
      matches.flatten shouldBe empty
    }

    "leave colliding legacy aliases unmatched even when the recipient matches one account" in {
      Given("a paired snapshot containing two principals that serialize to the same old owner value")
      val accounts = _index(
        _id(_account_collection, _account_created, _principal),
        _id(_account_collection, _account_created, _legacy_owner)
      )
      val notice = _id(Notification.collectionId, _notice_created, "notice")

      When("the legacy owner evidence is resolved")
      val result = accounts.find(Notification.collectionId, _record(notice, "recipientUserId", _principal, _legacy_owner))

      Then("an explicit notification recipient does not break the ownership tie")
      result shouldBe None
    }

    "reject a snapshot whose account identities are not canonical User Account IDs" in {
      Given("a different collection's entity ID in the account snapshot")
      val wrong = _id(Notification.collectionId, _notice_created, _principal)

      When("the snapshot is admitted as account evidence")
      val result = intercept[IllegalArgumentException] { _index(wrong) }

      Then("the snapshot cannot supply ownership evidence")
      result.getMessage should include ("noncanonical account identity")
    }
  }

  private def _id(collection: EntityCollectionId, time: Instant, entropy: String): EntityId =
    EntityId.restore(collection.major, collection.minor, collection, time, entropy).TAKE

  private def _record(id: EntityId, field: String, principal: String, creator: String): Record =
    Record.dataAuto("id" -> id.print, field -> UserNotificationAccountSubjectId(principal).asJson.noSpaces,
      "owner_id" -> _legacy_owner, "created_by" -> creator)

  private def _index(ids: EntityId*): LegacyNotificationOwners.Index =
    Using.resource(DriverManager.getConnection("jdbc:sqlite::memory:")) { connection =>
      Using.resource(connection.createStatement())(_.executeUpdate("CREATE TABLE user_account (id TEXT PRIMARY KEY)"))
      Using.resource(connection.prepareStatement("INSERT INTO user_account VALUES (?)")) { insert =>
        ids.foreach { id =>
          insert.setString(1, id.print)
          insert.executeUpdate()
        }
      }
      LegacyNotificationOwners.load(connection)
    }
}
