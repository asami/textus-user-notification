package org.simplemodeling.textus.usernotification.impl

import org.goldenport.Consequence
import org.goldenport.cncf.action.Action
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentId}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.usernotification.{UserNotificationProvider, UserNotificationRequest, UserNotificationResult}
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.simplemodeling.textus.usernotification.UserNotificationComponent

final class ComponentFactory extends Component.BundleFactory {
  def primaryFactory: Component.PrimaryComponentFactory =
    UserNotificationPrimaryFactory

  override def componentletFactories: Vector[Component.ComponentletFactory] =
    Vector.empty
}

abstract class UserNotificationFactoryBase extends UserNotificationComponent.Factory {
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
