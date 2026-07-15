package org.simplemodeling.textus.usernotification

import org.goldenport.Consequence
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.usernotification.datatype.*

/*
 * @since   Jul. 16, 2026
 * @version Jul. 16, 2026
 * @author  ASAMI, Tomoharu
 */
final class NotificationDomainScalarConstraintSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "Notification delivery domain scalars" should {
    "accept values within their authored CML contracts" in {
      Given("canonical provider, provider identity, diagnostic, and deduplication values")

      When("the generated nominal scalar constructors validate them")
      val provider = UserNotificationDeliveryProvider("smtp.primary")
      val providerMessageId = UserNotificationProviderMessageId("provider-message-001")
      val errorCode = UserNotificationErrorCode("smtp:temporary.failure")
      val errorMessage = UserNotificationErrorMessage("The provider temporarily rejected the request.")
      val dedupeKey = UserNotificationDedupeKey("account-42:welcome.email")

      Then("the generated types preserve every accepted value")
      provider.value shouldBe "smtp.primary"
      providerMessageId.value shouldBe "provider-message-001"
      errorCode.value shouldBe "smtp:temporary.failure"
      errorMessage.value shouldBe "The provider temporarily rejected the request."
      dedupeKey.value shouldBe "account-42:welcome.email"
    }

    "reject out-of-range values at generated boundaries" in {
      Given("empty and oversized values outside the canonical delivery boundaries")

      When("direct construction and Record decoding validate the same CML constraints")
      val failures = Vector(
        "empty dedupe key" -> UserNotificationDedupeKey.createC(""),
        "oversized dedupe key through Record" ->
          UserNotificationDedupeKey.createC(Record.dataAuto("value" -> "d" * 256)),
        "empty provider" -> UserNotificationDeliveryProvider.createC(""),
        "oversized provider" -> UserNotificationDeliveryProvider.createC("p" * 65),
        "empty provider message id" -> UserNotificationProviderMessageId.createC(""),
        "oversized provider message id" -> UserNotificationProviderMessageId.createC("m" * 513),
        "empty error code" -> UserNotificationErrorCode.createC(""),
        "oversized error code" -> UserNotificationErrorCode.createC("c" * 129),
        "empty error message" -> UserNotificationErrorMessage.createC(""),
        "oversized error message" -> UserNotificationErrorMessage.createC("e" * 4097)
      )

      Then("each generated boundary returns a deterministic validation failure")
      failures.foreach { case (clue, result) =>
        withClue(s"$clue: ") {
          result shouldBe a[Consequence.Failure[?]]
        }
      }
    }
  }
}
