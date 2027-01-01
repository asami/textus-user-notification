/*
 * @since   Aug.  8, 2026
 * @version Dec. 28, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.usernotification.impl

import java.nio.file.{Files, Path}
import java.time.{Clock, Instant, ZoneOffset}
import java.util.Locale

import cats.data.NonEmptyVector
import scala.concurrent.{Await, Future}
import scala.concurrent.duration.*

import org.goldenport.Consequence
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentId, ComponentInit, ComponentInstanceId, ComponentOrigin}
import org.goldenport.cncf.context.{DataStoreContext, EntityStoreContext, ExecutionContext, PrincipalId, RuntimeContext, ScopeContext, ScopeKind, SecurityContext, SessionContext}
import org.goldenport.cncf.datastore.{DataStore, DataStoreSpace}
import org.goldenport.cncf.datastore.sql.SqlDataStore
import org.goldenport.cncf.entity.EntityStoreSpace
import org.goldenport.cncf.http.WebPageContextRequest
import org.goldenport.cncf.security.{AuthenticationProvider, AuthenticationRequest, AuthenticationResult, IngressSecurityResolver, SecuritySubject}
import org.goldenport.cncf.subsystem.{
  GenericSubsystemAuthenticationBinding,
  GenericSubsystemAuthenticationProviderBinding,
  GenericSubsystemComponentBinding,
  GenericSubsystemDescriptor,
  GenericSubsystemSecurityBinding,
  Subsystem,
  SubsystemUserMode
}
import org.goldenport.cncf.testutil.RuntimeBindingAdmissionFixture
import org.goldenport.cncf.testutil.ExecutionContextTestFixture
import org.goldenport.cncf.usernotification.UserNotificationRequest
import org.goldenport.protocol.{Property, Protocol, Request}
import org.goldenport.protocol.operation.OperationResponse
import org.goldenport.record.Record
import org.goldenport.record.io.RecordEncoder
import org.goldenport.configuration.{Configuration, ConfigurationTrace, ConfigurationValue, ResolvedConfiguration}
import org.goldenport.datatype.{I18nString, I18nText, I18nTitle}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.usernotification.UserNotificationComponent
import org.simplemodeling.textus.usernotification.entity.query.Notification as NotificationQuery
import org.simplemodeling.textus.usernotification.value.{CreateNotification, CreateNotificationPreference, UserNotificationAudienceKind, UserNotificationChannel, UserNotificationDeliveryResultStatus, UserNotificationPriority, UserNotificationStatus}

final class ComponentFactorySpec extends AnyWordSpec with Matchers with GivenWhenThen {
  private def _metadata(example: String) = afterWord(
    s"in spec:phase-56-component-identity-project-contract, example:$example, rules:CID07-R1, phase:56, slice:CID-07C"
  )

  private def _example(example: String, title: String)(body: => Any): Unit =
    s"$example $title" must _metadata(example) {
      title in body
    }

  "org.simplemodeling.textus.usernotification.impl.ComponentFactory" should {
    "describe generated model contracts" which {
    _example("E1", "expose audience, channel, and priority as closed generated powertypes") {
      Given("the notification powertypes generated from CML")

      When("canonical and unknown external values are resolved")
      val direct = UserNotificationAudienceKind.from("direct")
      val channel = UserNotificationChannel.from("in_app")
      val priority = UserNotificationPriority.from("urgent")

      Then("only the declared finite vocabularies are accepted")
      direct shouldBe Some(UserNotificationAudienceKind.direct)
      channel shouldBe Some(UserNotificationChannel.in_app)
      priority shouldBe Some(UserNotificationPriority.urgent)
      UserNotificationAudienceKind.from("segment") shouldBe None
      UserNotificationChannel.from("in-app") shouldBe None
      UserNotificationChannel.from("custom-provider") shouldBe None
      UserNotificationPriority.from("critical") shouldBe None

      And("generated operation input construction rejects those values")
      _create_notification_input("segment", "in_app", "normal").isFaillure shouldBe true
      _create_notification_input("direct", "custom-provider", "normal").isFaillure shouldBe true
      _create_notification_input("direct", "in_app", "critical").isFaillure shouldBe true
    }

    _example("E2", "expose notification lifecycle and delivery outcomes as separate generated contracts") {
      Given("the notification lifecycle states, delivery outcomes, and state-machine metadata generated from CML")
      val component = new UserNotificationComponent()

      When("canonical and undeclared states are resolved")
      val lifecycle = component.stateMachineDefinitions.find(_.name == "notificationLifecycle").getOrElse(
        fail("notificationLifecycle state-machine metadata is missing")
      )
      val transitionevents = component.stateMachineTransitionRules.map(_.eventName)
      val deliverystatus = UserNotificationComponent.DeliveryService.CreateDeliveryAttemptOperation.
        specification.request.parameters.find(_.name == "status").getOrElse(
          fail("createDeliveryAttempt status parameter metadata is missing")
        )
      val cmldeliverystatus = component.operationDefinitions.find(_.name == "createDeliveryAttempt").flatMap(
        _.parameters.find(_.name == "status")
      ).getOrElse(fail("createDeliveryAttempt CML status parameter metadata is missing"))

      Then("notification state is a closed lifecycle vocabulary with explicit transition events")
      UserNotificationStatus.from("Queued") shouldBe Some(UserNotificationStatus.Queued)
      UserNotificationStatus.from("Delivered") shouldBe Some(UserNotificationStatus.Delivered)
      UserNotificationStatus.from("Read") shouldBe None
      lifecycle.states shouldBe Vector("Queued", "Sending", "Sent", "Delivered", "Failed", "Canceled")
      lifecycle.events shouldBe Vector("beginDelivery", "cancel", "acceptDelivery", "confirmDelivery", "failDelivery", "retry")
      transitionevents should contain theSameElementsAs Vector(
        "beginDelivery",
        "cancel",
        "acceptDelivery",
        "confirmDelivery",
        "failDelivery",
        "cancel",
        "confirmDelivery",
        "failDelivery",
        "retry",
        "cancel"
      )

      And("delivery-attempt status is an independent closed result vocabulary")
      UserNotificationDeliveryResultStatus.from("Pending") shouldBe Some(UserNotificationDeliveryResultStatus.Pending)
      UserNotificationDeliveryResultStatus.from("Succeeded") shouldBe Some(UserNotificationDeliveryResultStatus.Succeeded)
      UserNotificationDeliveryResultStatus.from("Queued") shouldBe None
      cmldeliverystatus.datatype shouldBe "UserNotificationDeliveryResultStatus"
      deliverystatus.datatype.name shouldBe "usernotificationdeliveryresultstatus"
    }

    }

    "execute notification component workflows" which {

    _example("E3", "create the primary user notification component") {
      Given("a UserNotification bundle factory and subsystem")
      val bundlefactory = new ComponentFactory()
      val subsystem = new Subsystem(
        name = "user-notification-spec",
        configuration = ResolvedConfiguration(Configuration.empty, ConfigurationTrace.empty)
      )

      When("the primary bundle is created")
      val bundle = bundlefactory.create(ComponentCreate(subsystem, ComponentOrigin.Main))

      Then("the bundle contains only the primary UserNotification component")
      bundle.primary.name shouldBe "org.simplemodeling.textus.UserNotification"
      bundle.componentlets shouldBe Vector.empty
      bundle.participants.map(_.name) shouldBe
        Vector("org.simplemodeling.textus.UserNotification")
    }

    _example("E4", "expose a CNCF user notification provider that creates notification records") {
      Given("an assembled UserNotification component")
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.System)

      When("the CNCF notification provider receives a notification request")
      val result = component.userNotificationProviders.head.notify(
        UserNotificationRequest(
          recipientUserId = "alice",
          notificationType = "cncf.job",
          channel = "in_app",
          title = "Job succeeded",
          body = "Job job-1 is Succeeded.",
          status = "Queued",
          actionUrl = Some("/web/blog/jobs/job-1"),
          metadata = Map("jobId" -> "job-1", "jobStatus" -> "Succeeded")
        )
      )

      Then("the request is accepted and persisted with an identifier")
      withClue(result.toString) {
        result.isSuccess shouldBe true
      }
      result.toOption.flatMap(_.notificationId) should not be empty
    }

    _example("E5", "enforce notification lifecycle transitions at the entity update boundary") {
      Given("a queued notification managed by the generated lifecycle state machine")
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.System)
      val id = _create_notification(component, "lifecycle-user", "Lifecycle")

      When("the notification advances through a declared transition and then attempts an undeclared transition")
      val accepted = _entity_operation(component, "updateNotification", "id" -> id, "status" -> "Sending")
      val acceptedrecord = _record(_operation(component, "getNotification", "id" -> id))
      val rejectedid = _create_notification(component, "lifecycle-user", "Rejected lifecycle")
      val rejected = _entity_operation(component, "updateNotification", "id" -> rejectedid, "status" -> "Delivered")

      Then("the declared transition succeeds, the invalid transition fails, and persisted state remains valid")
      accepted shouldBe a[Consequence.Success[_]]
      _status_name(acceptedrecord) shouldBe Some("Sending")
      rejected shouldBe a[Consequence.Failure[_]]
    }

    _example("E6", "store relative and absolute action references as generated URI values") {
      Given("a UserNotification component and URI-shaped action references")
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.System)
      val relative = "/web/blog/jobs/job-1"
      val absolute = "https://example.com/jobs/job-1"

      When("a relative application route is created through the notification provider")
      val result = component.userNotificationProviders.head.notify(UserNotificationRequest(
        recipientUserId = "uri-user",
        notificationType = "cncf.job",
        channel = "in_app",
        title = "URI notification",
        body = "This notification has an application-relative action reference.",
        actionUrl = Some(relative)
      ))
      val id = result.toOption.flatMap(_.notificationId).getOrElse(fail(s"notification create failed: $result"))
      val stored = _record(_operation(component, "getNotification", "id" -> id))
      val absoluteinput = _create_notification_input("direct", "in_app", "normal", Some(absolute))
      val malformedinput = _create_notification_input("direct", "in_app", "normal", Some("not a URI"))

      Then("the generated URI boundary preserves both forms and rejects invalid syntax")
      stored.getString("actionUrl").orElse(stored.getString("action_url")) shouldBe Some(relative)
      absoluteinput.toOption.flatMap(_.actionUrl).map(_.toString) shouldBe Some(absolute)
      malformedinput.isFaillure shouldBe true
    }

    _example("E7", "preserve locale-aware notification body text through the generated and datastore boundaries") {
      Given("a notification body with Japanese and English locale entries")
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.System)
      val body = I18nText(I18nString(NonEmptyVector(
        Locale.JAPANESE -> "通知本文",
        Vector(Locale.ENGLISH -> "Notification body")
      )))

      When("the generated value crosses its API and datastore boundaries and the create operation stores the notification")
      val generated = _create_notification_input("direct", "in_app", "normal", body = body).TAKE
      val external = generated.toRecord()
      val externalbody = external.getRecord("body").getOrElse(
        fail(s"generated API record must keep body as a locale map: $external")
      )
      val externalreloaded = CreateNotification.createC(external).TAKE
      val reloaded = CreateNotification.createC(generated.toDataStore()).TAKE
      val result = _operation_any(
        component,
        "createNotification",
        "recipientUserId" -> "localized-body-user",
        "notificationType" -> "cncf.job",
        "channel" -> "in_app",
        "title" -> "Localized body",
        "body" -> body,
        "status" -> "Queued"
      )
      val id = result.TAKE match {
        case OperationResponse.Scalar(value) => value.toString
        case OperationResponse.RecordResponse(record) =>
          record.getString("id").getOrElse(fail(s"missing notification id: $record"))
        case other => fail(s"expected notification create response but got $other")
      }
      val stored = _record(_operation(component, "getNotification", "id" -> id))

      Then("all locale entries remain in the canonical generated API and datastore values")
      externalbody.getString("ja") shouldBe Some("通知本文")
      externalbody.getString("en") shouldBe Some("Notification body")
      externalreloaded.body.toI18nString.entries.toVector shouldBe Vector(
        Locale.JAPANESE -> "通知本文",
        Locale.ENGLISH -> "Notification body"
      )
      reloaded.body.toI18nString.entries.toVector shouldBe Vector(
        Locale.JAPANESE -> "通知本文",
        Locale.ENGLISH -> "Notification body"
      )

      And("the API record preserves locale entries while effective display selects the execution locale")
      val storedbody = stored.getRecord("body").getOrElse(
        fail(s"stored API record must keep body as a locale map: $stored")
      )
      storedbody.getString("ja") shouldBe Some("通知本文")
      storedbody.getString("en") shouldBe Some("Notification body")
      _effective_body(stored) shouldBe Some("Notification body")

      And("the generated boundary rejects empty and overlong locale entries")
      val empty = I18nText(I18nString(NonEmptyVector.one(Locale.ENGLISH -> "")))
      val overlong = I18nText(I18nString(NonEmptyVector.one(Locale.ENGLISH -> ("x" * 8193))))
      _create_notification_input("direct", "in_app", "normal", body = empty).isFaillure shouldBe true
      _create_notification_input("direct", "in_app", "normal", body = overlong).isFaillure shouldBe true
    }

    _example("E8", "use the execution clock for persisted notification lifecycle timestamps") {
      Given("an assembled component and an execution context with a fixed clock")
      val component = _component()
      val now = Instant.parse("2026-07-28T09:30:00Z")
      val fixedcontext = _with_clock(
        component.logic.executionContext(),
        Clock.fixed(now, ZoneOffset.UTC)
      )
      given ExecutionContext = _with_privilege(fixedcontext, SecurityContext.Privilege.System)
      val later = now.plusSeconds(60)
      val latercontext = _with_clock(summon[ExecutionContext], Clock.fixed(later, ZoneOffset.UTC))
      val channel = "email"

      When("the provider creates and the operation lifecycle updates a notification")
      val id = _create_notification(component, SecurityContext.Privilege.System.principalId.value, "Clocked", channel)
      val created = _rows(_record(_operation(
        component,
        "searchMyNotifications",
        "limit" -> "100",
        "channel" -> channel
      ))).headOption.getOrElse(fail("missing created notification"))
      val read = _record(_operation(component, "markNotificationRead", "id" -> id))
      val dismissed = _record(_operation(component, "dismissNotification", "id" -> id)(using latercontext))

      Then("creation and reading use the first clock and dismissal preserves their times")
      created.getString("createdAt") shouldBe Some(now.toString)
      created.getString("updatedAt") shouldBe Some(now.toString)
      read.getString("read_at") shouldBe Some(now.toString)
      dismissed.getString("createdAt") shouldBe Some(now.toString)
      dismissed.getString("read_at") shouldBe Some(now.toString)
      dismissed.getString("dismissed_at") shouldBe Some(later.toString)
    }

    _example("E9", "honor a manager-authored disabled preference for another subject") {
      Given("a system-authorized preference for a disabled recipient channel")
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.System)

      val configured = _preference_operation(
        component,
        "createNotificationPreference",
        "userAccountId" -> "disabled-user",
        "notificationType" -> "artscene.exhibition.new",
        "channel" -> "in_app",
        "enabled" -> "false",
        "locale" -> "ja-JP",
        "timeZone" -> "Asia/Tokyo"
      )
      When("the provider evaluates a notification for that recipient")
      val suppressed = component.userNotificationProviders.head.notify(
        UserNotificationRequest(
          recipientUserId = "disabled-user",
          notificationType = "artscene.exhibition.new",
          channel = "in_app",
          title = "新しい展覧会",
          body = "展覧会情報です。"
        )
      )
      val preferences = _rows(_record(_preference_operation(
        component,
        "searchNotificationPreferences",
        "userAccountId" -> "disabled-user",
        "notificationType" -> "artscene.exhibition.new",
        "channel" -> "in_app"
      )))

      Then("the preference is accepted and the notification is terminally suppressed")
      configured.isSuccess shouldBe true
      preferences should have size 1
      preferences.head.getBoolean("enabled") shouldBe Some(false)
      suppressed.toOption.map(_.accepted) shouldBe Some(false)
      suppressed.toOption.flatMap(_.attributes.get("disposition")) shouldBe Some("terminal")
    }

    _example("E10", "parse quiet hours as local times and defer delivery across midnight") {
      Given("an enabled preference whose quiet interval crosses midnight")
      val component = _component()
      val now = Instant.parse("2026-07-28T23:30:00Z")
      val fixedcontext = _with_clock(
        component.logic.executionContext(),
        Clock.fixed(now, ZoneOffset.UTC)
      )
      given ExecutionContext = _with_subject(fixedcontext, "quiet-hours-user")
      val configured = _preference_operation(
        component,
        "createNotificationPreference",
        "userAccountId" -> "quiet-hours-user",
        "notificationType" -> "cncf.job",
        "channel" -> "in_app",
        "enabled" -> "true",
        "quietHoursStart" -> "22:00",
        "quietHoursEnd" -> "07:00",
        "timeZone" -> "UTC"
      )

      When("the provider receives a notification during the quiet interval")
      val result = component.userNotificationProviders.head.notify(UserNotificationRequest(
        recipientUserId = "quiet-hours-user",
        notificationType = "cncf.job",
        channel = "in_app",
        title = "Deferred notification",
        body = "This notification is deferred until quiet hours end."
      ))

      Then("the typed preference is stored and delivery is deferred until its local end time")
      configured.isSuccess shouldBe true
      result.toOption.map(_.accepted) shouldBe Some(false)
      result.toOption.flatMap(_.attributes.get("disposition")) shouldBe Some("retryable")
      result.toOption.flatMap(_.attributes.get("retryAt")) shouldBe Some("2026-07-29T07:00Z")

      And("generated input construction rejects a malformed local time")
      CreateNotificationPreference.createC(Record.dataAuto(
        "userAccountId" -> "quiet-hours-user",
        "notificationType" -> "cncf.job",
        "channel" -> "in_app",
        "enabled" -> true,
        "quietHoursStart" -> "25:00"
      )).isFaillure shouldBe true
    }

    _example("E11", "apply same-day quiet hours and treat equal endpoints as no quiet interval") {
      Given("two enabled preferences using the remaining canonical interval shapes")
      val component = _component()
      val now = Instant.parse("2026-07-28T12:30:00Z")
      val fixedcontext = _with_clock(
        component.logic.executionContext(),
        Clock.fixed(now, ZoneOffset.UTC)
      )
      given ExecutionContext = _with_subject(fixedcontext, "quiet-hours-shapes-user")
      val sameday = _preference_operation(
        component,
        "createNotificationPreference",
        "userAccountId" -> "quiet-hours-shapes-user",
        "notificationType" -> "cncf.same-day",
        "channel" -> "in_app",
        "enabled" -> "true",
        "quietHoursStart" -> "09:00",
        "quietHoursEnd" -> "17:00",
        "timeZone" -> "UTC"
      )
      val equal = _preference_operation(
        component,
        "createNotificationPreference",
        "userAccountId" -> "quiet-hours-shapes-user",
        "notificationType" -> "cncf.equal-endpoints",
        "channel" -> "in_app",
        "enabled" -> "true",
        "quietHoursStart" -> "09:00",
        "quietHoursEnd" -> "09:00",
        "timeZone" -> "UTC"
      )

      When("the provider evaluates both preferences at the same local time")
      val deferred = component.userNotificationProviders.head.notify(UserNotificationRequest(
        recipientUserId = "quiet-hours-shapes-user",
        notificationType = "cncf.same-day",
        channel = "in_app",
        title = "Same-day quiet interval",
        body = "This notification is deferred until the same-day interval ends."
      ))
      val accepted = component.userNotificationProviders.head.notify(UserNotificationRequest(
        recipientUserId = "quiet-hours-shapes-user",
        notificationType = "cncf.equal-endpoints",
        channel = "in_app",
        title = "Equal quiet endpoints",
        body = "This notification is accepted because equal endpoints disable the interval."
      ))

      Then("the same-day interval defers while equal endpoints do not")
      sameday.isSuccess shouldBe true
      equal.isSuccess shouldBe true
      deferred.toOption.map(_.accepted) shouldBe Some(false)
      deferred.toOption.flatMap(_.attributes.get("disposition")) shouldBe Some("retryable")
      deferred.toOption.flatMap(_.attributes.get("retryAt")) shouldBe Some("2026-07-28T17:00Z")
      accepted.toOption.map(_.accepted) shouldBe Some(true)
      accepted.toOption.flatMap(_.attributes.get("retryAt")) shouldBe None
    }

    _example("E12", "upsert one preference per subject, notification type, and channel") {
      Given("an authenticated user and two writes for the same preference identity")
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)
      val currentuserid = SecurityContext.Privilege.User.principalId.value

      val first = _record(_preference_operation(
        component,
        "createNotificationPreference",
        "userAccountId" -> currentuserid,
        "notificationType" -> "artscene.exhibition.new",
        "channel" -> "in_app",
        "enabled" -> "false",
        "locale" -> "en-US",
        "timeZone" -> "UTC"
      ))

      When("the same preference is written again with updated values")
      val second = _record(_preference_operation(
        component,
        "createNotificationPreference",
        "userAccountId" -> currentuserid,
        "notificationType" -> "artscene.exhibition.new",
        "channel" -> "in_app",
        "enabled" -> "true",
        "locale" -> "ja-JP",
        "timeZone" -> "Asia/Tokyo"
      ))
      val preferences = _rows(_record(_preference_operation(
        component,
        "searchNotificationPreferences",
        "notificationType" -> "artscene.exhibition.new",
        "channel" -> "in_app"
      )))
      val allpreferences = _rows(_record(_preference_operation(
        component,
        "searchNotificationPreferences"
      )))

      val accepted = component.userNotificationProviders.head.notify(
        UserNotificationRequest(
          recipientUserId = currentuserid,
          notificationType = "artscene.exhibition.new",
          channel = "in_app",
          title = "新しい展覧会",
          body = "展覧会情報です。"
        )
      )

      Then("the original row is updated and its locale metadata is applied")
      first.getString("id") shouldBe second.getString("id")
      withClue(s"all preferences: $allpreferences") {
        allpreferences should have size 1
        preferences should have size 1
      }
      preferences.head.getBoolean("enabled") shouldBe Some(true)
      accepted.toOption.map(_.accepted) shouldBe Some(true)
      val created = _rows(_record(_operation(
        component,
        "searchMyNotifications",
        "limit" -> "10"
      )))
      created should have size 1
      val metadata = created.head.getRecord("metadata").getOrElse(fail(s"structured metadata is missing: ${created.head}"))
      metadata.getString("notificationLocale") shouldBe Some("ja-JP")
      metadata.getString("notificationTimeZone") shouldBe Some("Asia/Tokyo")
      _operation(
        component,
        "dismissNotification",
        "id" -> created.head.getString("id").getOrElse(fail("notification id is missing"))
      ).isSuccess shouldBe true
    }

    _example("E13", "converge concurrent preference writes on one persistent identity") {
      Given("one component and concurrent writes for the same preference identity")
      val component = _component()
      val currentuserid = SecurityContext.Privilege.User.principalId.value
      given futureexecutioncontext: scala.concurrent.ExecutionContext = scala.concurrent.ExecutionContext.global

      When("the writes race through independent CNCF execution contexts")
      val writes = Await.result(
        Future.traverse((1 to 16).toVector) { index =>
          Future {
            given requestcontext: ExecutionContext =
              _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)
            _preference_operation(
              component,
              "createNotificationPreference",
              "userAccountId" -> currentuserid,
              "notificationType" -> "artscene.exhibition.concurrent",
              "channel" -> "in_app",
              "enabled" -> (index % 2 == 0).toString
            )
          }
        },
        20.seconds
      )
      given operationcontext: ExecutionContext =
        _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)
      val preferences = _rows(_record(_preference_operation(
        component,
        "searchNotificationPreferences",
        "notificationType" -> "artscene.exhibition.concurrent",
        "channel" -> "in_app"
      )))

      Then("every write succeeds and one preference row remains")
      writes.foreach(_.isSuccess shouldBe true)
      val ids = writes.flatMap(_.toOption).map {
        case OperationResponse.RecordResponse(record) =>
          record.getString("id").getOrElse(fail(s"missing preference id: $record"))
        case other =>
          fail(s"expected preference record response but got $other")
      }
      ids.distinct should have size 1
      preferences should have size 1
    }

    _example("E14", "reject ordinary-user access to another subject's preferences") {
      Given("an authenticated ordinary user")
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)

      When("the user creates or searches another subject's preference")
      val create = _preference_operation(
        component,
        "createNotificationPreference",
        "userAccountId" -> "other-user",
        "notificationType" -> "artscene.exhibition.new",
        "channel" -> "in_app",
        "enabled" -> "false"
      )
      val search = _preference_operation(
        component,
        "searchNotificationPreferences",
        "userAccountId" -> "other-user"
      )

      Then("both operations fail at the ownership boundary")
      create.isSuccess shouldBe false
      search.isSuccess shouldBe false
    }

    _example("E15", "summarize unconfirmed notifications for the authenticated recipient only") {
      Given("notifications for the authenticated subject and another recipient")
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)
      val systemcontext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.System)

      component.userNotificationProviders.head.notify(
        UserNotificationRequest(
          recipientUserId = SecurityContext.Privilege.User.principalId.value,
          notificationType = "cncf.job",
          channel = "in_app",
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
          channel = "in_app",
          title = "Other job",
          body = "Job job-2 is Succeeded.",
          status = "Queued",
          metadata = Map("jobId" -> "job-2")
        )
      )(using systemcontext).isSuccess shouldBe true

      When("the authenticated subject requests its notification summary")
      val record = _summary(component)

      Then("only that subject's unconfirmed notification is counted")
      record.getInt("unconfirmedCount") shouldBe Some(1)
    }

    _example("E16", "reject anonymous notification summary access") {
      Given("an anonymous execution context")
      val component = _component()
      given ExecutionContext = ExecutionContext.test(SecurityContext.Privilege.Anonymous)

      When("the anonymous subject requests a notification summary")
      val result = _summary_result(component)

      Then("the request is rejected")
      result.isSuccess shouldBe false
    }

    _example("E17", "search current-user notifications and hide other recipients") {
      Given("one notification for the current user and one for another recipient")
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)
      val channel = "sms"
      _create_notification(component, SecurityContext.Privilege.User.principalId.value, "Mine", channel)
      _create_notification(component, "other-user", "Other", channel)(using
        _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.System)
      )

      When("the current user searches its inbox")
      val record = _record(_operation(component, "searchMyNotifications", "limit" -> "100", "channel" -> channel))
      val rows = _rows(record)

      Then("only the current user's notification is visible")
      rows should have size 1
      _effective_title(rows.head) shouldBe Some("Mine")
      rows.head.getString("recipient_user_id") shouldBe Some(SecurityContext.Privilege.User.principalId.value)
      val json = RecordEncoder.jsonC(RuntimeContext.Context.default.transformRecord(record))
      withClue(json) { json.isSuccess shouldBe true }
    }

    _example("E18", "show broadcast and multicast notifications without duplicating notification bodies") {
      Given("broadcast, matching multicast, and unrelated multicast notifications")
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)
      val channel = "push"
      _create_audience_notification(component, "Broadcast", channel, "broadcast")
      _create_audience_notification(
        component,
        "Multicast",
        channel,
        "multicast",
        audiencequery = Some(Record.dataAuto("subjectId" -> SecurityContext.Privilege.User.principalId.value))
      )
      _create_audience_notification(
        component,
        "Other multicast",
        channel,
        "multicast",
        audiencequery = Some(Record.dataAuto("subjectId" -> "other"))
      )

      When("the current user searches its visible notifications")
      val rows = _rows(_record(_operation(component, "searchMyNotifications", "limit" -> "100", "channel" -> channel)))

      Then("the matching shared notifications appear once without direct recipient ids")
      rows.map(row => _effective_title(row)).toSet shouldBe Set(Some("Broadcast"), Some("Multicast"))
      rows.foreach { row =>
        row.getString("recipient_user_id") shouldBe empty
        row.getString("unread_marker") shouldBe Some("Unread")
      }
    }

    _example("E19", "return an empty current-user notification result when no notifications exist") {
      Given("an authenticated user with no notifications on a channel")
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)
      val channel = "email"

      When("the user searches that empty channel")
      val record = _record(_operation(component, "searchMyNotifications", "limit" -> "100", "channel" -> channel))

      Then("the result reports an empty unread view")
      _expect_canonical_response_keys(record, "data", "totalCount", "unreadCount", "view_mode", "offset", "limit", "fetchedCount")
      _rows(record) shouldBe empty
      record.getInt("totalCount") shouldBe Some(0)
      record.getInt("fetchedCount") shouldBe Some(0)
      record.getInt("unreadCount") shouldBe Some(0)
      record.getString("view_mode") shouldBe Some("unread")
    }

    _example("E20", "load, mark read, and dismiss only current-user notifications") {
      Given("an authenticated user with one visible notification")
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)
      val channel = "sms"
      _create_notification(component, SecurityContext.Privilege.User.principalId.value, "Readable", channel)
      val id = _rows(_record(_operation(component, "searchMyNotifications", "limit" -> "100", "channel" -> channel))).head.
        getString("id").getOrElse(fail("missing notification id"))

      When("the user loads, marks, and dismisses that notification")
      val loaded = _record(_operation(component, "getMyNotification", "id" -> id))
      val read = _record(_operation(component, "markNotificationRead", "id" -> id))
      val dismissed = _record(_operation(component, "dismissNotification", "id" -> id))
      val hidden = _rows(_record(_operation(component, "searchMyNotifications", "limit" -> "100", "channel" -> channel)))
      val included = _rows(_record(_operation(
        component,
        "searchMyNotifications",
        "limit" -> "100",
        "channel" -> channel,
        "unreadOnly" -> "false",
        "includeDismissed" -> "true"
      )))

      Then("read state is recorded, dismissed notifications are hidden by default, and can be included explicitly")
      _effective_title(loaded) shouldBe Some("Readable")
      _effective_body(loaded) shouldBe Some("Readable body")
      loaded.getString("channel") shouldBe Some(channel)
      loaded.getString("status") shouldBe Some("Queued")
      loaded.getString("read_at") should not be empty
      loaded.getString("read_state_read_at") should not be empty
      read.getString("read_at") should not be empty
      read.getString("read_state_read_at") should not be empty
      val json = RecordEncoder.jsonC(RuntimeContext.Context.default.transformRecord(read))
      withClue(json) { json.isSuccess shouldBe true }
      dismissed.getString("dismissed_at") should not be empty
      dismissed.getString("dismissed_state_dismissed_at") should not be empty
      hidden shouldBe empty
      included should have size 1
    }

    _example("E21", "update notification state owned by a numeric-leading account subject") {
      Given("an exact-owner SQLite store and two provider-authenticated accounts, one whose stable id starts with a digit")
      val subjectid = "7hjjxQeJzVkVImNOpTs8o"
      val othersubjectid = "other-notification-user"
      val ownertoken = "e21-owner-token"
      val othertoken = "e21-other-token"
      val accounts = Map(ownertoken -> subjectid, othertoken -> othersubjectid)
      _with_exact_owner_component(accounts) { (component, subsystem) =>
        val base = component.logic.executionContext()
        val profile = subsystem.executionProfileC.TAKE
        val firstclock = Clock.fixed(Instant.parse("2026-08-08T00:00:00Z"), ZoneOffset.UTC)
        val secondclock = Clock.offset(firstclock, java.time.Duration.ofSeconds(1))
        given ExecutionContext = IngressSecurityResolver.resolve(
          profile, _with_clock(base, firstclock), Map("access_token" -> ownertoken)
        ).TAKE.executionContext
        val othercontext = IngressSecurityResolver.resolve(
          profile, base, Map("access_token" -> othertoken)
        ).TAKE.executionContext
        val owner = SecuritySubject.current
        val other = SecuritySubject.current(using othercontext)
        owner.isProviderAuthenticated shouldBe true
        owner.subjectId shouldBe subjectid
        other.isProviderAuthenticated shouldBe true
        other.subjectId shouldBe othersubjectid
        val id = _create_notification(component, subjectid, "Numeric subject", "push")

        When("another authenticated account tries to open or mark the notification read")
        val otherload = _operation(component, "getMyNotification", "id" -> id)(using othercontext)
        val otherread = _operation(component, "markNotificationRead", "id" -> id)(using othercontext)

        Then("neither operation grants access to the owner's notification")
        otherload.isFaillure shouldBe true
        otherread.isFaillure shouldBe true

        When("the owner opens the notification and opens it again at a later time")
        val first = _record(_operation(component, "getMyNotification", "id" -> id))
        val repeatcontext = IngressSecurityResolver.resolve(
          profile, _with_clock(base, secondclock), Map("access_token" -> ownertoken)
        ).TAKE.executionContext
        val second = _record(_operation(component, "getMyNotification", "id" -> id)(using repeatcontext))

        Then("the owner's persisted read timestamp is present and unchanged")
        first.getString("read_state_read_at") should not be empty
        second.getString("read_state_read_at") shouldBe first.getString("read_state_read_at")
      }
    }

    _example("E22", "mark all current-user notifications read") {
      Given("an authenticated user with direct and broadcast unread notifications")
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.User)
      val channel = "in_app"
      _create_notification(component, SecurityContext.Privilege.User.principalId.value, "One", channel)
      _create_audience_notification(component, "All users", channel, "broadcast")

      val before = _summary(component, "channel" -> channel)

      When("the user marks every visible notification as read")
      val marked = _record(_operation(component, "markAllMyNotificationsRead", "channel" -> channel))
      val unread = _rows(_record(_operation(component, "searchMyNotifications", "limit" -> "100", "channel" -> channel)))
      val allrecord = _record(_operation(
        component,
        "searchMyNotifications",
        "limit" -> "100",
        "channel" -> channel,
        "unreadOnly" -> "false"
      ))

      Then("all visible notifications are read and remain available in the all view")
      before.getInt("unconfirmedCount") shouldBe Some(2)
      _expect_canonical_response_keys(marked, "markedCount", "unconfirmedCount")
      marked.getInt("markedCount") shouldBe Some(2)
      marked.getInt("unconfirmedCount") shouldBe Some(0)
      unread shouldBe empty
      _expect_canonical_response_keys(allrecord, "data", "totalCount", "unreadCount", "view_mode", "offset", "limit", "fetchedCount")
      _rows(allrecord) should have size 2
      allrecord.getInt("totalCount") shouldBe Some(2)
      allrecord.getInt("fetchedCount") shouldBe Some(2)
      allrecord.getInt("unreadCount") shouldBe Some(0)
      allrecord.getString("view_mode") shouldBe Some("all")
    }

    }

    "publish notification web surfaces" which {

    _example("E23", "publish a standalone notifications web app contract") {
      Given("the packaged UserNotification web descriptor and templates")
      val webdescriptor = scala.io.Source.fromFile("src/main/car/web/web.yaml", "UTF-8").mkString
      val layout = scala.io.Source.fromFile("src/main/web/WEB-INF/layouts/notifications.html", "UTF-8").mkString
      val index = scala.io.Source.fromFile("src/main/web/index.html", "UTF-8").mkString
      val appindex = scala.io.Source.fromFile("src/main/web/notifications/index.html", "UTF-8").mkString
      val list = scala.io.Source.fromFile("src/main/web/notifications__success.html", "UTF-8").mkString
      val applist = scala.io.Source.fromFile("src/main/web/notifications/notifications__success.html", "UTF-8").mkString
      val detail = scala.io.Source.fromFile("src/main/web/notification__success.html", "UTF-8").mkString
      val appdetail = scala.io.Source.fromFile("src/main/web/notifications/notification__success.html", "UTF-8").mkString
      val forbidden = scala.io.Source.fromFile("src/main/web/notifications/__403.html", "UTF-8").mkString
      val adminpage = scala.io.Source.fromFile("src/main/web/admin/notifications.html", "UTF-8").mkString
      val manual = scala.io.Source.fromFile("src/main/car/manual/index.md", "UTF-8").mkString
      val userguide = scala.io.Source.fromFile("src/main/car/manual/user-guide.md", "UTF-8").mkString

      When("the standalone web application contract is inspected")

      Then("the descriptor exposes protected application and admin routes")
      webdescriptor should include ("name: notifications")
      webdescriptor should include ("route: /web/notifications")
      webdescriptor should include ("layout: notifications")
      webdescriptor should include ("composition: article")
      webdescriptor should include ("routes:")
      webdescriptor should include ("path: /web/notifications")
      webdescriptor should include ("component: org.simplemodeling.textus.UserNotification")
      webdescriptor should include ("search-my-notifications: protected")
      webdescriptor should include ("authorization:")
      webdescriptor should include ("textus-user-notification.notification.search-my-notifications:")
      webdescriptor should include ("requireAuthenticated: true")
      webdescriptor should include ("notificationType:")
      webdescriptor should include ("values: [cncf.job]")
      webdescriptor should include ("channel:")
      webdescriptor should include ("values: [in_app, email, sms, push]")
      webdescriptor should include ("mark-notification-read: protected")
      webdescriptor should include ("mark-all-my-notifications-read: protected")
      webdescriptor should include ("successRedirect: /web/notifications")
      webdescriptor should include ("pages:")
      webdescriptor should include ("Notification Admin")
      webdescriptor should include ("/web/textus-user-notification/admin/notifications")
      webdescriptor should include ("audience: application")
      webdescriptor should include ("entity.notification_user_state:")
      layout should include ("${content}")
      layout should include ("${partial.navigation}")
      index should include ("<textus:operation-result")
      index should include ("""component="org.simplemodeling.textus.UserNotification"""")
      index should include ("""operation="search-my-notifications"""")
      index should include ("""debug-label="Notifications list"""")
      index should include ("""textus.form.page="notifications"""")
      index should include ("""unreadOnly="true"""")
      index should include ("<textus:card-list")
      index should include ("mark-all-my-notifications-read")
      index should include ("Notification preferences")
      index should not include ("notificationType")
      index should not include ("notification-channel")
      appindex should include ("<textus:operation-result")
      appindex should include ("""component="org.simplemodeling.textus.UserNotification"""")
      appindex should include ("""operation="search-my-notifications"""")
      appindex should include ("""debug-label="Notifications list"""")
      appindex should include ("""textus.form.page="notifications"""")
      appindex should include ("""unreadOnly="true"""")
      appindex should include ("<textus:card-list")
      appindex should not include ("All notification types")
      appindex should not include ("All channels")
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
      list should include ("/form/textus-user-notification/preference/create-notification-preference")
      applist should include ("<textus:card-list")
      applist should include ("""href="/web/notifications"""")
      applist should include ("""href="/web/notifications?unreadOnly=false"""")
      applist should include ("""total="result.body.data.total_count"""")
      applist should include ("/form/textus-user-notification/preference/create-notification-preference")
      detail should include ("/form/textus-user-notification/notification/dismiss-notification")
      detail should include ("${result.body.data.action_url}")
      detail should include ("${result.body.data.id}")
      detail should include ("/web/notifications")
      appdetail should include ("/form/textus-user-notification/notification/dismiss-notification")
      appdetail should include ("${result.body.data.action_url}")
      appdetail should include ("${result.body.data.id}")
      appdetail should include ("/web/notifications")
      forbidden should include ("Sign in required")
      forbidden should include ("/web/textus-user-account/signin?returnTo=%2Fweb%2Fnotifications")
      adminpage should include ("Notification Admin")
      adminpage should include ("card")
      adminpage should include ("/web/textus-user-notification/admin/entities/notification")
      adminpage should include ("/web/textus-user-notification/admin/entities/notification_delivery_attempt")
      adminpage should include ("/web/textus-user-notification/admin/entities/notification_preference")
      adminpage should include ("/web/textus-user-notification/admin/entities/notification_user_state")
      adminpage should include ("""method="get"""")
      adminpage should include ("Filter notifications")
      manual should include ("cncf command meta.help org.simplemodeling.textus.UserNotification --format yaml")
      manual should include ("/help/org.simplemodeling.textus.UserNotification")
      manual should include ("/man/org.simplemodeling.textus.UserNotification")
      manual should include ("/help/textus-user-notification")
      manual should include ("/man/textus-user-notification")
      userguide should include ("cncf command meta.help org.simplemodeling.textus.UserNotification --format yaml")
      userguide should include ("/man/org.simplemodeling.textus.UserNotification")
      userguide should include ("/man/textus-user-notification")
    }

    _example("E24", "request notification badge context for an authenticated standalone subject without a session cookie") {
      Given("an authenticated page context backed by the stable local subject")
      val component = _component()
      val provider = TextusUserNotificationPageContextProvider(component)
      val request = WebPageContextRequest(
        app = "art-scene",
        page = Vector("textus-art-scene"),
        routePath = "/web/art-scene/textus-art-scene",
        sessionId = None,
        authenticated = true
      )

      When("the page-context provider builds its composite query")
      val queries = provider.queries(request)

      Then("the summary query uses the current execution subject without inventing a session")
      queries should have size 1
      queries.head.request.operation shouldBe "getNotificationSummary"
      queries.head.request.properties.map(_.name) should not contain "x-textus-session"
    }

    }

  }

  "Recipient-keyed notification publication" should {
    "authorize each retry and keep one reservation for each publisher and recipient" in {
      Given("a SQLite provider and distinct authorized publisher identities")
      _with_exact_owner_component(Map.empty) { (component, _) =>
        val base = component.logic.executionContext()
        val publisher = _with_privilege(base, SecurityContext.Privilege.System)
        val operator = _with_privilege(base, SecurityContext.Privilege.Operator)
        val ordinary = _with_subject(base, "other-recipient")
        val provider = component.userNotificationProviders.head
        val request = UserNotificationRequest(
          recipientUserId = "account-one",
          notificationType = "cncf.job",
          channel = "in_app",
          title = "A finished job",
          body = "The result is ready.",
          dedupeKey = Some("delivery-e32")
        )
        When("an event is delivered and publishers retry with the same or different business inputs")
        val first = provider.notify(request)(using publisher).TAKE.notificationId
        Then("only an authorized equal replay reuses the original reservation")
        first.nonEmpty shouldBe true
        provider.notify(request)(using publisher).TAKE.notificationId shouldBe first
        provider.notify(request)(using ordinary).isFaillure shouldBe true
        provider.notify(request.copy(body = "different"))(using publisher).isFaillure shouldBe true
        provider.notify(request.copy(status = "Sending"))(using publisher).TAKE.notificationId shouldBe first
        val identifier = first.get
        val replacement = _entity_operation(
          component, "updateNotification", "id" -> identifier,
          "metadata" -> Record.dataAuto("note" -> "replacement")
        )(using publisher)
        replacement.toString should include ("receipt must be retained")
        val deletion = _entity_operation(component, "deleteNotificationHard", "id" -> identifier)(using publisher)
        deletion.toString should include ("receipt must be retained")
        val reassignment = _entity_operation(
          component, "updateNotification", "id" -> identifier, "recipient_user_id" -> "other-recipient"
        )(using publisher)
        reassignment.toString should include ("receipt must be retained")
        _preference_operation(
          component, "createNotificationPreference",
          "userAccountId" -> request.recipientUserId, "notificationType" -> request.notificationType,
          "channel" -> request.channel, "enabled" -> "false"
        )(using publisher).isSuccess shouldBe true
        provider.notify(request)(using publisher).TAKE.notificationId shouldBe first
        provider.notify(request.copy(recipientUserId = "account-two"))(using publisher)
          .TAKE.notificationId should not be first
        val otherrequest = request.copy(recipientUserId = "account-two")
        val sameRecipientAnotherIssuer = provider.notify(otherrequest)(using operator).TAKE.notificationId
        sameRecipientAnotherIssuer.nonEmpty shouldBe true
        sameRecipientAnotherIssuer should not be provider.notify(otherrequest)(using publisher).TAKE.notificationId
        val unkeyed = request.copy(recipientUserId = "account-two", dedupeKey = None)
        val another = provider.notify(unkeyed)(using publisher).TAKE.notificationId
        provider.notify(unkeyed)(using publisher).TAKE.notificationId should not be another
      }
    }
    "keep keyed writes on the publisher path while allowing unkeyed entity creation" in {
      Given("the generated notification entity operations and an authenticated publisher")
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.System)
      val fields = Seq(
        "recipientUserId" -> "raw-recipient", "audienceKind" -> "direct", "notificationType" -> "cncf.job",
        "channel" -> "in_app", "title" -> "Entity notification", "body" -> "Entity payload", "status" -> "Queued"
      )
      val identifier = _entity_operation(component, "createNotification", fields*).TAKE match {
        case OperationResponse.Scalar(value) => value.toString
        case OperationResponse.RecordResponse(record) => record.getString("id").get
        case other => fail(s"expected unkeyed entity creation but got $other")
      }
      When("a writer supplies a dedupe key through the generated entity write operations")
      val keyed = fields :+ ("dedupeKey" -> "bypass-attempt")
      Vector("createNotification", "createNotificationRecord").foreach { operation =>
        _entity_operation(component, operation, keyed*).toString should include ("Use Notification.createNotification")
      }
      val keyedupdate = keyed :+ ("id" -> identifier)
      Vector("saveNotification", "saveNotificationRecord", "updateNotification", "updateNotificationRecord")
        .foreach { operation =>
          _entity_operation(component, operation, keyedupdate*).toString should include ("Use Notification.createNotification")
        }
      Then("an unkeyed entity continues to support ordinary lifecycle updates")
      _entity_operation(component, "updateNotification", "id" -> identifier, "status" -> "Sending")
        .isSuccess shouldBe true
    }

    "reuse an accepted reservation after an authorized lifecycle transition" in {
      Given("a publisher and a direct notification queued under a dedupe key")
      val component = _component()
      given ExecutionContext = _with_privilege(component.logic.executionContext(), SecurityContext.Privilege.System)
      val provider = component.userNotificationProviders.head
      val request = UserNotificationRequest(
        recipientUserId = "lifecycle-recipient", notificationType = "cncf.job", channel = "in_app",
        title = "Lifecycle example", body = "One delivery reservation", dedupeKey = Some("delivery-lifecycle")
      )
      val id = provider.notify(request).TAKE.notificationId.get
      When("the notification advances to Sending and the producer retries the original request")
      val changed = _entity_operation(component, "updateNotification", "id" -> id, "status" -> "Sending")
      val replay = provider.notify(request).TAKE
      Then("the later delivery state does not change the identity of the reservation")
      changed.isSuccess shouldBe true
      replay.notificationId shouldBe Some(id)
      _status_name(_record(_operation(component, "getNotification", "id" -> id))) shouldBe Some("Sending")
    }

  }

  private def _with_exact_owner_component(
    accounts: Map[String, String]
  )(body: (UserNotificationPrimaryComponent, Subsystem) => Unit): Unit = {
    val database = Files.createTempFile("notification-e21-", ".sqlite")
    try {
      val storeconfiguration = ResolvedConfiguration(Configuration(Map(
        "textus.datastore.kind" -> ConfigurationValue.StringValue("sqlite"),
        "textus.datastore.path" -> ConfigurationValue.StringValue(database.toString),
        "textus.datastore.sqlite.exact-owner-collections" -> ConfigurationValue.StringValue(
          "entity:major.minor.notification,entity:major.minor.notification_user_state"
        )
      )), ConfigurationTrace.empty)
      val datastorespace = DataStoreSpace.create(storeconfiguration)
      val store = datastorespace.dataStore(DataStore.CollectionId.EntityStore(NotificationQuery.collectionId)).TAKE match {
        case sql: SqlDataStore => sql
        case other => fail(s"E21 requires a SQLite datastore, got $other")
      }
      try {
        val subsystemname = "notification-owner-spec"
        val configuration = ResolvedConfiguration(Configuration(Map(
          SubsystemUserMode.CONFIGURATION_KEY -> ConfigurationValue.StringValue("multi-user")
        )), ConfigurationTrace.empty)
        val scope = ScopeContext.Instance(ScopeContext.Core(
          kind = ScopeKind.Subsystem,
          name = subsystemname,
          parent = None,
          observabilityContext = ExecutionContext.create().observability,
          httpDriverOption = None,
          datastore = Some(DataStoreContext(datastorespace)),
          entitystore = Some(EntityStoreContext(EntityStoreSpace.create(configuration)))
        ))
        val subsystem = RuntimeBindingAdmissionFixture.admit(new Subsystem(
          name = subsystemname,
          scopeContext = Some(scope),
          configuration = configuration
        ))
        try {
          val componentid = ComponentId("org.simplemodeling.textus.usernotification.NotificationOwnerAuthentication")
          val authentication = new NotificationOwnerAuthenticationComponent(accounts)
          val core = Component.Core.create(componentid.name, componentid, ComponentInstanceId.default(componentid), Protocol.empty)
          authentication.initialize(ComponentInit(subsystem, core, ComponentOrigin.Main))
          val provider = authentication.authenticationProviders.head
          subsystem.withDescriptor(GenericSubsystemDescriptor(
            path = Path.of("<memory>"),
            subsystemName = subsystemname,
            componentBindings = Vector(GenericSubsystemComponentBinding(componentid.name)),
            security = Some(GenericSubsystemSecurityBinding(authentication = Some(GenericSubsystemAuthenticationBinding(
              convention = Some("disabled"),
              fallbackPrivilege = Some("disabled"),
              providers = Vector(GenericSubsystemAuthenticationProviderBinding(provider.name, componentid.name))
            ))))
          ))
          val bundle = new ComponentFactory().create(ComponentCreate(subsystem, ComponentOrigin.Main))
          subsystem.add(bundle.participants :+ authentication)
          body(bundle.primary.asInstanceOf[UserNotificationPrimaryComponent], subsystem)
        } finally subsystem.shutdown()
      } finally store.closeC().TAKE
    } finally {
      val _ = Files.deleteIfExists(database)
    }
  }

  private def _component(): UserNotificationPrimaryComponent = {
    val base = ExecutionContext.create()
    val datastorespace = new DataStoreSpace().addDataStore(DataStore.inMemorySearchable())
    val entitystorespace = EntityStoreSpace.create(
      ResolvedConfiguration(Configuration.empty, ConfigurationTrace.empty)
    )
    val scope = ScopeContext.Instance(ScopeContext.Core(
      kind = ScopeKind.Subsystem,
      name = "user-notification-spec",
      parent = None,
      observabilityContext = base.observability,
      httpDriverOption = None,
      datastore = Some(DataStoreContext(datastorespace)),
      entitystore = Some(EntityStoreContext(entitystorespace))
    ))
    val bundlefactory = new ComponentFactory()
    val subsystem = RuntimeBindingAdmissionFixture.admit(
      new Subsystem(
        name = "user-notification-spec",
        scopeContext = Some(scope),
        configuration = ResolvedConfiguration(Configuration.empty, ConfigurationTrace.empty)
      )
    )
    val bundle = bundlefactory.create(ComponentCreate(subsystem, ComponentOrigin.Main))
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

  private def _operation_any(
    component: UserNotificationPrimaryComponent,
    operation: String,
    properties: (String, Any)*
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

  private def _entity_operation(
    component: UserNotificationPrimaryComponent,
    operation: String,
    properties: (String, Any)*
  )(using ctx: ExecutionContext) = {
    val request = Request.of(
      component = UserNotificationComponent.name,
      service = "entity",
      operation = operation,
      properties = properties.map { case (k, v) => Property(k, v, None) }.toList
    )
    val action = component.logic.makeOperationRequest(request).TAKE
    component.logic.executeAction(action.asInstanceOf[org.goldenport.cncf.action.Action], ctx)
  }

  private def _status_name(record: Record): Option[String] =
    record.getAny("status").flatMap {
      case status: Record => status.getString("value")
      case status: String => Some(status.stripPrefix("value="))
      case _ => None
    }

  private def _preference_operation(
    component: UserNotificationPrimaryComponent,
    operation: String,
    properties: (String, String)*
  )(using ctx: ExecutionContext) = {
    val request = Request.of(
      component = UserNotificationComponent.name,
      service = "Preference",
      operation = operation,
      properties = properties.map { case (k, v) => Property(k, v, None) }.toList
    )
    val action = component.logic.makeOperationRequest(request).TAKE
    component.logic.executeAction(action.asInstanceOf[org.goldenport.cncf.action.Action], ctx)
  }

  private def _create_notification(
    component: UserNotificationPrimaryComponent,
    recipientuserid: String,
    title: String,
    channel: String = "in_app"
  )(using ExecutionContext): String = {
    val result = component.userNotificationProviders.head.notify(
      UserNotificationRequest(
        recipientUserId = recipientuserid,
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

  private def _create_notification_input(
    audiencekind: String,
    channel: String,
    priority: String,
    actionurl: Option[String] = None,
    body: I18nText = I18nText("Generated input boundary body")
  ) =
    CreateNotification.createC(Record.dataAuto((Vector(
      "audienceKind" -> audiencekind,
      "notificationType" -> "cncf.job",
      "channel" -> channel,
      "title" -> "Generated input boundary",
      "body" -> body,
      "priority" -> priority,
      "status" -> "Queued"
    ) ++ actionurl.map("actionUrl" -> _))*))

  private def _create_audience_notification(
    component: UserNotificationPrimaryComponent,
    title: String,
    channel: String,
    audiencekind: String,
    audiencequery: Option[Record] = None
  )(using ExecutionContext): String = {
    val properties =
      Vector(
        "audienceKind" -> audiencekind,
        "notificationType" -> "cncf.job",
        "channel" -> channel,
        "title" -> title,
        "body" -> s"$title body",
        "status" -> "Queued"
      ) ++ audiencequery.map("audienceQuery" -> _)
    _operation_any(component, "createNotification", properties*).TAKE match {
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

  private def _effective_title(record: Record)(using context: ExecutionContext): Option[String] =
    record.getAs[I18nTitle]("title").map(_.toI18nString.displayMessage(context.locale))

  private def _effective_body(record: Record)(using context: ExecutionContext): Option[String] =
    record.getAs[I18nText]("body").map(_.toI18nString.displayMessage(context.locale))

  private def _expect_canonical_response_keys(
    record: Record,
    expected: String*
  ): Unit = {
    val keys = record.fields.map(_.key)
    val normalized = keys.map(_.filter(_.isLetterOrDigit).toLowerCase(Locale.ROOT))
    normalized.distinct should have size keys.size
    keys should contain theSameElementsAs expected
  }

  private def _with_clock(
    context: ExecutionContext,
    clock: Clock
  ): ExecutionContext =
    ExecutionContextTestFixture.withClock(context, clock)

  private def _with_privilege(
    context: ExecutionContext,
    privilege: SecurityContext.Privilege
  ): ExecutionContext =
    ExecutionContextTestFixture.withSecurityContext(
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
      ),
      "user-notification-component-factory-spec"
    )

  private def _with_subject(
    context: ExecutionContext,
    subjectid: String
  ): ExecutionContext = {
    val privilege = SecurityContext.Privilege.User
    ExecutionContextTestFixture.withSecurityContext(
      context,
      SecurityContext(
        principal = new org.goldenport.cncf.context.Principal {
          def id: org.goldenport.cncf.context.PrincipalId =
            org.goldenport.cncf.context.PrincipalId(subjectid)
          def attributes: Map[String, String] =
            privilege.attributes ++ Map(
              "authenticated" -> "true",
              "user_account_id" -> subjectid
            )
        },
        capabilities = privilege.capabilities,
        level = privilege.level,
        subjectKind = privilege.subjectKind
      ),
      "user-notification-component-factory-numeric-subject-spec"
    )
  }
}

private final class NotificationOwnerAuthenticationComponent(accounts: Map[String, String]) extends Component {
  override val authenticationProviders: Vector[AuthenticationProvider] = Vector(new AuthenticationProvider {
    override val name: String = "notification-owner-spec-provider"

    override def authenticate(request: AuthenticationRequest)(using ExecutionContext): Consequence[Option[AuthenticationResult]] =
      Consequence.success(request.accessToken.flatMap(accounts.get).map { subjectid =>
        val user = SecurityContext.Privilege.User
        AuthenticationResult(
          principalId = PrincipalId(subjectid),
          attributes = user.attributes,
          capabilities = user.capabilities,
          session = Some(SessionContext(sessionId = Some(s"e21-$subjectid"), tokenKind = Some("access")))
        )
      })
  })
}
