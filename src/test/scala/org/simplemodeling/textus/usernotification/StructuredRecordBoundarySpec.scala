package org.simplemodeling.textus.usernotification

import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.usernotification.value.CreateNotification

/*
 * @since   Jul. 16, 2026
 * @version Jul. 16, 2026
 * @author  ASAMI, Tomoharu
 */
final class StructuredRecordBoundarySpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "CreateNotification structured fields" should {
    "preserve audience and metadata records through the generated boundary" in {
      Given("an audience query and metadata represented as nested records")
      val audiencequery = Record.dataAuto(
        "role" -> "member",
        "tenantId" -> "tenant-1"
      )
      val metadata = Record.dataAuto(
        "source" -> "admin",
        "correlationId" -> "correlation-1"
      )

      When("the generated command value decodes the request record")
      val notification = CreateNotification.createC(_request(
        "audienceQuery" -> audiencequery,
        "metadata" -> metadata
      )).TAKE

      Then("both values remain structured records")
      notification.audienceQuery shouldBe Some(audiencequery)
      notification.metadata shouldBe Some(metadata)
      notification.toRecord().getRecord("audienceQuery") shouldBe Some(audiencequery)
      notification.toRecord().getRecord("metadata") shouldBe Some(metadata)
    }

    "reject JSON text at the structured generated boundary" in {
      Given("legacy JSON-in-string values")
      val request = _request(
        "audienceQuery" -> "{\"role\":\"member\"}",
        "metadata" -> "{\"source\":\"admin\"}"
      )

      When("the generated command value decodes the request")
      val result = CreateNotification.createC(request)

      Then("the string representation is rejected rather than silently parsed")
      result.isFaillure shouldBe true
    }
  }

  private def _request(fields: (String, Any)*): Record =
    Record.dataAuto((Vector(
      "audienceKind" -> "multicast",
      "notificationType" -> "cncf.job",
      "channel" -> "in_app",
      "title" -> "Structured notification",
      "body" -> "Structured notification body",
      "status" -> "Queued"
    ) ++ fields)*)
}
