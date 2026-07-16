package org.simplemodeling.textus.usernotification

import java.util.Locale
import org.goldenport.cncf.context.ExecutionContext
import org.goldenport.context.I18nContext
import org.goldenport.convert.ValueReader
import org.goldenport.datatype.I18nText
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.usernotification.entity.create.{Notification as CreateNotificationEntity}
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

    "enforce the execution locale policy at the generated API Record boundary" in {
      Given("a Japanese-only execution policy and localized title and body records")
      given ExecutionContext = _execution_context(Set(Locale.JAPANESE))
      val accepted = _request(
        "title" -> Record.data("ja" -> "通知"),
        "body" -> Record.data("ja" -> "通知本文")
      )
      val rejected = _request(
        "title" -> Record.data("ja" -> "通知", "en" -> "Notification"),
        "body" -> Record.data("ja" -> "通知本文", "en" -> "Notification body")
      )

      When("the generated execution-context-aware constructor decodes both records")
      val acceptedresult = CreateNotificationEntity.createWithExecutionContextC(accepted)
      val rejectedresult = CreateNotificationEntity.createWithExecutionContextC(rejected)
      val directrejected = summon[ValueReader[I18nText]].readContextC(
        rejected.getRecord("body").getOrElse(fail("rejected body record is missing"))
      )

      Then("the exact allowed locale set accepts Japanese and rejects English")
      withClue(s"accepted result: $acceptedresult") {
        acceptedresult.isSuccess shouldBe true
      }
      withClue(s"allowed locales: ${summon[ExecutionContext].i18n.allowedLocales}, direct result: $directrejected") {
        directrejected.isFaillure shouldBe true
      }
      withClue(s"rejected result: $rejectedresult") {
        rejectedresult.isFaillure shouldBe true
      }
    }
  }

  private def _request(fields: (String, Any)*): Record =
    fields.foldLeft(Record.dataAuto(Vector(
      "audienceKind" -> "multicast",
      "notificationType" -> "cncf.job",
      "channel" -> "in_app",
      "title" -> "Structured notification",
      "body" -> "Structured notification body",
      "status" -> "Queued"
    )*)) { case (record, (key, value)) =>
      record.upsertSingle(key, value)
    }

  private def _execution_context(allowedlocales: Set[Locale]): ExecutionContext = {
    val base = ExecutionContext.create()
    val i18n = I18nContext.Instant(base.i18n.core.copy(
      locale = Some(Locale.JAPANESE),
      allowedLocales = Some(allowedlocales)
    ))
    base match {
      case instance: ExecutionContext.Instance =>
        instance.copy(core = instance.core.copy(
          i18n = i18n,
          locale = Locale.JAPANESE
        ))
    }
  }
}
