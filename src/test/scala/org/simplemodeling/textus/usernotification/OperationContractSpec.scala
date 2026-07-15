package org.simplemodeling.textus.usernotification

import org.goldenport.schema.{Multiplicity, WebValidationHints}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/*
 * @since   Jul. 15, 2026
 * @version Jul. 16, 2026
 * @author  ASAMI, Tomoharu
 */
final class OperationContractSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "UserNotification generated operation contract" should {
    "preserve every command and query signature after canonical Value migration" in {
      Given("the generated UserNotification component")
      val component = new UserNotificationComponent()
      val expected = Vector(
        _contract("createNotification", "COMMAND", "CreateNotification", "CreateNotificationResult"),
        _contract("getNotification", "QUERY", "GetNotification", "NotificationResult"),
        _contract("searchNotifications", "QUERY", "SearchNotifications", "SearchNotificationsResult"),
        _contract("getNotificationSummary", "QUERY", "GetNotificationSummary", "NotificationSummaryResult"),
        _contract("searchMyNotifications", "QUERY", "SearchMyNotifications", "SearchNotificationsResult"),
        _contract("getMyNotification", "QUERY", "GetMyNotification", "NotificationResult"),
        _contract("markNotificationRead", "COMMAND", "MarkNotificationRead", "NotificationResult"),
        _contract("dismissNotification", "COMMAND", "DismissNotification", "NotificationResult"),
        _contract("markAllMyNotificationsRead", "COMMAND", "MarkAllMyNotificationsRead", "NotificationSummaryResult"),
        _contract("createDeliveryAttempt", "COMMAND", "CreateDeliveryAttempt", "CreateDeliveryAttemptResult"),
        _contract("searchDeliveryAttempts", "QUERY", "SearchDeliveryAttempts", "SearchDeliveryAttemptsResult"),
        _contract("createNotificationPreference", "COMMAND", "CreateNotificationPreference", "CreateNotificationPreferenceResult"),
        _contract("searchNotificationPreferences", "QUERY", "SearchNotificationPreferences", "SearchNotificationPreferencesResult")
      )
      When("the complete generated runtime operation surface is inspected")
      val actual = component.operationDefinitions.filter { operation =>
        operation.inputValueKind == "COMMAND_VALUE" || operation.inputValueKind == "QUERY_VALUE"
      }.map { operation =>
        OperationContract(
          operation.name,
          operation.kind,
          operation.inputType,
          operation.outputType,
          operation.inputValueKind
        )
      }

      Then("it contains exactly the authored service signatures and canonical input roles")
      actual should have size expected.size
      actual should contain theSameElementsAs expected
    }

    "project canonical text constraints into generated operation metadata" in {
      Given("the CML createNotification body declared as required text")
      val component = new UserNotificationComponent()

      When("the generated CML and runtime operation metadata are inspected")
      val cmloperation = component.operationDefinitions.find(_.name == "createNotification").getOrElse(
        fail("createNotification CML operation metadata is missing")
      )
      val cmlbody = cmloperation.parameters.find(_.name == "body").getOrElse(
        fail("createNotification CML body metadata is missing")
      )
      val runtimebody = UserNotificationComponent.NotificationService.CreateNotificationOperation.
        specification.request.parameters.find(_.name == "body").getOrElse(
          fail("createNotification runtime body metadata is missing")
        )

      Then("both metadata boundaries preserve text identity, requiredness, and per-locale length")
      cmlbody.datatype shouldBe "text"
      cmlbody.multiplicity shouldBe "1"
      cmlbody.validation shouldBe WebValidationHints(minLength = Some(1), maxLength = Some(8192))
      runtimebody.datatype.name shouldBe "text"
      runtimebody.multiplicity shouldBe Multiplicity.One
      runtimebody.web.required shouldBe Some(true)
      runtimebody.web.validation shouldBe WebValidationHints(minLength = Some(1), maxLength = Some(8192))
    }
  }

  private def _contract(
    name: String,
    kind: String,
    input: String,
    output: String
  ): OperationContract =
    OperationContract(name, kind, input, output, s"${kind}_VALUE")

  private final case class OperationContract(
    name: String,
    kind: String,
    input: String,
    output: String,
    inputvaluekind: String
  )
}
