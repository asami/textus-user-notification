/*
 * @since   Jan.  1, 2027
 * @version Jan.  1, 2027
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.usernotification.impl

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import org.goldenport.Consequence
import org.goldenport.cncf.component.Component
import org.goldenport.cncf.context.{ExecutionContext, SubjectKind}
import org.goldenport.cncf.datastore.{Query as StoreQuery, QueryDirective}
import org.goldenport.cncf.directive.Query
import org.goldenport.cncf.entity.EntityIdentityScope
import org.goldenport.cncf.security.{AuthenticationProviderIdentity, SecuritySubject}
import org.simplemodeling.model.datatype.EntityId
import org.goldenport.record.Record
import org.simplemodeling.textus.usernotification.entity.{Notification as NotificationEntity}
import org.simplemodeling.textus.usernotification.entity.create.{Notification as NotificationCreate}
import org.simplemodeling.textus.usernotification.entity.query.{Notification as NotificationQuery}

private[impl] object NotificationDedupe {
  private val _id_prefix = "notify_v1_"
  private val _receipt_field = "textusDeliveryReceipt"
  private val _scope_field = "textusDeliveryScope"
  private val _business_fields = Set(
    "title", "body", "senderUserId", "notificationType", "channel",
    "priority", "actionUrl", "metadata", "scheduledAt"
  )

  final case class Binding(id: EntityId, recipient: String, key: String, receipt: String, scope: String) {
    def reserve(entity: NotificationCreate): NotificationCreate =
      entity.withId(Some(id)).withMetadata(Some(
        entity.metadata.getOrElse(Record.empty).upsertSingle(_receipt_field, receipt).upsertSingle(_scope_field, scope)
      ))
  }

  def admitMetadata(entity: NotificationCreate): Consequence[Unit] =
    if (entity.metadata.exists(_.fields.exists(field => field.key == _receipt_field || field.key == _scope_field)))
      Consequence.argumentInvalid("The notification delivery receipt is reserved for the server.")
    else
      Consequence.unit

  def authorize(
    recipient: Option[String],
    direct: Boolean,
    sender: Option[String] = None,
    sharedInbox: Boolean = false
  )(using ctx: ExecutionContext): Consequence[Unit] = {
    val security = ctx.security
    val principal = security.principal.id.value
    val authenticated =
      principal.nonEmpty && security.subjectKind != SubjectKind.Anonymous && security.hasPrivilegeAtLeast("user")
    val manager = security.hasAnyCapability(Vector("operator", "system", "internal"))
    if (!authenticated)
      Consequence.securityAuthenticationRequired("Notification publishing requires an authenticated issuer.")
    else if (manager || ((sharedInbox || (direct && recipient.contains(principal))) && sender.forall(_ == principal)))
      Consequence.unit
    else
      Consequence.securityPermissionDenied("Notification publishing for another recipient requires publisher authority.")
  }

  def prepare(
    recipient: Option[String],
    direct: Boolean,
    key: String,
    entity: NotificationCreate,
    component: Option[Component]
  )(using ctx: ExecutionContext): Consequence[Binding] =
    recipient.filter(_ => direct) match {
      case Some(recipientid) =>
        val principal = ctx.security.principal
        val provider = ctx.security.authenticatedProvider.map(x => Vector(x.bindingName, x.providerName, x.componentName))
        val scope = _current_scope
        val identity = io.circe.Json.arr(
          io.circe.Json.fromString("notification-delivery-v1"),
          io.circe.Json.fromString(ctx.security.subjectKind.toString),
          io.circe.Json.fromString(principal.id.value),
          io.circe.Json.fromValues(provider.getOrElse(Vector.empty).map(io.circe.Json.fromString)),
          scope,
          io.circe.Json.fromString(recipientid),
          io.circe.Json.fromString(key)
        ).noSpaces
        val collection = NotificationQuery.collectionId
        val fields = entity.toDataStore().fields.filter(field => _business_fields.contains(field.key))
        for {
          id <- EntityId.bridgeFromParts(
            collection.major, collection.minor, collection, Instant.EPOCH, _id_prefix + _digest(identity)
          )
          source <- Record(fields).toJsonStringC
          value <- _json(source).map(_.dropNullValues)
          payload = io.circe.Printer.noSpaces.copy(sortKeys = true).print(value)
          readerscope = _recipient_scope(_configured_recipient_realm(component, recipientid))
        } yield Binding(id, recipientid, key, s"${_digest(identity)}:${_digest(payload)}", readerscope)
      case None =>
        Consequence.operationInvalid("A deduplicated notification requires one concrete direct recipient.")
    }

  def read(binding: Binding)(using ctx: ExecutionContext): Consequence[Option[Record]] =
    for {
      collection <- ctx.entityStoreSpace.dataStoreCollection(binding.id)
      entry <- ctx.entityStoreSpace.dataStoreEntryId(binding.id)
      store <- ctx.dataStoreSpace.dataStore(collection)
      existing <- store.load(collection, entry)
      result <- existing match {
        case Some(row) =>
          _receipt(row).flatMap {
            case Some(value) if value == binding.receipt =>
              Consequence.success(Some(Record.dataAuto("id" -> binding.id.print)))
            case _ =>
              Consequence.stateConflict("The notification dedupe key was already used for different content.")
          }
        case None =>
          Consequence.success(None)
      }
    } yield result

  def checkLegacy(binding: Binding)(using ctx: ExecutionContext): Consequence[Unit] = {
    val query = Query.And(Vector(
      Query.In("recipientUserId", _stored_spellings(binding.recipient)),
      Query.In("dedupeKey", _stored_spellings(binding.key))
    ))
    for {
      collection <- ctx.entityStoreSpace.dataStoreCollection(binding.id)
      result <- ctx.dataStoreSpace.search(collection, QueryDirective(StoreQuery.Expr(query)))
      proven <- Consequence.zipN(result.records.map(_verified_reservation))
      _ <- if (proven.contains(false))
        Consequence.stateConflict("A matching legacy notification has no verified issuer binding.")
      else
        Consequence.unit
    } yield ()
  }

  def isReservation(id: EntityId): Boolean =
    id.collection.print == NotificationQuery.collectionId.print && id.entropy.exists(_.startsWith(_id_prefix))

  def visibleToRecipient(
    notification: NotificationEntity,
    subject: SecuritySubject
  )(using ctx: ExecutionContext): Boolean = {
    val realm =
      if (subject.isProviderAuthenticated)
        ctx.security.authenticatedProvider.map(_provider_realm)
      else if (subject.isTrustedLocalAuthenticated)
        Some(_local_realm(subject.subjectId))
      else
        None
    notification.audienceKind.forall(_.value == "direct") &&
      notification.recipientUserId.exists(_.value == subject.subjectId) &&
      realm.exists(value =>
        notification.metadata.exists(metadata =>
          metadata.getString(_scope_field).contains(_recipient_scope(Some(value))) &&
            metadata.getString(_receipt_field).exists(receipt => _matches_reservation(notification.id, receipt))
        )
      )
  }

  private def _configured_recipient_realm(
    component: Option[Component],
    recipient: String
  ): Option[io.circe.Json] =
    component.flatMap(_.subsystem).flatMap { host =>
      val authentication = host.resolvedSecurityWiring.authentication
      val bindings = authentication.enabledProviders.flatMap(binding =>
        binding.provider.collect {
          case provider if provider.name == "textus-user-account" &&
              binding.componentName == "org.simplemodeling.textus.UserAccount" =>
            AuthenticationProviderIdentity(binding.name, provider.name, binding.componentName)
        }
      )
      bindings match {
        case Vector(binding) => Some(_provider_realm(binding))
        case Vector() if authentication.enabledProviders.isEmpty =>
          authentication.localSubject.filter(_.id == recipient).map(local => _local_realm(local.id))
        case _ => None
      }
    }

  private def _provider_realm(identity: AuthenticationProviderIdentity): io.circe.Json =
    io.circe.Json.fromValues(Vector("provider", identity.bindingName, identity.providerName, identity.componentName)
      .map(io.circe.Json.fromString))

  private def _local_realm(recipient: String): io.circe.Json =
    io.circe.Json.arr(io.circe.Json.fromString("local"), io.circe.Json.fromString(recipient))

  private def _recipient_scope(realm: Option[io.circe.Json])(using ExecutionContext): String =
    io.circe.Json.arr(_current_scope, realm.getOrElse(io.circe.Json.Null)).noSpaces

  private def _current_scope(using ExecutionContext): io.circe.Json =
    io.circe.Json.obj(EntityIdentityScope.CurrentContext.criteria.map(criterion =>
      criterion.fieldName -> io.circe.Json.fromString(criterion.value)
    )*)

  private def _verified_reservation(record: Record): Consequence[Boolean] =
    _receipt(record).map { receipt =>
      (record.getString("id").flatMap(EntityId.parse(_).toOption), receipt) match {
        case (Some(id), Some(value)) => _matches_reservation(id, value)
        case _ => false
      }
    }

  private def _matches_reservation(id: EntityId, receipt: String): Boolean =
    isReservation(id) && receipt.matches("[0-9a-f]{64}:[0-9a-f]{64}") &&
      id.entropy.contains(_id_prefix + receipt.take(64))

  private def _stored_spellings(value: String): Vector[String] =
    Vector(value, io.circe.Json.fromString(value).noSpaces).distinct

  private def _receipt(record: Record): Consequence[Option[String]] =
    record.getAny("metadata") match {
      case Some(value: Record) => Consequence.success(value.getString(_receipt_field))
      case Some(value: String) =>
        _json(value).map(_.hcursor.get[String](_receipt_field).toOption)
      case _ => Consequence.success(None)
    }

  private def _json(value: String): Consequence[io.circe.Json] =
    io.circe.parser.parse(value) match {
      case Right(json) => Consequence.success(json)
      case Left(_) => Consequence.operationInvalid("Invalid structured notification metadata.")
    }

  private def _digest(value: String): String =
    java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)))
}
