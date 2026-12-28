package org.simplemodeling.textus.usernotification

import java.nio.file.{Files, Path, Paths}
import java.time.Instant

import scala.collection.mutable
import scala.jdk.CollectionConverters.*

import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.model.value.LifecycleAttributes
import org.simplemodeling.textus.usernotification.entity.NotificationUserState

/*
 * @since   Jul. 16, 2026
 * @version Dec. 28, 2026
 * @author  ASAMI, Tomoharu
 */
final class GeneratedSemanticTypeContractSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "UserNotification generated semantic fields" should {
    "retain classified types across entity forms and operation Values" in {
      Given("the Scala 3.3.8 sources generated from the classified UserNotification CML fields")
      val sources = _generated_sources
      val occurrences = mutable.Map.from(_classified_types.keys.map(_ -> 0))

      When("the primary case class declaration in every generated boundary is inspected")
      sources.foreach { source =>
        val parameters = _primary_case_class_parameters(source)
        _classified_types.foreach { case (fieldname, expectedtypes) =>
          _field_type(parameters, fieldname).foreach { actualtype =>
            withClue(s"${source.toString}: $fieldname has generated type $actualtype: ") {
              expectedtypes.exists(actualtype.contains) shouldBe true
              actualtype should not be "String"
              actualtype should not include "[String]"
            }
            occurrences.update(fieldname, occurrences(fieldname) + 1)
          }
        }
      }

      Then("every classified field is present and none uses primitive String fallback")
      occurrences.foreach { case (fieldname, count) =>
        withClue(s"generated field $fieldname: ") {
          count should be > 0
        }
      }

      And("createdAt and updatedAt on generated user state are Instant lifecycle attributes")
      val lifecycle = classOf[NotificationUserState].getMethod("lifecycleAttributes").getReturnType
      lifecycle shouldBe classOf[LifecycleAttributes]
      lifecycle.getMethod("createdAt").getReturnType shouldBe classOf[Instant]
      lifecycle.getMethod("updatedAt").getReturnType shouldBe classOf[Instant]
    }
  }

  private val _classified_types: Map[String, Set[String]] = Map(
    "id" -> Set("EntityId"),
    "nameAttributes" -> Set("NameAttributes"),
    "descriptiveAttributes" -> Set("DescriptiveAttributes"),
    "contentAttributes" -> Set("ContentAttributes"),
    "lifecycleAttributes" -> Set("LifecycleAttributes"),
    "publicationAttributes" -> Set("PublicationAttributes"),
    "securityAttributes" -> Set("SecurityAttributes"),
    "resourceAttributes" -> Set("ResourceAttributes"),
    "auditAttributes" -> Set("AuditAttributes"),
    "mediaAttributes" -> Set("MediaAttributes"),
    "contextualAttribute" -> Set("ContextualAttributes"),
    "title" -> Set("I18nTitle"),
    "audienceKind" -> Set("UserNotificationAudienceKind"),
    "recipientUserId" -> Set("UserNotificationAccountSubjectId"),
    "audienceQuery" -> Set("Record"),
    "senderUserId" -> Set("UserNotificationAccountSubjectId"),
    "userAccountId" -> Set("UserNotificationAccountSubjectId"),
    "notificationId" -> Set("EntityId"),
    "notificationType" -> Set("UserNotificationType"),
    "channel" -> Set("UserNotificationChannel"),
    "body" -> Set("I18nText"),
    "priority" -> Set("UserNotificationPriority"),
    "status" -> Set("UserNotificationStatus", "UserNotificationDeliveryResultStatus"),
    "dedupeKey" -> Set("UserNotificationDedupeKey"),
    "actionUrl" -> Set("URI"),
    "metadata" -> Set("Record"),
    "provider" -> Set("UserNotificationDeliveryProvider"),
    "providerMessageId" -> Set("UserNotificationProviderMessageId"),
    "errorCode" -> Set("UserNotificationErrorCode"),
    "errorMessage" -> Set("UserNotificationErrorMessage"),
    "quietHoursStart" -> Set("LocalTime"),
    "quietHoursEnd" -> Set("LocalTime"),
    "locale" -> Set("Locale"),
    "timeZone" -> Set("TimeZone"),
    "createdAt" -> Set("Instant"),
    "scheduledAt" -> Set("Instant"),
    "sentAt" -> Set("Instant"),
    "readAt" -> Set("Instant"),
    "dismissedAt" -> Set("Instant"),
    "requestedAt" -> Set("Instant"),
    "completedAt" -> Set("Instant"),
    "attemptNo" -> Set("Int"),
    "enabled" -> Set("Boolean"),
    "includeDismissed" -> Set("Boolean"),
    "unreadOnly" -> Set("Boolean"),
    "offset" -> Set("Int"),
    "limit" -> Set("Int"),
    "unconfirmedCount" -> Set("Int")
  )

  private def _generated_sources: Vector[Path] = {
    val packagepath = Paths.get(
      "target",
      "scala-3.3.8",
      "src_managed",
      "main",
      "scala",
      "org",
      "simplemodeling",
      "textus",
      "usernotification"
    )
    val roots = Vector(
      packagepath.resolve("entity/create"),
      packagepath.resolve("entity/read"),
      packagepath.resolve("entity/query"),
      packagepath.resolve("entity/update"),
      packagepath.resolve("value")
    )

    roots.flatMap(_scala_sources)
  }

  private def _scala_sources(directory: Path): Vector[Path] = {
    Files.isDirectory(directory) shouldBe true
    val stream = Files.walk(directory)
    try {
      stream.iterator.asScala
        .filter(path => Files.isRegularFile(path) && path.toString.endsWith(".scala"))
        .toVector
    } finally {
      stream.close()
    }
  }

  private def _primary_case_class_parameters(source: Path): String = {
    val text = Files.readString(source)
    val declarationstart = text.indexOf("case class ")
    if (declarationstart < 0)
      ""
    else {
      val parameterstart = text.indexOf('(', declarationstart)
      require(parameterstart >= 0, s"case class parameters are missing: $source")
      val parameterend = _matching_parenthesis(text, parameterstart)
      text.substring(parameterstart + 1, parameterend)
    }
  }

  private def _matching_parenthesis(text: String, start: Int): Int = {
    var depth = 0
    var index = start
    while (index < text.length) {
      text.charAt(index) match {
        case '(' => depth += 1
        case ')' =>
          depth -= 1
          if (depth == 0)
            return index
        case _ =>
      }
      index += 1
    }
    fail(s"unterminated generated case class declaration at offset $start")
  }

  private def _field_type(parameters: String, fieldname: String): Option[String] = {
    val marker = s"$fieldname: "
    val fieldstart = parameters.indexOf(marker)
    if (fieldstart < 0)
      None
    else {
      val typestart = fieldstart + marker.length
      var squaredepth = 0
      var rounddepth = 0
      var index = typestart
      while (index < parameters.length && !(parameters.charAt(index) == ',' && squaredepth == 0 && rounddepth == 0)) {
        parameters.charAt(index) match {
          case '[' => squaredepth += 1
          case ']' => squaredepth -= 1
          case '(' => rounddepth += 1
          case ')' => rounddepth -= 1
          case _ =>
        }
        index += 1
      }
      Some(parameters.substring(typestart, index).trim)
    }
  }
}
