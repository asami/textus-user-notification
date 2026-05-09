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

    "show broadcast and multicast notifications without duplicating notification bodies" in {
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)
      val channel = "spec-audience"
      _create_audience_notification(component, "Broadcast", channel, "broadcast")
      _create_audience_notification(
        component,
        "Multicast",
        channel,
        "multicast",
        audienceQueryJson = Some(s"""{"subjectId":"${SecurityContext.Privilege.User.principalId.value}"}""")
      )
      _create_audience_notification(component, "Other multicast", channel, "multicast", audienceQueryJson = Some("""{"subjectId":"other"}"""))

      val rows = _rows(_record(_operation(component, "searchMyNotifications", "limit" -> "100", "channel" -> channel)))

      rows.map(_.getString("title")).toSet shouldBe Set(Some("Broadcast"), Some("Multicast"))
      rows.foreach { row =>
        row.getString("recipient_user_id") shouldBe empty
        row.getString("unread_marker") shouldBe Some("Unread")
      }
    }

    "return an empty current-user notification result when no notifications exist" in {
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)
      val channel = "spec-empty-notifications"

      val record = _record(_operation(component, "searchMyNotifications", "limit" -> "100", "channel" -> channel))

      _rows(record) shouldBe empty
      record.getInt("fetchedCount").orElse(record.getInt("fetched_count")) shouldBe Some(0)
      record.getInt("unreadCount").orElse(record.getInt("unread_count")) shouldBe Some(0)
      record.getString("view_mode") shouldBe Some("unread")
      record.getBoolean("can_mark_all_read").orElse(record.getBoolean("canMarkAllRead")) shouldBe empty
      record.getString("mark_all_read_disabled") shouldBe empty
      record.getString("unread_filter_class") shouldBe empty
      record.getString("all_filter_class") shouldBe empty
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
      loaded.getString("read_at") should not be empty
      loaded.getString("read_state_read_at") should not be empty

      val read = _record(_operation(component, "markNotificationRead", "id" -> id))
      read.getString("read_at") should not be empty
      read.getString("read_state_read_at") should not be empty

      val dismissed = _record(_operation(component, "dismissNotification", "id" -> id))
      dismissed.getString("dismissed_at") should not be empty
      dismissed.getString("dismissed_state_dismissed_at") should not be empty

      val hidden = _rows(_record(_operation(component, "searchMyNotifications", "limit" -> "100", "channel" -> channel)))
      hidden shouldBe empty

      val included = _rows(_record(_operation(
        component,
        "searchMyNotifications",
        "limit" -> "100",
        "channel" -> channel,
        "unreadOnly" -> "false",
        "includeDismissed" -> "true"
      )))
      included should have size 1
    }

    "mark all current-user notifications read" in {
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)
      val channel = "spec-mark-all"
      _create_notification(component, SecurityContext.Privilege.User.principalId.value, "One", channel)
      _create_audience_notification(component, "All users", channel, "broadcast")

      val before = _summary(component, "channel" -> channel)
      before.getInt("unconfirmedCount") shouldBe Some(2)

      val marked = _record(_operation(component, "markAllMyNotificationsRead", "channel" -> channel))
      marked.getInt("markedCount").orElse(marked.getInt("marked_count")) shouldBe Some(2)
      marked.getInt("unconfirmedCount").orElse(marked.getInt("unconfirmed_count")) shouldBe Some(0)

      val unread = _rows(_record(_operation(component, "searchMyNotifications", "limit" -> "100", "channel" -> channel)))
      unread shouldBe empty
      val all = _rows(_record(_operation(
        component,
        "searchMyNotifications",
        "limit" -> "100",
        "channel" -> channel,
        "unreadOnly" -> "false"
      )))
      all should have size 2
      val allRecord = _record(_operation(
        component,
        "searchMyNotifications",
        "limit" -> "100",
        "channel" -> channel,
        "unreadOnly" -> "false"
      ))
      allRecord.getInt("unreadCount").orElse(allRecord.getInt("unread_count")) shouldBe Some(0)
      allRecord.getString("view_mode") shouldBe Some("all")
      allRecord.getBoolean("can_mark_all_read").orElse(allRecord.getBoolean("canMarkAllRead")) shouldBe empty
      allRecord.getString("mark_all_read_disabled") shouldBe empty
      allRecord.getString("unread_filter_class") shouldBe empty
      allRecord.getString("all_filter_class") shouldBe empty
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
      val forbidden = scala.io.Source.fromFile("src/main/web/notifications/__403.html", "UTF-8").mkString
      val adminPage = scala.io.Source.fromFile("src/main/web/admin/notifications.html", "UTF-8").mkString

      webDescriptor should include ("name: notifications")
      webDescriptor should include ("route: /web/notifications")
      webDescriptor should include ("layout: notifications")
      webDescriptor should include ("composition: article")
      webDescriptor should include ("routes:")
      webDescriptor should include ("path: /web/notifications")
      webDescriptor should include ("component: textus-user-notification")
      webDescriptor should include ("search-my-notifications: protected")
      webDescriptor should include ("authorization:")
      webDescriptor should include ("textus-user-notification.notification.search-my-notifications:")
      webDescriptor should include ("requireAuthenticated: true")
      webDescriptor should include ("notificationType:")
      webDescriptor should include ("values: [cncf.job]")
      webDescriptor should include ("channel:")
      webDescriptor should include ("values: [in-app]")
      webDescriptor should include ("mark-notification-read: protected")
      webDescriptor should include ("mark-all-my-notifications-read: protected")
      webDescriptor should include ("successRedirect: /web/notifications")
      webDescriptor should include ("pages:")
      webDescriptor should include ("Notification Admin")
      webDescriptor should include ("/web/textus-user-notification/admin/notifications")
      webDescriptor should include ("audience: application")
      webDescriptor should include ("entity.notification_user_state:")
      layout should include ("${content}")
      layout should include ("${partial.navigation}")
      index should include ("<textus:operation-result")
      index should include ("""component="textus-user-notification"""")
      index should include ("""operation="search-my-notifications"""")
      index should include ("""debug-label="Notifications list"""")
      index should include ("""textus.form.page="notifications"""")
      index should include ("""unreadOnly="true"""")
      index should not include ("notificationType")
      index should not include ("notification-channel")
      appIndex should include ("<textus:operation-result")
      appIndex should include ("""operation="search-my-notifications"""")
      appIndex should include ("""debug-label="Notifications list"""")
      appIndex should include ("""textus.form.page="notifications"""")
      appIndex should include ("""unreadOnly="true"""")
      appIndex should not include ("All notification types")
      appIndex should not include ("All channels")
      list should include ("<textus:card-list")
      list should include ("""href="/web/notifications"""")
      list should include ("""href="/web/notifications?unreadOnly=false"""")
      list should include ("""total="result.body.data.total_count"""")
      list should include ("Unread")
      list should include ("All")
      list should include ("""data-notification-view="${result.body.data.view_mode}"""")
      list should include ("notification-view-unread")
      list should include ("notification-view-all")
      list should not include ("result.body.data.unread_filter_class")
      list should not include ("result.body.data.all_filter_class")
      list should include ("""data-notification-unread-count="${result.body.data.unread_count}"""")
      list should include ("notification-mark-all-read-enabled")
      list should include ("""notification-mark-all-read-disabled" type="button" disabled""")
      list should not include ("result.body.data.mark_all_read_disabled")
      list should not include ("notification-result-type")
      list should not include ("notification-result-channel")
      list should include ("/form/textus-user-notification/notification/mark-all-my-notifications-read")
      appList should include ("<textus:card-list")
      appList should include ("""href="/web/notifications"""")
      appList should include ("""href="/web/notifications?unreadOnly=false"""")
      appList should include ("""total="result.body.data.total_count"""")
      detail should include ("/form/textus-user-notification/notification/dismiss-notification")
      detail should include ("/web/notifications")
      appDetail should include ("/form/textus-user-notification/notification/dismiss-notification")
      appDetail should include ("/web/notifications")
      forbidden should include ("Sign in required")
      forbidden should include ("/web/textus-user-account/signin?returnTo=%2Fweb%2Fnotifications")
      adminPage should include ("Notification Admin")
      adminPage should include ("card")
      adminPage should include ("/web/textus-user-notification/admin/entities/notification")
      adminPage should include ("/web/textus-user-notification/admin/entities/notification_delivery_attempt")
      adminPage should include ("/web/textus-user-notification/admin/entities/notification_preference")
      adminPage should include ("/web/textus-user-notification/admin/entities/notification_user_state")
      adminPage should include ("""method="get"""")
      adminPage should include ("Filter notifications")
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
    component: UserNotificationPrimaryComponent,
    properties: (String, String)*
  )(using ExecutionContext): Record =
    _summary_result(component, properties*).TAKE match {
      case OperationResponse.RecordResponse(record) => record
      case other => fail(s"expected record response but got $other")
    }

  private def _summary_result(
    component: UserNotificationPrimaryComponent,
    properties: (String, String)*
  )(using ctx: ExecutionContext) = {
    val request = Request.of(
      component = UserNotificationComponent.name,
      service = "Notification",
      operation = "getNotificationSummary",
      properties = properties.map { case (k, v) => Property(k, v, None) }.toList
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

  private def _create_audience_notification(
    component: UserNotificationPrimaryComponent,
    title: String,
    channel: String,
    audienceKind: String,
    audienceQueryJson: Option[String] = None
  )(using ExecutionContext): String = {
    val properties =
      Vector(
        "audienceKind" -> audienceKind,
        "notificationType" -> "cncf.job",
        "channel" -> channel,
        "title" -> title,
        "body" -> s"$title body",
        "status" -> "Queued"
      ) ++ audienceQueryJson.map("audienceQueryJson" -> _)
    _operation(component, "createNotification", properties*).TAKE match {
      case OperationResponse.Scalar(value) => value.toString
      case OperationResponse.RecordResponse(record) =>
        record.getString("id").getOrElse(fail(s"missing notification id: $record"))
      case other => fail(s"expected notification create response but got $other")
    }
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
