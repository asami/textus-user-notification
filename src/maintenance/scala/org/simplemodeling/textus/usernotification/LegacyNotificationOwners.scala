/*
 * @since   Dec. 28, 2026
 * @version Dec. 28, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.usernotification

import io.circe.parser.decode
import java.sql.Connection
import org.goldenport.cncf.security.PublicPrincipalId
import org.goldenport.record.Record
import org.simplemodeling.model.datatype.{EntityCollectionId, EntityId}
import org.simplemodeling.textus.usernotification.datatype.UserNotificationAccountSubjectId
import org.simplemodeling.textus.usernotification.entity.{Notification, NotificationUserState}
import scala.util.Using

/** Correlates 0.6.0 row evidence with the paired User Account database.
  * The caller is responsible for selecting a trusted snapshot of the same deployment.
  */
private[usernotification] object LegacyNotificationOwners {
  private val _account_collection = EntityCollectionId("major", "minor", "user_account")

  final case class Match(entityId: EntityId, legacyOwner: String, principalId: String)

  private final case class Account(id: EntityId, principal: PublicPrincipalId)

  final class Index private[LegacyNotificationOwners] (private val _accounts: Map[String, Vector[Account]]) {
    def find(collectionId: EntityCollectionId, row: Record): Option[Match] = {
      val accountfield =
        if (collectionId == Notification.collectionId) Some("recipientUserId")
        else Option.when(collectionId == NotificationUserState.collectionId)("userAccountId")
      for {
        field <- accountfield
        stored <- row.getString(field)
        principal <- decode[UserNotificationAccountSubjectId](stored).toOption.map(_.value)
        legacyowner <- row.getString("owner_id")
        if row.getString("created_by").contains(legacyowner)
        accounts <- _accounts.get(legacyowner)
        account <- accounts match {
          case Vector(unique) if unique.principal.value == principal => Some(unique)
          case _ => None
        }
        text <- row.getString("id")
        id <- EntityId.parse(text).toOption.filter(x => x.collection == collectionId && x.print == text)
        accountcreated <- account.id.timestamp
        created <- id.timestamp
        if !created.isBefore(accountcreated)
      } yield Match(id, legacyowner, principal)
    }
  }

  def load(connection: Connection): Index =
    Using.resource(connection.createStatement()) { statement =>
      Using.resource(statement.executeQuery("SELECT id FROM user_account")) { rows =>
        val accounts = Iterator.continually(rows.next()).takeWhile(identity).map { _ =>
          val text = Option(rows.getString(1)).getOrElse("")
          val account = for {
            id <- EntityId.parse(text).toOption.filter(x => x.collection == _account_collection && x.print == text)
            principal <- PublicPrincipalId.option(id.parts.entropy).filter(_.value == id.parts.entropy)
          } yield Account(id, principal)
          account.getOrElse(throw new IllegalArgumentException("The User Account snapshot contains a noncanonical account identity."))
        }.toVector
        new Index(accounts.groupBy(account => _legacy_alias(account.principal.value)))
      }
    }

  // CNCF's historical owner and creator fields used identifier spelling at creation time.
  private def _legacy_alias(principal: String): String =
    if (principal.head.isLetter) principal else s"id_$principal"
}
