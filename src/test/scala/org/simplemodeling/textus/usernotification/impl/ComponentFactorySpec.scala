package org.simplemodeling.textus.usernotification.impl

import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.context.{ExecutionContext, SecurityContext}
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.cncf.usernotification.UserNotificationRequest
import org.goldenport.protocol.{Property, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.Record
import org.goldenport.configuration.{Configuration, ConfigurationTrace, ResolvedConfiguration}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.usernotification.UserNotificationComponent

final class ComponentFactorySpec extends AnyWordSpec with Matchers {
  "org.simplemodeling.textus.usernotification.impl.ComponentFactory" should {
    "create the primary user notification component" in {
      val bundleFactory = new ComponentFactory()
      val subsystem = new Subsystem(
        name = "user-notification-spec",
        configuration = ResolvedConfiguration(Configuration.empty, ConfigurationTrace.empty)
      )

      val bundle = bundleFactory.create(ComponentCreate(subsystem, ComponentOrigin.Main))

      bundle.primary.name shouldBe "UserNotification"
      bundle.componentlets shouldBe Vector.empty
      bundle.participants.map(_.name) shouldBe Vector("UserNotification")
    }

    "expose a CNCF user notification provider that creates notification records" in {
      val bundleFactory = new ComponentFactory()
      val subsystem = new Subsystem(
        name = "user-notification-spec",
        configuration = ResolvedConfiguration(Configuration.empty, ConfigurationTrace.empty)
      )
      val bundle = bundleFactory.create(ComponentCreate(subsystem, ComponentOrigin.Main))
      subsystem.add(bundle.participants)
      val component = bundle.primary.asInstanceOf[UserNotificationPrimaryComponent]
      given ExecutionContext = component.logic.executionContext()

      val result = component.userNotificationProviders.head.notify(
        UserNotificationRequest(
          recipientUserId = "alice",
          notificationType = "cncf.job",
          channel = "in-app",
          title = "Job succeeded",
          body = "Job job-1 is Succeeded.",
          status = "Queued",
          actionUrl = Some("/web/blog/jobs/job-1"),
          metadata = Map("jobId" -> "job-1", "jobStatus" -> "Succeeded")
        )
      )

      withClue(result.toString) {
        result.isSuccess shouldBe true
      }
      result.toOption.flatMap(_.notificationId) should not be empty
    }

    "summarize unconfirmed notifications for the authenticated recipient only" in {
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)

      component.userNotificationProviders.head.notify(
        UserNotificationRequest(
          recipientUserId = SecurityContext.Privilege.User.principalId.value,
          notificationType = "cncf.job",
          channel = "in-app",
          title = "Job succeeded",
          body = "Job job-1 is Succeeded.",
          status = "Queued",
          metadata = Map("jobId" -> "job-1")
        )
      ).isSuccess shouldBe true
      component.userNotificationProviders.head.notify(
        UserNotificationRequest(
          recipientUserId = "other-user",
          notificationType = "cncf.job",
          channel = "in-app",
          title = "Other job",
          body = "Job job-2 is Succeeded.",
          status = "Queued",
          metadata = Map("jobId" -> "job-2")
        )
      ).isSuccess shouldBe true

      val record = _summary(component)

      record.getInt("unconfirmedCount") shouldBe Some(1)
    }

    "reject anonymous notification summary access" in {
      val component = _component()
      given ExecutionContext = ExecutionContext.test(SecurityContext.Privilege.Anonymous)

      val result = _summary_result(component)

      result.isSuccess shouldBe false
    }

    "search current-user notifications and hide other recipients" in {
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)
      val channel = "spec-search"
      _create_notification(component, SecurityContext.Privilege.User.principalId.value, "Mine", channel)
      _create_notification(component, "other-user", "Other", channel)

      val record = _record(_operation(component, "searchMyNotifications", "limit" -> "100", "channel" -> channel))
      val rows = _rows(record)

      rows should have size 1
      rows.head.getString("title") shouldBe Some("Mine")
      rows.head.getString("recipient_user_id") shouldBe Some(SecurityContext.Privilege.User.principalId.value)
    }

    "return an empty current-user notification result when no notifications exist" in {
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)
      val channel = "spec-empty-notifications"

      val record = _record(_operation(component, "searchMyNotifications", "limit" -> "100", "channel" -> channel))

      _rows(record) shouldBe empty
      record.getInt("fetchedCount").orElse(record.getInt("fetched_count")) shouldBe Some(0)
    }

    "load, mark read, and dismiss only current-user notifications" in {
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)
      val channel = "spec-detail"
      _create_notification(component, SecurityContext.Privilege.User.principalId.value, "Readable", channel)
      val id = _rows(_record(_operation(component, "searchMyNotifications", "limit" -> "100", "channel" -> channel))).head.
        getString("id").getOrElse(fail("missing notification id"))

      val loaded = _record(_operation(component, "getMyNotification", "id" -> id))
      loaded.getString("title") shouldBe Some("Readable")
      loaded.getString("read_at") shouldBe empty

      val read = _record(_operation(component, "markNotificationRead", "id" -> id))
      read.getString("read_at") should not be empty

      val dismissed = _record(_operation(component, "dismissNotification", "id" -> id))
      dismissed.getString("dismissed_at") should not be empty

      val hidden = _rows(_record(_operation(component, "searchMyNotifications", "limit" -> "100", "channel" -> channel)))
      hidden shouldBe empty

      val included = _rows(_record(_operation(
        component,
        "searchMyNotifications",
        "limit" -> "100",
        "channel" -> channel,
        "includeDismissed" -> "true"
      )))
      included should have size 1
    }

    "publish a standalone notifications web app contract" in {
      val webDescriptor = scala.io.Source.fromFile("src/main/car/web/web.yaml", "UTF-8").mkString
      val layout = scala.io.Source.fromFile("src/main/web/WEB-INF/layouts/notifications.html", "UTF-8").mkString
      val index = scala.io.Source.fromFile("src/main/web/index.html", "UTF-8").mkString
      val appIndex = scala.io.Source.fromFile("src/main/web/notifications/index.html", "UTF-8").mkString
      val list = scala.io.Source.fromFile("src/main/web/notifications__success.html", "UTF-8").mkString
      val appList = scala.io.Source.fromFile("src/main/web/notifications/notifications__success.html", "UTF-8").mkString
      val detail = scala.io.Source.fromFile("src/main/web/notification__success.html", "UTF-8").mkString
      val appDetail = scala.io.Source.fromFile("src/main/web/notifications/notification__success.html", "UTF-8").mkString

      webDescriptor should include ("name: notifications")
      webDescriptor should include ("route: /web/notifications")
      webDescriptor should include ("layout: notifications")
      webDescriptor should include ("composition: article")
      webDescriptor should include ("routes:")
      webDescriptor should include ("path: /web/notifications")
      webDescriptor should include ("component: textus-user-notification")
      webDescriptor should include ("search-my-notifications: protected")
      webDescriptor should include ("notificationType:")
      webDescriptor should include ("values: [cncf.job]")
      webDescriptor should include ("channel:")
      webDescriptor should include ("values: [in-app]")
      webDescriptor should include ("mark-notification-read: protected")
      layout should include ("${content}")
      layout should include ("${partial.navigation}")
      index should include ("<select class=\"form-select\" id=\"notification-type\" name=\"notificationType\">")
      index should include ("<select class=\"form-select\" id=\"notification-channel\" name=\"channel\">")
      index should include ("/form/textus-user-notification/notification/search-my-notifications")
      appIndex should include ("/form/textus-user-notification/notification/search-my-notifications")
      appIndex should include ("All notification types")
      appIndex should include ("All channels")
      list should include ("<textus:card-list")
      list should include ("<select class=\"form-select\" id=\"notification-result-type\" name=\"notificationType\">")
      list should include ("<select class=\"form-select\" id=\"notification-result-channel\" name=\"channel\">")
      appList should include ("<textus:card-list")
      detail should include ("/form/textus-user-notification/notification/mark-notification-read")
      detail should include ("/form/textus-user-notification/notification/dismiss-notification")
      appDetail should include ("/form/textus-user-notification/notification/mark-notification-read")
      appDetail should include ("/form/textus-user-notification/notification/dismiss-notification")
    }

    "be registered for class-dir ServiceLoader discovery" in {
      val resourceName = "META-INF/services/org.goldenport.cncf.component.Component$BundleFactory"
      val resource = Option(getClass.getClassLoader.getResourceAsStream(resourceName)).getOrElse(
        fail(s"missing ServiceLoader resource: $resourceName")
      )
      val content =
        scala.io.Source.fromInputStream(resource, "UTF-8").mkString.trim

      content shouldBe "org.simplemodeling.textus.usernotification.impl.ComponentFactory"
    }
  }

  private def _component(): UserNotificationPrimaryComponent = {
    val bundleFactory = new ComponentFactory()
    val subsystem = new Subsystem(
      name = "user-notification-spec",
      configuration = ResolvedConfiguration(Configuration.empty, ConfigurationTrace.empty)
    )
    val bundle = bundleFactory.create(ComponentCreate(subsystem, ComponentOrigin.Main))
    subsystem.add(bundle.participants)
    bundle.primary.asInstanceOf[UserNotificationPrimaryComponent]
  }

  private def _summary(
    component: UserNotificationPrimaryComponent
  )(using ExecutionContext): Record =
    _summary_result(component).TAKE match {
      case OperationResponse.RecordResponse(record) => record
      case other => fail(s"expected record response but got $other")
    }

  private def _summary_result(
    component: UserNotificationPrimaryComponent
  )(using ctx: ExecutionContext) = {
    val request = Request.of(
      component = UserNotificationComponent.name,
      service = "Notification",
      operation = "getNotificationSummary"
    )
    val action = component.logic.makeOperationRequest(request).TAKE
    component.logic.executeAction(action.asInstanceOf[org.goldenport.cncf.action.Action], ctx)
  }

  private def _operation(
    component: UserNotificationPrimaryComponent,
    operation: String,
    properties: (String, String)*
  )(using ctx: ExecutionContext) = {
    val request = Request.of(
      component = UserNotificationComponent.name,
      service = "Notification",
      operation = operation,
      properties = properties.map { case (k, v) => Property(k, v, None) }.toList
    )
    val action = component.logic.makeOperationRequest(request).TAKE
    component.logic.executeAction(action.asInstanceOf[org.goldenport.cncf.action.Action], ctx)
  }

  private def _create_notification(
    component: UserNotificationPrimaryComponent,
    recipientUserId: String,
    title: String,
    channel: String = "in-app"
  )(using ExecutionContext): String = {
    val result = component.userNotificationProviders.head.notify(
      UserNotificationRequest(
        recipientUserId = recipientUserId,
        notificationType = "cncf.job",
        channel = channel,
        title = title,
        body = s"$title body",
        status = "Queued",
        metadata = Map("title" -> title)
      )
    )
    result.toOption.flatMap(_.notificationId).getOrElse(fail(s"notification create failed: $result"))
  }

  private def _record(result: org.goldenport.Consequence[OperationResponse]): Record =
    result.TAKE match {
      case OperationResponse.RecordResponse(record) => record
      case other => fail(s"expected record response but got $other")
    }

  private def _rows(record: Record): Vector[Record] =
    record.getVector("data").getOrElse(Vector.empty).collect { case r: Record => r }

  private def _with_privilege(
    context: ExecutionContext,
    privilege: SecurityContext.Privilege
  ): ExecutionContext = {
    lazy val secured = ExecutionContext.withSecurityContext(
      context,
      SecurityContext(
        principal = new org.goldenport.cncf.context.Principal {
          def id: org.goldenport.cncf.context.PrincipalId = privilege.principalId
          def attributes: Map[String, String] =
            privilege.attributes + ("authenticated" -> "true")
        },
        capabilities = privilege.capabilities,
        level = privilege.level,
        subjectKind = privilege.subjectKind
      )
    )
    lazy val rebound: ExecutionContext =
      ExecutionContext.withRuntimeContext(secured, runtime)
    lazy val runtime =
      secured.runtime.withUnitOfWorkContext(rebound, "user-notification-component-factory-spec")
    rebound
  }
}
