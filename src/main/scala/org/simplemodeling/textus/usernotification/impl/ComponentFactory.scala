package org.simplemodeling.textus.usernotification.impl

import cats.syntax.all.*
import org.goldenport.Consequence
import org.goldenport.cncf.action.{Action, ActionCall}
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentId}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.directive.Query
import org.goldenport.cncf.entity.{EntityQuery, EntitySearchScope, EntityVisibilityScope}
import org.goldenport.cncf.entity.runtime.EntityQueryFieldResolver
import org.goldenport.cncf.security.SecuritySubject
import org.goldenport.cncf.unitofwork.ExecUowM
import org.goldenport.cncf.usernotification.{UserNotificationProvider, UserNotificationRequest, UserNotificationResult}
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.Record
import org.simplemodeling.model.datatype.EntityId
import org.simplemodeling.textus.usernotification.UserNotificationComponent
import org.simplemodeling.textus.usernotification.entity.{Notification as NotificationEntity}
import org.simplemodeling.textus.usernotification.entity.query.{Notification as NotificationQuery}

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
  }

  private final case class GetNotificationSummaryActionCallImpl(
    core: ActionCall.Core,
    override val action: UserNotificationComponent.NotificationService.GetNotificationSummary
  ) extends UserNotificationComponent.NotificationService.GetNotificationSummaryActionCall
      with NotificationUserActionSupport {
    protected def build_Program: ExecUowM[OperationResponse] =
      for {
        subject <- exec_from(_authenticated_subject)
        fields <- exec_pure(EntityQueryFieldResolver(core.component, "Notification"))
        query = EntityQuery[NotificationEntity](
          NotificationQuery.collectionId,
          fields.rewrite(Query.fromRecord(_summary_query(subject.subjectId, action.record))),
          scope = EntitySearchScope.Store,
          visibilityScope = Some(EntityVisibilityScope.Admin)
        )
        result <- entity_search[NotificationEntity](query)
      } yield {
        val count = result.data.count(n =>
          n.recipientUserId == subject.subjectId &&
            n.readAt.isEmpty &&
            n.dismissedAt.isEmpty
        )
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
        fields <- exec_pure(EntityQueryFieldResolver(core.component, "Notification"))
        query = EntityQuery[NotificationEntity](
          NotificationQuery.collectionId,
          fields.rewrite(Query.fromRecord(_my_notifications_query(subject.subjectId, action.record))),
          scope = EntitySearchScope.Store,
          visibilityScope = Some(EntityVisibilityScope.Admin)
        )
        result <- entity_search[NotificationEntity](query)
      } yield {
        val unreadOnly = _boolean(action.record, "unreadOnly").getOrElse(false)
        val includeDismissed = _boolean(action.record, "includeDismissed").getOrElse(false)
        val offset = action.record.getInt("offset").getOrElse(0).max(0)
        val limit = action.record.getInt("limit").getOrElse(100).max(0)
        val filteredAll = result.data.filter { n =>
          n.recipientUserId == subject.subjectId &&
            (includeDismissed || n.dismissedAt.isEmpty) &&
            (!unreadOnly || n.readAt.isEmpty)
        }
        val filtered = filteredAll.drop(offset).take(limit)
        OperationResponse(result.copy(
          data = filtered,
          offset = Some(offset),
          limit = Some(limit),
          fetchedCount = filtered.size,
          totalCount = Some(filteredAll.size)
        ).toRecord())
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
      } yield OperationResponse(notification.toRecord())
  }

  private final case class MarkNotificationReadActionCallImpl(
    core: ActionCall.Core,
    override val action: UserNotificationComponent.NotificationService.MarkNotificationRead
  ) extends UserNotificationComponent.NotificationService.MarkNotificationReadActionCall
      with NotificationUserActionSupport {
    protected def build_Program: ExecUowM[OperationResponse] =
      for {
        notification <- _load_my_notification(action.record)
        updated = notification.copy(
          readAt = notification.readAt.orElse(Some(java.time.Instant.now)),
          status = if (notification.status.trim.isEmpty) "Read" else notification.status
        )
        _ <- entity_update(updated)
      } yield OperationResponse(updated.toRecord())
  }

  private final case class DismissNotificationActionCallImpl(
    core: ActionCall.Core,
    override val action: UserNotificationComponent.NotificationService.DismissNotification
  ) extends UserNotificationComponent.NotificationService.DismissNotificationActionCall
      with NotificationUserActionSupport {
    protected def build_Program: ExecUowM[OperationResponse] =
      for {
        notification <- _load_my_notification(action.record)
        now = java.time.Instant.now
        updated = notification.copy(
          readAt = notification.readAt.orElse(Some(now)),
          dismissedAt = notification.dismissedAt.orElse(Some(now)),
          status = "Dismissed"
        )
        _ <- entity_update(updated)
      } yield OperationResponse(updated.toRecord())
  }

  private trait NotificationUserActionSupport { self: ActionCall =>
    protected final def _authenticated_subject: Consequence[SecuritySubject] = {
      val subject = SecuritySubject.current(using executionContext)
      if (subject.isAuthenticated)
        Consequence.success(subject)
      else
        Consequence.operationInvalid("notification user operation requires an authenticated subject")
    }

    protected final def _summary_query(
      principalId: String,
      source: Record
    ): Record = {
      val fields =
        Vector(
          Some("recipientUserId" -> principalId),
          source.getString("channel").filter(_.trim.nonEmpty).map("channel" -> _)
        ).flatten
      Record.dataAuto(fields*)
    }

    protected final def _my_notifications_query(
      principalId: String,
      source: Record
    ): Record = {
      val fields =
        Vector(
          Some("recipientUserId" -> principalId),
          source.getString("notificationType").filter(_.trim.nonEmpty).map("notificationType" -> _),
          source.getString("channel").filter(_.trim.nonEmpty).map("channel" -> _),
          source.getString("status").filter(_.trim.nonEmpty).map("status" -> _)
        ).flatten
      Record.dataAuto(fields*)
    }

    protected final def _load_my_notification(
      record: Record
    ): ExecUowM[NotificationEntity] =
      for {
        subject <- exec_from(_authenticated_subject)
        ref <- exec_from(_entity_ref(record))
        fields <- exec_pure(EntityQueryFieldResolver(core.component, "Notification"))
        query = EntityQuery[NotificationEntity](
          NotificationQuery.collectionId,
          fields.rewrite(Query.fromRecord(_summary_query(subject.subjectId, Record.empty))),
          scope = EntitySearchScope.Store,
          visibilityScope = Some(EntityVisibilityScope.Admin)
        )
        result <- entity_search[NotificationEntity](query)
        notification <- exec_from(
          result.data.find(n => n.id.value == ref).map(n => Consequence.success(n.withId(_canonical_id(n.id)))).getOrElse(
            Consequence.operationInvalid("notification not found for current user")
          )
        )
      } yield notification

    private def _canonical_id(id: EntityId): EntityId =
      id.copy(collection = NotificationQuery.collectionId)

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
