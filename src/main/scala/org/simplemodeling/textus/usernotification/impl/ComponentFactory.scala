/*
 * @since   May.  7, 2026
 * @version Dec. 28, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.usernotification.impl

import java.nio.charset.StandardCharsets
import java.time.{Instant, LocalTime, OffsetDateTime, ZoneId, ZonedDateTime}
import java.util.UUID

import cats.syntax.all.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.{Action, ActionCall, CommandAction}
import org.goldenport.cncf.composite.{CompositeQueryResponse, NamedQuery}
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentId}
import org.goldenport.cncf.context.{ExecutionContext, RuntimeContext, SubjectKind}
import org.goldenport.cncf.directive.Query
import org.goldenport.cncf.entity.{EntityQuery, EntitySearchScope, EntityStore, EntityVisibilityScope}
import org.goldenport.cncf.entity.runtime.EntityQueryFieldResolver
import org.goldenport.cncf.http.{WebPageContext, WebPageContextProvider, WebPageContextRequest}
import org.goldenport.cncf.security.SecuritySubject
import org.goldenport.cncf.unitofwork.ExecUowM
import org.goldenport.cncf.usernotification.{UserNotificationProvider, UserNotificationRequest, UserNotificationResult}
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.Record
import org.simplemodeling.model.datatype.{EntityCollectionId, EntityId}
import org.simplemodeling.model.statemachine.ActivationStatus
import org.simplemodeling.model.value.{ResourceAttributes, SecurityAttributes}
import org.simplemodeling.textus.usernotification.UserNotificationComponent
import org.simplemodeling.textus.usernotification.entity.{
  Notification as NotificationEntity,
  NotificationPreference as NotificationPreferenceEntity,
  NotificationUserState as NotificationUserStateEntity
}
import org.simplemodeling.textus.usernotification.entity.create.{
  Notification as NotificationCreate,
  NotificationPreference as NotificationPreferenceCreate,
  NotificationUserState as NotificationUserStateCreate
}
import org.simplemodeling.textus.usernotification.entity.query.{
  Notification as NotificationQuery,
  NotificationPreference as NotificationPreferenceQuery,
  NotificationUserState as NotificationUserStateQuery
}

final class ComponentFactory extends Component.BundleFactory {
  def primaryFactory: Component.PrimaryComponentFactory =
    UserNotificationPrimaryFactory

  override def componentletFactories: Vector[Component.ComponentletFactory] =
    Vector.empty
}

abstract class UserNotificationFactoryBase extends UserNotificationComponent.Factory {
  override val Notification: UserNotificationComponent.NotificationServiceFactory =
    NotificationServiceFactoryImpl()

  override val Preference: UserNotificationComponent.PreferenceServiceFactory =
    PreferenceServiceFactoryImpl()

  override val entity: UserNotificationComponent.EntityServiceFactory =
    new UserNotificationComponent.EntityServiceFactory {
      override val operations1 = new NotificationReservationEntityFactory
    }

  protected final val shared_services =
    Vector(
      UserNotificationComponent.NotificationService,
      UserNotificationComponent.DeliveryService,
      UserNotificationComponent.PreferenceService,
      UserNotificationComponent.AggregateService,
      UserNotificationComponent.ViewService,
      UserNotificationComponent.EntityService
    )

  protected final def component_core(
    name: String,
    componentid: ComponentId
  ): Component.Core =
    spec_create(name, componentid, shared_services)

  private final class NotificationServiceFactoryImpl
    extends UserNotificationComponent.NotificationServiceFactory {
    import UserNotificationComponent.NotificationService.*

    override def createCreateNotificationActionCall(
      core: ActionCall.Core,
      action: CreateNotification
    ): CreateNotificationActionCall =
      CreateNotificationActionCallImpl(core, action)

    override def createGetNotificationSummaryActionCall(
      core: ActionCall.Core,
      action: GetNotificationSummary
    ): GetNotificationSummaryActionCall =
      GetNotificationSummaryActionCallImpl(core, action)

    override def createSearchMyNotificationsActionCall(
      core: ActionCall.Core,
      action: SearchMyNotifications
    ): SearchMyNotificationsActionCall =
      SearchMyNotificationsActionCallImpl(core, action)

    override def createGetMyNotificationActionCall(
      core: ActionCall.Core,
      action: GetMyNotification
    ): GetMyNotificationActionCall =
      GetMyNotificationActionCallImpl(core, action)

    override def createMarkNotificationReadActionCall(
      core: ActionCall.Core,
      action: MarkNotificationRead
    ): MarkNotificationReadActionCall =
      MarkNotificationReadActionCallImpl(core, action)

    override def createDismissNotificationActionCall(
      core: ActionCall.Core,
      action: DismissNotification
    ): DismissNotificationActionCall =
      DismissNotificationActionCallImpl(core, action)

    override def createMarkAllMyNotificationsReadActionCall(
      core: ActionCall.Core,
      action: MarkAllMyNotificationsRead
    ): MarkAllMyNotificationsReadActionCall =
      MarkAllMyNotificationsReadActionCallImpl(core, action)
  }

  private final class PreferenceServiceFactoryImpl
    extends UserNotificationComponent.PreferenceServiceFactory {
    import UserNotificationComponent.PreferenceService.*

    override def createCreateNotificationPreferenceActionCall(
      core: ActionCall.Core,
      action: CreateNotificationPreference
    ): CreateNotificationPreferenceActionCall =
      CreateNotificationPreferenceActionCallImpl(core, action)

    override def createSearchNotificationPreferencesActionCall(
      core: ActionCall.Core,
      action: SearchNotificationPreferences
    ): SearchNotificationPreferencesActionCall =
      SearchNotificationPreferencesActionCallImpl(core, action)
  }

  private final case class CreateNotificationPreferenceActionCallImpl(
    core: ActionCall.Core,
    override val action: UserNotificationComponent.PreferenceService.CreateNotificationPreference
  ) extends UserNotificationComponent.PreferenceService.CreateNotificationPreferenceActionCall {
    protected def build_Program: ExecUowM[OperationResponse] =
      for {
        userid <- exec_from(_preference_user_id(action.record)(using core.executionContext))
        fields <- exec_pure(EntityQueryFieldResolver(core.component, "NotificationPreference"))
        query = EntityQuery[NotificationPreferenceEntity](
          NotificationPreferenceQuery.collectionId,
          fields.rewrite(Query.fromRecord(Record.dataAuto(
            "userAccountId" -> userid,
            "notificationType" -> action.record.getString("notificationType"),
            "channel" -> action.record.getString("channel")
          ))),
          scope = EntitySearchScope.Store,
          visibilityScope = Some(EntityVisibilityScope.Admin)
        )
        result <- entity_search_internal[NotificationPreferenceEntity](query)
        matches = result.data.filter(preference =>
          preference.userAccountId.value == userid &&
            action.record.getString("notificationType").contains(preference.notificationType.value) &&
            action.record.getString("channel").contains(preference.channel.value)
        )
        preferenceid <- matches match {
          case Vector() =>
            exec_from(_preference_entity_id(
              userid,
              action.record.getString("notificationType").getOrElse(""),
              action.record.getString("channel").getOrElse("")
            ))
          case Vector(current) =>
            exec_pure(current.id)
          case _ =>
            exec_from(Consequence.stateConflict(
              s"Multiple notification preferences exist for user '${userid}', type '${action.record.getString("notificationType").getOrElse("")}', and channel '${action.record.getString("channel").getOrElse("")}'."
            ))
        }
        source <- exec_from(NotificationPreferenceCreate.createWithExecutionContextC(
          action.record.
            upsertSingle("id", preferenceid).
            upsertSingle("userAccountId", userid)
        )(using core.executionContext))
        create = source
          .withSecurityAttributes(SecurityAttributes.privateOwnedBy(userid))
          .withResourceAttributes(ResourceAttributes(activationStatus = ActivationStatus.Active))
        upserted <- entity_upsert(create)
      } yield OperationResponse(Record.dataAuto("id" -> upserted.id.print))
  }

  private def _preference_entity_id(
    userid: String,
    notificationtype: String,
    channel: String
  ): Consequence[EntityId] = {
    val collection = NotificationPreferenceQuery.collectionId
    val identity = Vector(userid, notificationtype, channel).mkString("\u0000")
    val entropy = UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString.replace("-", "")
    EntityId.bridgeFromParts(collection.major, collection.minor, collection, Instant.EPOCH, entropy)
  }

  private final case class SearchNotificationPreferencesActionCallImpl(
    core: ActionCall.Core,
    override val action: UserNotificationComponent.PreferenceService.SearchNotificationPreferences
  ) extends UserNotificationComponent.PreferenceService.SearchNotificationPreferencesActionCall {
    protected def build_Program: ExecUowM[OperationResponse] =
      for {
        userscope <- exec_from(_preference_user_scope(action.record, allowmanagerall = true)(using core.executionContext))
        fields <- exec_pure(EntityQueryFieldResolver(core.component, "NotificationPreference"))
        query = EntityQuery[NotificationPreferenceEntity](
          NotificationPreferenceQuery.collectionId,
          fields.rewrite(Query.fromRecord(Record.empty)),
          scope = EntitySearchScope.Store,
          visibilityScope = Some(EntityVisibilityScope.Admin)
        )
        result <- entity_search_internal[NotificationPreferenceEntity](query)
        filtered = result.data.filter { preference =>
          userscope.forall(_ == preference.userAccountId.value) &&
            action.record.getString("notificationType").forall(_ == preference.notificationType.value) &&
            action.record.getString("channel").forall(_ == preference.channel.value) &&
            action.record.getBoolean("enabled").forall(_ == preference.enabled)
        }
        offset = action.record.getInt("offset").getOrElse(0).max(0)
        limit = action.record.getInt("limit").getOrElse(100).max(0)
        page = filtered.drop(offset).take(limit)
      } yield OperationResponse(Record.dataAuto(
        "data" -> page.map(_.toRecord()),
        "total_count" -> filtered.size,
        "offset" -> offset,
        "limit" -> limit,
        "fetched_count" -> page.size
      ))
  }

  private def _preference_user_id(
    record: Record
  )(using ctx: ExecutionContext): Consequence[String] =
    _preference_user_scope(record, allowmanagerall = false).flatMap {
      case Some(userid) => Consequence.success(userid)
      case None => Consequence.operationInvalid("userAccountId is required for notification preference creation")
    }

  private def _preference_user_scope(
    record: Record,
    allowmanagerall: Boolean
  )(using ctx: ExecutionContext): Consequence[Option[String]] = {
    val requested = record.getString("userAccountId").map(_.trim).filter(_.nonEmpty)
    val security = ctx.security
    val manager = security.hasAnyCapability(Vector("operator", "system", "internal"))
    if (manager && (allowmanagerall || requested.nonEmpty))
      Consequence.success(requested)
    else if (manager)
      Consequence.operationInvalid("userAccountId is required for notification preference creation")
    else if (security.subjectKind == SubjectKind.Anonymous || !security.hasPrivilegeAtLeast("user"))
      Consequence.securityAuthenticationRequired("Notification preferences require an authenticated subject.")
    else {
      val current = security.principal.id.value
      requested match {
        case Some(userid) if userid != current =>
          Consequence.securityPermissionDenied("Notification preferences may only be accessed by their owning subject.")
        case _ =>
          Consequence.success(Some(current))
      }
    }
  }

  private final case class GetNotificationSummaryActionCallImpl(
    core: ActionCall.Core,
    override val action: UserNotificationComponent.NotificationService.GetNotificationSummary
  ) extends UserNotificationComponent.NotificationService.GetNotificationSummaryActionCall
      with NotificationUserActionSupport {
    protected def build_Program: ExecUowM[OperationResponse] =
      for {
        subject <- exec_from(authenticated_subject)
        notifications <- search_visible_notifications(action.record, subject)
        states <- states_for_notifications(subject.subjectId, notifications)
      } yield {
        val count = notifications.count { n =>
          !is_dismissed(n, states) && is_unread(n, states)
        }
        OperationResponse(Record.dataAuto("unconfirmedCount" -> count))
      }
  }

  private final case class SearchMyNotificationsActionCallImpl(
    core: ActionCall.Core,
    override val action: UserNotificationComponent.NotificationService.SearchMyNotifications
  ) extends UserNotificationComponent.NotificationService.SearchMyNotificationsActionCall
      with NotificationUserActionSupport {
    protected def build_Program: ExecUowM[OperationResponse] =
      for {
        subject <- exec_from(authenticated_subject)
        notifications <- search_visible_notifications(action.record, subject)
        states <- states_for_notifications(subject.subjectId, notifications)
      } yield {
        val unreadonly = boolean(action.record, "unreadOnly").getOrElse(true)
        val includedismissed = boolean(action.record, "includeDismissed").getOrElse(false)
        val offset = action.record.getInt("offset").getOrElse(0).max(0)
        val limit = action.record.getInt("limit").getOrElse(100).max(0)
        val filteredall = notifications.filter { n =>
          (includedismissed || !is_dismissed(n, states)) &&
            (!unreadonly || is_unread(n, states))
        }
        val unreadcount = notifications.count { n =>
          !is_dismissed(n, states) && is_unread(n, states)
        }
        val filtered = filteredall.drop(offset).take(limit)
        OperationResponse(Record.dataAuto(
          "data" -> filtered.map(n => notification_record(n, states.get(n.id.value))),
          "totalCount" -> filteredall.size,
          "unreadCount" -> unreadcount,
          "view_mode" -> (if (unreadonly) "unread" else "all"),
          "offset" -> offset,
          "limit" -> limit,
          "fetchedCount" -> filtered.size
        ))
      }
  }

  private final case class GetMyNotificationActionCallImpl(
    core: ActionCall.Core,
    override val action: UserNotificationComponent.NotificationService.GetMyNotification
  ) extends UserNotificationComponent.NotificationService.GetMyNotificationActionCall
      with NotificationUserActionSupport {
    protected def build_Program: ExecUowM[OperationResponse] =
      for {
        notification <- load_my_notification(action.record)
        subject <- exec_from(authenticated_subject)
        state <- mark_read(notification, subject)
      } yield OperationResponse(notification_record(notification, Some(state)))
  }

  private final case class MarkNotificationReadActionCallImpl(
    core: ActionCall.Core,
    override val action: UserNotificationComponent.NotificationService.MarkNotificationRead
  ) extends UserNotificationComponent.NotificationService.MarkNotificationReadActionCall
      with NotificationUserActionSupport {
    protected def build_Program: ExecUowM[OperationResponse] =
      for {
        notification <- load_my_notification(action.record)
        subject <- exec_from(authenticated_subject)
        state <- mark_read(notification, subject)
      } yield OperationResponse(notification_record(notification, Some(state)))
  }

  private final case class DismissNotificationActionCallImpl(
    core: ActionCall.Core,
    override val action: UserNotificationComponent.NotificationService.DismissNotification
  ) extends UserNotificationComponent.NotificationService.DismissNotificationActionCall
      with NotificationUserActionSupport {
    protected def build_Program: ExecUowM[OperationResponse] =
      for {
        notification <- load_my_notification(action.record)
        subject <- exec_from(authenticated_subject)
        state <- dismiss(notification, subject)
      } yield OperationResponse(notification_record(notification, Some(state)))
  }

  private final case class MarkAllMyNotificationsReadActionCallImpl(
    core: ActionCall.Core,
    override val action: UserNotificationComponent.NotificationService.MarkAllMyNotificationsRead
  ) extends UserNotificationComponent.NotificationService.MarkAllMyNotificationsReadActionCall
      with NotificationUserActionSupport {
    protected def build_Program: ExecUowM[OperationResponse] =
      for {
        subject <- exec_from(authenticated_subject)
        notifications <- search_visible_notifications(action.record, subject)
        states <- states_for_notifications(subject.subjectId, notifications)
        includedismissed = boolean(action.record, "includeDismissed").getOrElse(false)
        targets = notifications.filter { n =>
          (includedismissed || !is_dismissed(n, states)) &&
            is_unread(n, states)
        }
        marked <- targets.traverse(n => mark_read(n, subject))
        nextstates <- states_for_notifications(subject.subjectId, notifications)
      } yield {
        val unconfirmed = notifications.count { n =>
          !is_dismissed(n, nextstates) && is_unread(n, nextstates)
        }
        OperationResponse(Record.dataAuto(
          "markedCount" -> marked.size,
          "unconfirmedCount" -> unconfirmed
        ))
      }
  }

  private trait NotificationUserActionSupport { self: ActionCall =>
    protected final def authenticated_subject: Consequence[SecuritySubject] = {
      val subject = SecuritySubject.current(using executionContext)
      if (subject.isAuthenticated)
        Consequence.success(subject)
      else
        Consequence.operationInvalid("notification user operation requires an authenticated subject")
    }

    protected final def notification_query(
      source: Record
    ): Record = {
      val fields =
        Vector(
          source.getString("audienceKind").filter(_.trim.nonEmpty).map("audienceKind" -> _),
          source.getString("recipientUserId").filter(_.trim.nonEmpty).map("recipientUserId" -> _),
          source.getString("notificationType").filter(_.trim.nonEmpty).map("notificationType" -> _),
          source.getString("channel").filter(_.trim.nonEmpty).map("channel" -> _),
          source.getString("status").filter(_.trim.nonEmpty).map("status" -> _)
        ).flatten
      Record.dataAuto(fields*)
    }

    protected final def notification_filter_query(
      source: Record
    ): Record = {
      val fields =
        Vector(
          source.getString("notificationType").filter(_.trim.nonEmpty).map("notificationType" -> _),
          source.getString("channel").filter(_.trim.nonEmpty).map("channel" -> _),
          source.getString("status").filter(_.trim.nonEmpty).map("status" -> _)
        ).flatten
      Record.dataAuto(fields*)
    }

    protected final def search_notifications(
      source: Record
    ): ExecUowM[Vector[NotificationEntity]] =
      for {
        fields <- exec_pure(EntityQueryFieldResolver(core.component, "Notification"))
        query = EntityQuery[NotificationEntity](
          NotificationQuery.collectionId,
          fields.rewrite(Query.fromRecord(notification_query(source))),
          scope = EntitySearchScope.Store,
          visibilityScope = Some(EntityVisibilityScope.Admin)
        )
        result <- entity_search[NotificationEntity](query)
        notifications <- exec_from(_canonical_notifications(result.data))
      } yield notifications

    protected final def search_visible_notifications(
      source: Record,
      subject: SecuritySubject
    ): ExecUowM[Vector[NotificationEntity]] =
      for {
        fields <- exec_pure(EntityQueryFieldResolver(core.component, "Notification"))
        filter = Query.toExpr(notification_filter_query(source))
        audience = Query.Or(Vector(
          Query.Eq("recipientUserId", subject.subjectId),
          Query.In("audienceKind", Vector("broadcast", "multicast"))
        ))
        query = Query.plan(
          Record.empty,
          where = Query.And(Vector(filter, audience))
        )
        entityQuery = EntityQuery[NotificationEntity](
          NotificationQuery.collectionId,
          fields.rewrite(query),
          scope = EntitySearchScope.Store,
          visibilityScope = Some(EntityVisibilityScope.Admin)
        )
        result <- entity_search[NotificationEntity](entityQuery)
        addressed <- _read_addressed_reservations(fields, filter, subject)
        notifications <- exec_from(_canonical_notifications(result.data))
      } yield {
        val visible = notifications.filter(notification =>
          if (NotificationDedupe.isReservation(notification.id))
            NotificationDedupe.visibleToRecipient(notification, subject)(using executionContext)
          else
            visible_to(notification, subject)
        )
        (visible ++ addressed)
          .groupBy(_.id.value)
          .values
          .flatMap(_.headOption)
          .toVector
      }

    /** Only authenticated recipients of an admitted delivery can read their inbox copy
      * across the publisher's ordinary Entity ownership boundary.
      */
    private def _read_addressed_reservations(
      fields: EntityQueryFieldResolver,
      filter: Query.Expr,
      subject: SecuritySubject
    ): ExecUowM[Vector[NotificationEntity]] =
      if (subject.isProviderAuthenticated || subject.isTrustedLocalAuthenticated) {
        val direct = Query.plan(Record.empty, where = Query.And(Vector(
          filter, Query.Eq("recipientUserId", subject.subjectId)
        )))
        val query = EntityQuery[NotificationEntity](
          NotificationQuery.collectionId, fields.rewrite(direct), scope = EntitySearchScope.Store
        )
        for {
          result <- entity_search_internal[NotificationEntity](query)
          canonical <- exec_from(_canonical_notifications(result.data))
        } yield canonical.filter(NotificationDedupe.visibleToRecipient(_, subject)(using executionContext))
      } else
        exec_pure(Vector.empty)

    protected final def states_for_user(
      userid: String
    ): ExecUowM[Map[String, NotificationUserStateEntity]] =
      for {
        fields <- exec_pure(EntityQueryFieldResolver(core.component, "NotificationUserState"))
        query = EntityQuery[NotificationUserStateEntity](
          NotificationUserStateQuery.collectionId,
          fields.rewrite(Query.fromRecord(Record.dataAuto("userAccountId" -> userid))),
          scope = EntitySearchScope.Store,
          visibilityScope = Some(EntityVisibilityScope.Admin)
        )
        result <- entity_search[NotificationUserStateEntity](query)
        states <- exec_from(Consequence.zipN(result.data.map(_canonical_state)))
      } yield states.map(state => state.notificationId.value -> state).toMap

    protected final def states_for_notifications(
      userid: String,
      notifications: Vector[NotificationEntity]
    ): ExecUowM[Map[String, NotificationUserStateEntity]] =
      if (notifications.isEmpty)
        exec_pure(Map.empty)
      else
        states_for_user(userid)

    protected final def load_my_notification(
      record: Record
    ): ExecUowM[NotificationEntity] =
      for {
        subject <- exec_from(authenticated_subject)
        ref <- exec_from(_entity_ref(record))
        result <- search_visible_notifications(Record.empty, subject)
        notification <- exec_from(
          result.find(_.id.value == ref).map(n => Consequence.success(n)).getOrElse(
            Consequence.operationInvalid("notification not found for current user")
          )
        )
      } yield notification

    protected final def mark_read(
      notification: NotificationEntity,
      subject: SecuritySubject
    ): ExecUowM[NotificationUserStateEntity] =
      for {
        states <- states_for_user(subject.subjectId)
        now = current_instant
        state <- upsert_state(
          notification,
          subject.subjectId,
          states.get(notification.id.value),
          readat = Some(now),
          dismissedat = None
        )
      } yield state

    protected final def dismiss(
      notification: NotificationEntity,
      subject: SecuritySubject
    ): ExecUowM[NotificationUserStateEntity] =
      for {
        states <- states_for_user(subject.subjectId)
        now = current_instant
        state <- upsert_state(
          notification,
          subject.subjectId,
          states.get(notification.id.value),
          readat = Some(now),
          dismissedat = Some(now)
        )
      } yield state

    protected final def upsert_state(
      notification: NotificationEntity,
      userid: String,
      current: Option[NotificationUserStateEntity],
      readat: Option[Instant],
      dismissedat: Option[Instant]
    ): ExecUowM[NotificationUserStateEntity] = {
      val now = current_instant
      current match {
        case Some(state) =>
          val updated = state.copy(
            readAt = state.readAt.orElse(readat),
            dismissedAt = state.dismissedAt.orElse(dismissedat),
            lifecycleAttributes = state.lifecycleAttributes.copy(updatedAt = now)
          )
          entity_update_internal(updated).map(_ => updated)
        case None =>
          val record = Record.dataAuto(
            "notificationId" -> notification.id,
            "userAccountId" -> userid,
            "readAt" -> readat,
            "dismissedAt" -> dismissedat,
            "createdAt" -> now,
            "updatedAt" -> now
          )
          for {
            create <- exec_from(NotificationUserStateCreate.createC(record))
            created <- entity_create(create)
            entity <- exec_from(NotificationUserStateEntity.createC(record ++ Record.dataAuto("id" -> created.id)))
            state <- exec_from(_canonical_state(entity))
          } yield state
      }
    }

    protected final def notification_record(
      notification: NotificationEntity,
      state: Option[NotificationUserStateEntity]
    ): Record = {
      val readat = state.flatMap(_.readAt).orElse(_legacy_direct_read_at(notification, state))
      val dismissedat = state.flatMap(_.dismissedAt).orElse(_legacy_direct_dismissed_at(notification, state))
      val unread = readat.isEmpty
      val projectedfields = Set(
        "recipient_user_id",
        "notification_type",
        "channel",
        "priority",
        "status",
        "action_url",
        "audience_kind",
        "read_at",
        "dismissed_at"
      )
      val propertynames = RuntimeContext.PropertyNameContext.default
      val base = notification.toRecord().filterFields { field =>
        !projectedfields.contains(propertynames.outputName(field.key))
      }
      val recipient = notification.recipientUserId.
        map(x => Record.dataAuto("recipient_user_id" -> x.value)).
        getOrElse(Record.empty)
      base ++ recipient ++ Record.dataAuto(
        "notification_type" -> notification.notificationType.value,
        "channel" -> notification.channel.value,
        "priority" -> notification.priority.map(_.value).getOrElse(""),
        "status" -> notification.status.value,
        "action_url" -> notification.actionUrl.map(_.toString).getOrElse(""),
        "audience_kind" -> _audience_kind(notification),
        "read_at" -> readat.map(_.toString).getOrElse(""),
        "dismissed_at" -> dismissedat.map(_.toString).getOrElse(""),
        "read_state" -> (if (unread) "unread" else "read"),
        "unread" -> unread,
        "unread_marker" -> (if (unread) "Unread" else ""),
        "read_state_read_at" -> readat.map(_.toString).getOrElse(""),
        "dismissed_state_dismissed_at" -> dismissedat.map(_.toString).getOrElse("")
      )
    }

    protected final def visible_to(
      notification: NotificationEntity,
      subject: SecuritySubject
    ): Boolean =
      _audience_kind(notification) match {
        case "direct" =>
          notification.recipientUserId.map(_.value).contains(subject.subjectId)
        case "broadcast" =>
          true
        case "multicast" =>
          notification.audienceQuery.exists(_matches_audience_query(_, subject))
        case _ =>
          false
      }

    protected final def is_unread(
      notification: NotificationEntity,
      states: Map[String, NotificationUserStateEntity]
    ): Boolean =
      states.get(notification.id.value).flatMap(_.readAt)
        .orElse(notification.recipientUserId.flatMap(_ => notification.readAt))
        .isEmpty

    protected final def is_dismissed(
      notification: NotificationEntity,
      states: Map[String, NotificationUserStateEntity]
    ): Boolean =
      states.get(notification.id.value).flatMap(_.dismissedAt)
        .orElse(notification.recipientUserId.flatMap(_ => notification.dismissedAt))
        .nonEmpty

    private def _legacy_direct_read_at(
      notification: NotificationEntity,
      state: Option[NotificationUserStateEntity]
    ): Option[Instant] =
      state.flatMap(_ => None).orElse(notification.recipientUserId.flatMap(_ => notification.readAt))

    private def _legacy_direct_dismissed_at(
      notification: NotificationEntity,
      state: Option[NotificationUserStateEntity]
    ): Option[Instant] =
      state.flatMap(_ => None).orElse(notification.recipientUserId.flatMap(_ => notification.dismissedAt))

    private def _audience_kind(notification: NotificationEntity): String =
      notification.audienceKind.map(_.value.trim.toLowerCase(java.util.Locale.ROOT)).filter(_.nonEmpty)
        .getOrElse("direct")

    private def _matches_audience_query(
      query: Record,
      subject: SecuritySubject
    ): Boolean =
      query.fields.nonEmpty && query.fields.forall { field =>
        val key = field.key
        val expectedvalues = _audience_query_values(field.value.single)
        val values =
          key match {
            case "subjectId" | "subject_id" | "principalId" | "principal_id" | "userAccountId" | "user_account_id" =>
              Set(subject.subjectId)
            case "group" | "groups" =>
              subject.groups
            case "role" | "roles" =>
              subject.roles
            case other =>
              subject.attributeValues(other)
          }
        expectedvalues.nonEmpty && expectedvalues.forall(values.contains)
      }

    private def _audience_query_values(value: Any): Vector[String] =
      value match {
        case values: Vector[?] => values.flatMap(_audience_query_value)
        case values: Seq[?] => values.toVector.flatMap(_audience_query_value)
        case value => _audience_query_value(value).toVector
      }

    private def _audience_query_value(value: Any): Option[String] =
      Option(value).map(_.toString.trim).filter(_.nonEmpty)

    private def _canonical_notifications(
      notifications: Vector[NotificationEntity]
    ): Consequence[Vector[NotificationEntity]] =
      Consequence.zipN(notifications.map { notification =>
        _rebind_id(notification.id, NotificationQuery.collectionId).map(notification.withId)
      }).map(_.toVector)

    private def _canonical_state(state: NotificationUserStateEntity): Consequence[NotificationUserStateEntity] =
      _rebind_id(state.id, NotificationUserStateQuery.collectionId).map(id => state.copy(id = id))

    private def _rebind_id(id: EntityId, collection: EntityCollectionId): Consequence[EntityId] =
      if (id.collection == collection)
        Consequence.success(id)
      else
        (id.timestamp, id.entropy) match {
          case (Some(timestamp), Some(entropy)) =>
            EntityId.restore(id.major, id.minor, collection, timestamp, entropy)
          case _ =>
            Consequence.valueInvalid(s"Notification entity ID has incomplete identity: ${id.value}")
        }

    private def _entity_ref(record: Record): Consequence[String] =
      record.getAny("id") match {
        case Some(id: org.goldenport.id.UniversalId) => Consequence.success(id.value)
        case Some(value) if value.toString.trim.nonEmpty => Consequence.success(value.toString.trim)
        case Some(_) => Consequence.operationInvalid("notification id is required")
        case None => Consequence.operationInvalid("notification id is required")
      }

    protected final def boolean(
      record: Record,
      key: String
    ): Option[Boolean] =
      record.getBoolean(key).orElse(record.getString(key).flatMap {
        case s if s.equalsIgnoreCase("true") || s == "1" || s.equalsIgnoreCase("on") => Some(true)
        case s if s.equalsIgnoreCase("false") || s == "0" || s.equalsIgnoreCase("off") => Some(false)
        case _ => None
      })
  }
}

final class UserNotificationPrimaryComponent extends UserNotificationComponent {
  override def userNotificationProviders: Vector[UserNotificationProvider] =
    Vector(TextusUserNotificationProvider(this))

  override def webPageContextProviders: Vector[WebPageContextProvider] =
    Vector(TextusUserNotificationPageContextProvider(this))
}

final case class TextusUserNotificationPageContextProvider(
  component: UserNotificationPrimaryComponent
) extends WebPageContextProvider {
  private val _summary_query_name = "notification.getNotificationSummary"

  override def providedKeys: Vector[String] =
    Vector(
      "pageContext.notification.available",
      "pageContext.notification.unconfirmedCount",
      "pageContext.notification.indicatorHidden",
      "pageContext.notification.badgeHidden"
    )

  override def queries(request: WebPageContextRequest): Vector[NamedQuery] =
    if (request.authenticated)
      Vector(NamedQuery(
        _summary_query_name,
        Request.of(
          component = UserNotificationComponent.name,
          service = "Notification",
          operation = "getNotificationSummary",
          properties = request.sessionId.filter(_.nonEmpty)
            .map(sessionid => List(Property("x-textus-session", sessionid, None)))
            .getOrElse(Nil)
        ),
        required = false
      ))
    else
      Vector.empty

  override def resolve(
    request: WebPageContextRequest,
    response: CompositeQueryResponse
  )(using ctx: ExecutionContext): Consequence[WebPageContext] =
    response.optionalRecord(_summary_query_name) match {
      case Some(record) =>
        val count = record.getInt("unconfirmedCount").orElse(record.getInt("unconfirmed_count")).getOrElse(0)
        Consequence.success(WebPageContext(Map(
          "pageContext.notification.available" -> "true",
          "pageContext.notification.unconfirmedCount" -> count.toString,
          "pageContext.notification.indicatorHidden" -> "",
          "pageContext.notification.badgeHidden" -> (if (count > 0) "" else "hidden")
        )))
      case None =>
        Consequence.success(WebPageContext.empty)
    }

  override def resolve(
    request: WebPageContextRequest
  )(using ctx: ExecutionContext): Consequence[WebPageContext] =
    Consequence.success(WebPageContext.empty)
}

private[impl] final case class CreateNotificationActionCallImpl(
  core: ActionCall.Core,
  override val action: UserNotificationComponent.NotificationService.CreateNotification,
  prepareProvider: Option[ExecutionContext => Consequence[Either[UserNotificationResult, NotificationCreate]]] = None
) extends UserNotificationComponent.NotificationService.CreateNotificationActionCall {
  protected def build_Program: ExecUowM[OperationResponse] = {
    given ExecutionContext = core.executionContext
    val recipient = action.recipientUserId.map(_.value)
    val direct = action.audienceKind.forall(_.value == "direct") && action.audienceQuery.isEmpty
    for {
      _ <- exec_from(NotificationDedupe.authorize(
        recipient, direct, action.senderUserId.map(_.value),
        sharedInbox = action.dedupeKey.isEmpty && action.audienceKind.exists(a =>
          a.value == "broadcast" || a.value == "multicast")
      ))
      entity <- exec_from(NotificationCreate.createWithExecutionContextC(action.request.toRecord))
      _ <- exec_from(NotificationDedupe.admitMetadata(entity))
      result <- action.dedupeKey match {
        case None =>
          entity_create(entity.withId(None)).map(created => OperationResponse(created.toRecord))
        case Some(key) =>
          _keyed_response(recipient, direct, key.value, entity)
      }
    } yield result
  }

  private def _keyed_response(
    recipient: Option[String],
    direct: Boolean,
    key: String,
    entity: NotificationCreate
  )(using ctx: ExecutionContext): ExecUowM[OperationResponse] = {
    ensure_component_application_datastore()
    for {
      binding <- exec_from(NotificationDedupe.prepare(recipient, direct, key, entity, core.component))
      existing <- exec_from(NotificationDedupe.read(binding))
      result <- existing match {
        case Some(_) => _claim(binding, entity)
        case None =>
          val prepared = prepareProvider.fold(Consequence.success[Either[UserNotificationResult, NotificationCreate]](
            Right(entity)
          ))(_(ctx))
          exec_from(prepared).flatMap {
            case Left(refusal) =>
              exec_from(NotificationDedupe.read(binding)).flatMap {
                case Some(_) => _claim(binding, entity)
                case None => exec_pure(OperationResponse(Record.dataAuto(
                  "providerDisposition" -> refusal.attributes.get("disposition"),
                  "message" -> refusal.attributes.get("message"),
                  "retryAt" -> refusal.attributes.get("retryAt")
                )))
              }
            case Right(candidate) =>
              exec_from(NotificationDedupe.checkLegacy(binding)).flatMap(_ => _claim(binding, candidate))
          }
      }
    } yield result
  }

  private def _claim(
    binding: NotificationDedupe.Binding,
    candidate: NotificationCreate
  )(using ExecutionContext): ExecUowM[OperationResponse] = {
    // This id names a reservation owned by the publishing service. The
    // runtime operation and publisher checks have already admitted this call.
    for {
      claim <- entity_claim_or_load_internal[NotificationCreate, NotificationEntity](binding.reserve(candidate))
      response <- claim match {
        case _: EntityStore.EntityClaimResult.Claimed[?] =>
          exec_pure(OperationResponse(Record.dataAuto("id" -> binding.id.print)))
        case _: EntityStore.EntityClaimResult.Loaded[?] =>
          exec_from(NotificationDedupe.read(binding).flatMap {
            case Some(record) => Consequence.success(OperationResponse(record))
            case None => Consequence.stateConflict("The claimed notification reservation could not be verified.")
          })
      }
    } yield response
  }

}

final case class TextusUserNotificationProvider(
  component: UserNotificationPrimaryComponent
) extends UserNotificationProvider {
  val name: String = "textus-user-notification"

  def notify(
    request: UserNotificationRequest
  )(using ctx: ExecutionContext): Consequence[UserNotificationResult] = {
    NotificationDedupe.authorize(Some(request.recipientUserId), direct = true).flatMap { _ =>
      request.dedupeKey match {
        case Some(_) => _create_notification(request, keyed = true)
        case None =>
          _prepare_delivery(request).flatMap {
            case Left(refusal) => Consequence.success(refusal)
            case Right(candidate) => _create_notification(candidate, keyed = false)
          }
      }
    }
  }

  private def _prepare_delivery(
    request: UserNotificationRequest
  )(using ctx: ExecutionContext): Consequence[Either[UserNotificationResult, UserNotificationRequest]] =
    _preference(request).map {
      case Some(preference) if !preference.enabled =>
        Left(UserNotificationResult(
          accepted = false,
          providerNotificationId = None,
          attributes = Map(
            "provider" -> name,
            "disposition" -> "terminal",
            "message" -> "disabled by notification preference"
          )
        ))
      case Some(preference) if preference.quietuntil.nonEmpty =>
        Left(UserNotificationResult(
          accepted = false,
          providerNotificationId = None,
          attributes = Map(
            "provider" -> name,
            "disposition" -> "retryable",
            "message" -> "deferred by notification quiet hours",
            "retryAt" -> preference.quietuntil.map(_.toString).getOrElse("")
          )
        ))
      case preference =>
        Right(_with_preference_metadata(request, preference))
    }

  private def _create_notification(
    request: UserNotificationRequest,
    keyed: Boolean
  )(using ctx: ExecutionContext): Consequence[UserNotificationResult] = {
    val operation = Request.of(
      component = UserNotificationComponent.name,
      service = "Notification",
      operation = "createNotification",
      properties = _properties(request, ctx.clock.instant())
    )
    component.logic.makeOperationRequest(operation).flatMap {
      case action: UserNotificationComponent.NotificationService.CreateNotification if keyed =>
        val originalrequest = request
        val provideraction = new CommandAction {
          def request: Request = action.request

          def createCall(core: ActionCall.Core): ActionCall =
            CreateNotificationActionCallImpl(core, action, Some { context =>
              _prepare_delivery(originalrequest)(using context).flatMap {
                case Left(refusal) => Consequence.success(Left(refusal))
                case Right(candidate) =>
                  val record = operation.copy(properties = _properties(candidate, context.clock.instant())).toRecord
                  NotificationCreate.createWithExecutionContextC(record)(using context).map(Right(_))
              }
            })
        }
        component.logic.executeAction(provideraction, ctx).flatMap(_provider_result)
      case action: Action =>
        component.logic.executeAction(action, ctx).flatMap(_provider_result)
      case _ =>
        Consequence.operationInvalid("textus-user-notification.createNotification", "operation did not resolve to Action")
    }
  }

  private def _provider_result(response: OperationResponse): Consequence[UserNotificationResult] =
    response match {
      case OperationResponse.RecordResponse(record) if record.getString("providerDisposition").nonEmpty =>
        val attributes = Vector("message", "retryAt").flatMap(key => record.getString(key).map(key -> _)).toMap
        Consequence.success(UserNotificationResult(
          accepted = false,
          providerNotificationId = None,
          attributes = attributes ++ Map(
            "provider" -> name, "disposition" -> record.getString("providerDisposition").getOrElse("")
          )
        ))
      case other =>
        _notification_id(other) match {
          case Some(id) => Consequence.success(UserNotificationResult(
            notificationId = Some(id),
            attributes = Map("provider" -> name)
          ))
          case None => Consequence.operationInvalid("Notification creation returned no identifier.")
        }
    }

  private def _preference(
    request: UserNotificationRequest
  )(using ctx: ExecutionContext): Consequence[Option[ResolvedPreference]] = {
    val operation = Request.of(
      component = UserNotificationComponent.name,
      service = "Preference",
      operation = "searchNotificationPreferences",
      properties = List(
        Property("userAccountId", request.recipientUserId, None),
        Property("notificationType", request.notificationType, None),
        Property("channel", request.channel, None),
        Property("limit", "1", None)
      )
    )
    component.logic.makeOperationRequest(operation).flatMap {
      case action: Action =>
        component.logic.executeAction(action, ctx).flatMap(_preference_response(_)(using ctx))
      case _ =>
        Consequence.operationInvalid(
          "textus-user-notification.searchNotificationPreferences",
          "operation did not resolve to Action"
        )
    }
  }

  private def _preference_response(
    response: OperationResponse
  )(using ctx: ExecutionContext): Consequence[Option[ResolvedPreference]] =
    response match {
      case OperationResponse.RecordResponse(record) =>
        record.getVector("data").getOrElse(Vector.empty).collectFirst { case value: Record => value } match {
          case Some(preference) => ResolvedPreference.create(preference, ctx.clock.instant()).map(Some(_))
          case None => Consequence.success(None)
        }
      case other =>
        Consequence.operationInvalid(
          "textus-user-notification.searchNotificationPreferences",
          s"record response expected: $other"
        )
    }

  private def _with_preference_metadata(
    request: UserNotificationRequest,
    preference: Option[ResolvedPreference]
  ): UserNotificationRequest = {
    val values = preference.toVector.flatMap { p =>
      Vector(
        p.locale.map("notificationLocale" -> _),
        p.timezone.map("notificationTimeZone" -> _)
      ).flatten
    }.toMap
    request.copy(metadata = request.metadata ++ values)
  }

  private def _properties(
    request: UserNotificationRequest,
    now: Instant
  ): List[Property] =
    Vector(
      Some("recipientUserId" -> request.recipientUserId),
      None,
      Some("notificationType" -> request.notificationType),
      Some("channel" -> request.channel),
      Some("title" -> request.title),
      Some("body" -> request.body),
      request.priority.map("priority" -> _),
      Some("status" -> request.status),
      request.dedupeKey.map("dedupeKey" -> _),
      request.actionUrl.map("actionUrl" -> _),
      Some("metadata" -> _metadata_record(request)),
      Some("createdAt" -> now.toString),
      None
    ).flatten.map { case (k, v) => Property(k, v, None) }.toList

  private def _metadata_record(
    request: UserNotificationRequest
  ): Record = {
    val fields = request.metadata ++ request.correlationId.map("correlationId" -> _)
    Record.dataAuto(fields.toVector.sortBy(_._1)*)
  }

  private def _notification_id(
    response: OperationResponse
  ): Option[String] =
    response match {
      case OperationResponse.Scalar(value) => Some(value.toString)
      case OperationResponse.RecordResponse(record) =>
        record.getString("id").orElse(record.getString("entityId")).orElse(record.getString("notificationId"))
      case _ => None
    }
}

private final case class ResolvedPreference(
  enabled: Boolean,
  locale: Option[String],
  timezone: Option[String],
  quietuntil: Option[OffsetDateTime]
)

private object ResolvedPreference {
  def create(
    record: Record,
    now: Instant
  ): Consequence[ResolvedPreference] = {
    val timezone = _text(record, "timeZone")
    for {
      zone <- timezone
        .map(value => Consequence { ZoneId.of(value) })
        .getOrElse(Consequence.success(ZoneId.systemDefault()))
      start <- _optional_time(record, "quietHoursStart")
      end <- _optional_time(record, "quietHoursEnd")
    } yield ResolvedPreference(
      enabled = record.getBoolean("enabled").getOrElse(true),
      locale = _text(record, "locale"),
      timezone = timezone,
      quietuntil = _quiet_until(ZonedDateTime.ofInstant(now, zone), start, end)
    )
  }

  private def _optional_time(record: Record, key: String): Consequence[Option[LocalTime]] =
    _text(record, key) match {
      case Some(value) => Consequence { Some(LocalTime.parse(value)) }
      case None => Consequence.success(None)
    }

  private def _quiet_until(
    now: ZonedDateTime,
    start: Option[LocalTime],
    end: Option[LocalTime]
  ): Option[OffsetDateTime] =
    (start, end) match {
      case (Some(from), Some(to)) if from == to =>
        None
      case (Some(from), Some(to)) if from.isBefore(to) =>
        Option.when(!now.toLocalTime.isBefore(from) && now.toLocalTime.isBefore(to))(
          now.toLocalDate.atTime(to).atZone(now.getZone).toOffsetDateTime
        )
      case (Some(from), Some(to)) =>
        if (!now.toLocalTime.isBefore(from))
          Some(now.toLocalDate.plusDays(1).atTime(to).atZone(now.getZone).toOffsetDateTime)
        else if (now.toLocalTime.isBefore(to))
          Some(now.toLocalDate.atTime(to).atZone(now.getZone).toOffsetDateTime)
        else
          None
      case _ =>
        None
    }

  private def _text(record: Record, key: String): Option[String] =
    record.getAny(key).flatMap {
      case value: Record => value.getString("value")
      case value: String => Some(value)
      case value => Option(value).map(_.toString)
    }.map(_.trim).filter(_.nonEmpty)
}

object UserNotificationPrimaryFactory extends UserNotificationFactoryBase with Component.PrimaryComponentFactory {
  override protected def create_Component(params: ComponentCreate): Component =
    new UserNotificationPrimaryComponent()

  override protected def create_Core(
    params: ComponentCreate,
    comp: Component
  ): Component.Core =
    component_core(UserNotificationComponent.name, UserNotificationComponent.componentId)
}
