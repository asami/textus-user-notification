package org.simplemodeling.textus.usernotification.impl

import java.time.Instant

import cats.syntax.all.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.{Action, ActionCall}
import org.goldenport.cncf.composite.{CompositeQueryResponse, NamedQuery}
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentId}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.directive.Query
import org.goldenport.cncf.entity.{EntityQuery, EntitySearchScope, EntityVisibilityScope}
import org.goldenport.cncf.entity.runtime.EntityQueryFieldResolver
import org.goldenport.cncf.http.{WebPageContext, WebPageContextProvider, WebPageContextRequest}
import org.goldenport.cncf.security.SecuritySubject
import org.goldenport.cncf.unitofwork.ExecUowM
import org.goldenport.cncf.usernotification.{UserNotificationProvider, UserNotificationRequest, UserNotificationResult}
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.Record
import org.simplemodeling.model.datatype.EntityId
import org.simplemodeling.textus.usernotification.UserNotificationComponent
import org.simplemodeling.textus.usernotification.entity.{
  Notification as NotificationEntity,
  NotificationUserState as NotificationUserStateEntity
}
import org.simplemodeling.textus.usernotification.entity.create.{NotificationUserState as NotificationUserStateCreate}
import org.simplemodeling.textus.usernotification.entity.query.{
  Notification as NotificationQuery,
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

  protected final val sharedServices =
    Vector(
      UserNotificationComponent.NotificationService,
      UserNotificationComponent.DeliveryService,
      UserNotificationComponent.PreferenceService,
      UserNotificationComponent.AggregateService,
      UserNotificationComponent.ViewService,
      UserNotificationComponent.EntityService
    )

  protected final def componentCore(
    name: String,
    componentId: ComponentId
  ): Component.Core =
    spec_create(name, componentId, sharedServices)

  private final class NotificationServiceFactoryImpl
    extends UserNotificationComponent.NotificationServiceFactory {
    import UserNotificationComponent.NotificationService.*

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

  private final case class GetNotificationSummaryActionCallImpl(
    core: ActionCall.Core,
    override val action: UserNotificationComponent.NotificationService.GetNotificationSummary
  ) extends UserNotificationComponent.NotificationService.GetNotificationSummaryActionCall
      with NotificationUserActionSupport {
    protected def build_Program: ExecUowM[OperationResponse] =
      for {
        subject <- exec_from(_authenticated_subject)
        notifications <- _search_visible_notifications(action.record, subject)
        states <- _states_for_notifications(subject.subjectId, notifications)
      } yield {
        val count = notifications.count { n =>
          !_is_dismissed(n, states) && _is_unread(n, states)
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
        subject <- exec_from(_authenticated_subject)
        notifications <- _search_visible_notifications(action.record, subject)
        states <- _states_for_notifications(subject.subjectId, notifications)
      } yield {
        val unreadOnly = _boolean(action.record, "unreadOnly").getOrElse(true)
        val includeDismissed = _boolean(action.record, "includeDismissed").getOrElse(false)
        val offset = action.record.getInt("offset").getOrElse(0).max(0)
        val limit = action.record.getInt("limit").getOrElse(100).max(0)
        val filteredAll = notifications.filter { n =>
          (includeDismissed || !_is_dismissed(n, states)) &&
            (!unreadOnly || _is_unread(n, states))
        }
        val unreadCount = notifications.count { n =>
          !_is_dismissed(n, states) && _is_unread(n, states)
        }
        val filtered = filteredAll.drop(offset).take(limit)
        OperationResponse(Record.dataAuto(
          "data" -> filtered.map(n => _notification_record(n, states.get(n.id.value))),
          "total_count" -> filteredAll.size,
          "totalCount" -> filteredAll.size,
          "unread_count" -> unreadCount,
          "unreadCount" -> unreadCount,
          "view_mode" -> (if (unreadOnly) "unread" else "all"),
          "offset" -> offset,
          "limit" -> limit,
          "fetched_count" -> filtered.size,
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
        notification <- _load_my_notification(action.record)
        subject <- exec_from(_authenticated_subject)
        state <- _mark_read(notification, subject)
      } yield OperationResponse(_notification_record(notification, Some(state)))
  }

  private final case class MarkNotificationReadActionCallImpl(
    core: ActionCall.Core,
    override val action: UserNotificationComponent.NotificationService.MarkNotificationRead
  ) extends UserNotificationComponent.NotificationService.MarkNotificationReadActionCall
      with NotificationUserActionSupport {
    protected def build_Program: ExecUowM[OperationResponse] =
      for {
        notification <- _load_my_notification(action.record)
        subject <- exec_from(_authenticated_subject)
        state <- _mark_read(notification, subject)
      } yield OperationResponse(_notification_record(notification, Some(state)))
  }

  private final case class DismissNotificationActionCallImpl(
    core: ActionCall.Core,
    override val action: UserNotificationComponent.NotificationService.DismissNotification
  ) extends UserNotificationComponent.NotificationService.DismissNotificationActionCall
      with NotificationUserActionSupport {
    protected def build_Program: ExecUowM[OperationResponse] =
      for {
        notification <- _load_my_notification(action.record)
        subject <- exec_from(_authenticated_subject)
        state <- _dismiss(notification, subject)
      } yield OperationResponse(_notification_record(notification, Some(state)))
  }

  private final case class MarkAllMyNotificationsReadActionCallImpl(
    core: ActionCall.Core,
    override val action: UserNotificationComponent.NotificationService.MarkAllMyNotificationsRead
  ) extends UserNotificationComponent.NotificationService.MarkAllMyNotificationsReadActionCall
      with NotificationUserActionSupport {
    protected def build_Program: ExecUowM[OperationResponse] =
      for {
        subject <- exec_from(_authenticated_subject)
        notifications <- _search_visible_notifications(action.record, subject)
        states <- _states_for_notifications(subject.subjectId, notifications)
        includeDismissed = _boolean(action.record, "includeDismissed").getOrElse(false)
        targets = notifications.filter { n =>
          (includeDismissed || !_is_dismissed(n, states)) &&
            _is_unread(n, states)
        }
        marked <- targets.traverse(n => _mark_read(n, subject))
        nextStates <- _states_for_notifications(subject.subjectId, notifications)
      } yield {
        val unconfirmed = notifications.count { n =>
          !_is_dismissed(n, nextStates) && _is_unread(n, nextStates)
        }
        OperationResponse(Record.dataAuto(
          "markedCount" -> marked.size,
          "marked_count" -> marked.size,
          "unconfirmedCount" -> unconfirmed,
          "unconfirmed_count" -> unconfirmed
        ))
      }
  }

  private trait NotificationUserActionSupport { self: ActionCall =>
    protected final def _authenticated_subject: Consequence[SecuritySubject] = {
      val subject = SecuritySubject.current(using executionContext)
      if (subject.isAuthenticated)
        Consequence.success(subject)
      else
        Consequence.operationInvalid("notification user operation requires an authenticated subject")
    }

    protected final def _notification_query(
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

    protected final def _notification_filter_query(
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

    protected final def _search_notifications(
      source: Record
    ): ExecUowM[Vector[NotificationEntity]] =
      for {
        fields <- exec_pure(EntityQueryFieldResolver(core.component, "Notification"))
        query = EntityQuery[NotificationEntity](
          NotificationQuery.collectionId,
          fields.rewrite(Query.fromRecord(_notification_query(source))),
          scope = EntitySearchScope.Store,
          visibilityScope = Some(EntityVisibilityScope.Admin)
        )
        result <- entity_search[NotificationEntity](query)
      } yield result.data.map(n => n.withId(_canonical_id(n.id)))

    protected final def _search_visible_notifications(
      source: Record,
      subject: SecuritySubject
    ): ExecUowM[Vector[NotificationEntity]] =
      for {
        fields <- exec_pure(EntityQueryFieldResolver(core.component, "Notification"))
        filter = Query.toExpr(_notification_filter_query(source))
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
      } yield {
        result.data.map(n => n.withId(_canonical_id(n.id)))
          .filter(_visible_to(_, subject))
          .groupBy(_.id.value)
          .values
          .flatMap(_.headOption)
          .toVector
      }

    protected final def _states_for_user(
      userId: String
    ): ExecUowM[Map[String, NotificationUserStateEntity]] =
      for {
        fields <- exec_pure(EntityQueryFieldResolver(core.component, "NotificationUserState"))
        query = EntityQuery[NotificationUserStateEntity](
          NotificationUserStateQuery.collectionId,
          fields.rewrite(Query.fromRecord(Record.dataAuto("userAccountId" -> userId))),
          scope = EntitySearchScope.Store,
          visibilityScope = Some(EntityVisibilityScope.Admin)
        )
        result <- entity_search[NotificationUserStateEntity](query)
      } yield result.data.map(s => _canonical_state(s).notificationId.value -> _canonical_state(s)).toMap

    protected final def _states_for_notifications(
      userId: String,
      notifications: Vector[NotificationEntity]
    ): ExecUowM[Map[String, NotificationUserStateEntity]] =
      if (notifications.isEmpty)
        exec_pure(Map.empty)
      else
        _states_for_user(userId)

    protected final def _load_my_notification(
      record: Record
    ): ExecUowM[NotificationEntity] =
      for {
        subject <- exec_from(_authenticated_subject)
        ref <- exec_from(_entity_ref(record))
        result <- _search_visible_notifications(Record.empty, subject)
        notification <- exec_from(
          result.find(_.id.value == ref).map(n => Consequence.success(n)).getOrElse(
            Consequence.operationInvalid("notification not found for current user")
          )
        )
      } yield notification

    protected final def _mark_read(
      notification: NotificationEntity,
      subject: SecuritySubject
    ): ExecUowM[NotificationUserStateEntity] =
      for {
        states <- _states_for_user(subject.subjectId)
        now = Instant.now
        state <- _upsert_state(
          notification,
          subject.subjectId,
          states.get(notification.id.value),
          readAt = Some(now),
          dismissedAt = None
        )
      } yield state

    protected final def _dismiss(
      notification: NotificationEntity,
      subject: SecuritySubject
    ): ExecUowM[NotificationUserStateEntity] =
      for {
        states <- _states_for_user(subject.subjectId)
        now = Instant.now
        state <- _upsert_state(
          notification,
          subject.subjectId,
          states.get(notification.id.value),
          readAt = Some(now),
          dismissedAt = Some(now)
        )
      } yield state

    protected final def _upsert_state(
      notification: NotificationEntity,
      userId: String,
      current: Option[NotificationUserStateEntity],
      readAt: Option[Instant],
      dismissedAt: Option[Instant]
    ): ExecUowM[NotificationUserStateEntity] = {
      val now = Instant.now
      current match {
        case Some(state) =>
          val updated = state.copy(
            readAt = state.readAt.orElse(readAt),
            dismissedAt = state.dismissedAt.orElse(dismissedAt),
            updatedAt = Some(now)
          )
          entity_update(updated).map(_ => updated)
        case None =>
          val record = Record.dataAuto(
            "notificationId" -> notification.id,
            "userAccountId" -> userId,
            "readAt" -> readAt,
            "dismissedAt" -> dismissedAt,
            "createdAt" -> now,
            "updatedAt" -> now
          )
          for {
            create <- exec_from(NotificationUserStateCreate.createC(record))
            created <- entity_create(create)
            entity <- exec_from(NotificationUserStateEntity.createC(record ++ Record.dataAuto("id" -> created.id)))
          } yield _canonical_state(entity)
      }
    }

    protected final def _notification_record(
      notification: NotificationEntity,
      state: Option[NotificationUserStateEntity]
    ): Record = {
      val readAt = state.flatMap(_.readAt).orElse(_legacy_direct_read_at(notification, state))
      val dismissedAt = state.flatMap(_.dismissedAt).orElse(_legacy_direct_dismissed_at(notification, state))
      val unread = readAt.isEmpty
      val base = Record(notification.toRecord().fields.filterNot { field =>
        field.key == "read_at" || field.key == "dismissed_at"
      })
      val recipient = notification.recipientUserId.
        map(x => Record.dataAuto("recipient_user_id" -> x)).
        getOrElse(Record.empty)
      base ++ recipient ++ Record.dataAuto(
        "notification_type" -> notification.notificationType,
        "audience_kind" -> _audience_kind(notification),
        "read_at" -> readAt.map(_.toString).getOrElse(""),
        "dismissed_at" -> dismissedAt.map(_.toString).getOrElse(""),
        "read_state" -> (if (unread) "unread" else "read"),
        "unread" -> unread,
        "unread_marker" -> (if (unread) "Unread" else ""),
        "read_state_read_at" -> readAt.map(_.toString).getOrElse(""),
        "dismissed_state_dismissed_at" -> dismissedAt.map(_.toString).getOrElse("")
      )
    }

    protected final def _visible_to(
      notification: NotificationEntity,
      subject: SecuritySubject
    ): Boolean =
      _audience_kind(notification) match {
        case "direct" =>
          notification.recipientUserId.contains(subject.subjectId)
        case "broadcast" =>
          true
        case "multicast" =>
          notification.audienceQueryJson.exists(_matches_audience_query(_, subject))
        case _ =>
          false
      }

    protected final def _is_unread(
      notification: NotificationEntity,
      states: Map[String, NotificationUserStateEntity]
    ): Boolean =
      states.get(notification.id.value).flatMap(_.readAt)
        .orElse(notification.recipientUserId.flatMap(_ => notification.readAt))
        .isEmpty

    protected final def _is_dismissed(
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
      notification.audienceKind.map(_.trim.toLowerCase(java.util.Locale.ROOT)).filter(_.nonEmpty)
        .getOrElse("direct")

    private def _matches_audience_query(
      query: String,
      subject: SecuritySubject
    ): Boolean = {
      val fields = _parse_audience_query(query)
      fields.nonEmpty && fields.forall { case (key, expected) =>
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
        values.contains(expected)
      }
    }

    private def _parse_audience_query(query: String): Map[String, String] = {
      val trimmed = query.trim
      val body =
        if (trimmed.startsWith("{") && trimmed.endsWith("}"))
          trimmed.drop(1).dropRight(1)
        else
          trimmed
      body
        .split("[,&]")
        .toVector
        .flatMap { entry =>
          entry.split("[:=]", 2).toVector match {
            case Vector(k, v) =>
              val key = _unquote(k.trim)
              val value = _unquote(v.trim)
              if (key.nonEmpty && value.nonEmpty) Some(key -> value) else None
            case _ => None
          }
        }
        .toMap
    }

    private def _unquote(value: String): String =
      value.stripPrefix("\"").stripSuffix("\"").stripPrefix("'").stripSuffix("'")

    private def _canonical_id(id: EntityId): EntityId =
      id.copy(collection = NotificationQuery.collectionId)

    private def _canonical_state(state: NotificationUserStateEntity): NotificationUserStateEntity =
      state.copy(id = state.id.copy(collection = NotificationUserStateQuery.collectionId))

    private def _entity_ref(record: Record): Consequence[String] =
      record.getAny("id") match {
        case Some(id: org.goldenport.id.UniversalId) => Consequence.success(id.value)
        case Some(value) if value.toString.trim.nonEmpty => Consequence.success(value.toString.trim)
        case Some(_) => Consequence.operationInvalid("notification id is required")
        case None => Consequence.operationInvalid("notification id is required")
      }

    protected final def _boolean(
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
  private val SummaryQueryName = "notification.getNotificationSummary"

  override def providedKeys: Vector[String] =
    Vector(
      "pageContext.notification.available",
      "pageContext.notification.unconfirmedCount",
      "pageContext.notification.indicatorHidden",
      "pageContext.notification.badgeHidden"
    )

  override def queries(request: WebPageContextRequest): Vector[NamedQuery] =
    request.sessionId.filter(_.nonEmpty) match {
      case Some(sessionId) if request.authenticated =>
        Vector(NamedQuery(
          SummaryQueryName,
          Request.of(
            component = UserNotificationComponent.name,
            service = "Notification",
            operation = "getNotificationSummary",
            properties = List(Property("x-textus-session", sessionId, None))
          ),
          required = false
        ))
      case _ =>
        Vector.empty
    }

  override def resolve(
    request: WebPageContextRequest,
    response: CompositeQueryResponse
  )(using ctx: ExecutionContext): Consequence[WebPageContext] =
    response.optionalRecord(SummaryQueryName) match {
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

final case class TextusUserNotificationProvider(
  component: UserNotificationPrimaryComponent
) extends UserNotificationProvider {
  val name: String = "textus-user-notification"

  def notify(
    request: UserNotificationRequest
  )(using ctx: ExecutionContext): Consequence[UserNotificationResult] = {
    val operation = Request.of(
      component = UserNotificationComponent.name,
      service = "Notification",
      operation = "createNotification",
      properties = _properties(request)
    )
    component.logic.makeOperationRequest(operation).flatMap {
      case action: Action =>
        component.logic.executeAction(action, ctx).map { response =>
          UserNotificationResult(
            accepted = true,
            notificationId = _notification_id(response),
            attributes = Map("provider" -> name)
          )
        }
      case _ =>
        Consequence.operationInvalid("textus-user-notification.createNotification", "operation did not resolve to Action")
    }
  }

  private def _properties(
    request: UserNotificationRequest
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
      Some("metadataJson" -> _metadata_json(request)),
      Some("createdAt" -> java.time.Instant.now.toString),
      None
    ).flatten.map { case (k, v) => Property(k, v, None) }.toList

  private def _metadata_json(
    request: UserNotificationRequest
  ): String = {
    val fields = request.metadata ++ request.correlationId.map("correlationId" -> _)
    fields.toVector.sortBy(_._1).map { case (k, v) =>
      "\"" + _json_escape(k) + "\":\"" + _json_escape(v) + "\""
    }.mkString("{", ",", "}")
  }

  private def _json_escape(value: String): String =
    value.flatMap {
      case '"' => "\\\""
      case '\\' => "\\\\"
      case '\n' => "\\n"
      case '\r' => "\\r"
      case '\t' => "\\t"
      case c => c.toString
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

object UserNotificationPrimaryFactory extends UserNotificationFactoryBase with Component.PrimaryComponentFactory {
  override protected def create_Component(params: ComponentCreate): Component =
    new UserNotificationPrimaryComponent()

  override protected def create_Core(
    params: ComponentCreate,
    comp: Component
  ): Component.Core =
    componentCore(UserNotificationComponent.name, UserNotificationComponent.componentId)
}
