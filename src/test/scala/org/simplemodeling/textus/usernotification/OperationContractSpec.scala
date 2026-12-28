package org.simplemodeling.textus.usernotification

import org.goldenport.schema.{Multiplicity, WebValidationHints, XSemiStructuredData}
import org.goldenport.protocol.{Property, Request}
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.model.directive.Condition

/*
 * @since   Jul. 15, 2026
 * @version Dec. 28, 2026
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

    "retain structured and nominal datatypes in automatic entity operation metadata" in {
      Given("the automatic entity search operation generated from the Notification entity")
      val operation = UserNotificationComponent.EntityService.SearchNotificationOperation
      val structuredfields = Vector("audienceQuery", "metadata")

      When("its runtime request metadata is inspected")
      val parameters = operation.specification.request.parameters.map(parameter => parameter.name -> parameter).toMap

      Then("both structured fields are optional semi-structured data and nominal fields retain their datatypes")
      structuredfields.foreach { field =>
        withClue(s"$field: ") {
          parameters(field).datatype shouldBe XSemiStructuredData
          parameters(field).multiplicity shouldBe Multiplicity.ZeroOne
        }
      }
      parameters("title").datatype.name shouldBe "I18nTitle"
      parameters("priority").datatype.name shouldBe "UserNotificationPriority"

      And("the optional title projection retains its canonical text constraints")
      parameters("title").web.required shouldBe Some(false)
      parameters("title").web.validation shouldBe WebValidationHints(minLength = Some(1), maxLength = Some(256))

      Given("equivalent Record and JSON text inputs for each structured field")
      val input = Record.data("role" -> "member")
      def _request_(field: String, value: Any): Request =
        Request.of(
          component = UserNotificationComponent.name,
          service = "entity",
          operation = "searchNotification",
          properties = List(Property(field, value, None))
        )

      When("the automatic operation constructs requests from each input")
      val results = structuredfields.map { field =>
        val structured = operation.createOperationRequest(_request_(field, input))
        val text = operation.createOperationRequest(_request_(field, "{\"role\":\"member\"}"))
        (field, structured, text)
      }

      Then("it accepts each Record in the typed query and rejects the corresponding JSON text")
      results.foreach { case (field, structured, text) =>
        withClue(s"$field: ") {
          val query = structured.TAKE.q
          val condition = if (field == "audienceQuery") query.audienceQuery else query.metadata
          condition shouldBe Condition.Is(input)
          text.isFaillure shouldBe true
        }
      }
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
