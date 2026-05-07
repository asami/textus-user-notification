package org.simplemodeling.textus.usernotification.impl

import org.goldenport.cncf.component.{ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.cncf.usernotification.UserNotificationRequest
import org.goldenport.configuration.{Configuration, ConfigurationTrace, ResolvedConfiguration}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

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
}
