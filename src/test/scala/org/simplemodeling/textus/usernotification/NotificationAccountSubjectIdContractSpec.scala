package org.simplemodeling.textus.usernotification

import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.usernotification.datatype.UserNotificationAccountSubjectId

/*
 * @since   Jul. 16, 2026
 * @version Jul. 16, 2026
 * @author  ASAMI, Tomoharu
 */
final class NotificationAccountSubjectIdContractSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "UserNotificationAccountSubjectId" should {
    "preserve the exact CNCF security subject identity" in {
      Given("a case-sensitive subject identifier containing provider namespace syntax")
      val subjectid = "OIDC:Tenant-A/User-42"

      When("the generated nominal scalar crosses constructor, Record, and datastore boundaries")
      val direct = UserNotificationAccountSubjectId(subjectid)
      val decoded = UserNotificationAccountSubjectId.createC(Record.dataAuto("value" -> subjectid)).TAKE

      Then("the identifier remains nonlocalized and is not normalized")
      direct.value shouldBe subjectid
      decoded.value shouldBe subjectid
      decoded.toDataStore() shouldBe subjectid
    }

    "enforce one shared 1 through 512 character boundary" in {
      Given("the generated scalar and a matching operation parameter")
      val parameter = UserNotificationComponent.NotificationService.CreateNotificationOperation.
        specification.request.parameters.find(_.name == "recipientUserId").getOrElse(
          fail("createNotification recipientUserId parameter is missing")
        )

      When("the authored boundaries and invalid values are constructed")
      val minimum = UserNotificationAccountSubjectId("x")
      val maximum = UserNotificationAccountSubjectId("x" * 512)

      Then("both valid boundaries are accepted")
      minimum.value.length shouldBe 1
      maximum.value.length shouldBe 512

      And("empty and oversized values fail at direct and decoding boundaries")
      an[IllegalArgumentException] should be thrownBy UserNotificationAccountSubjectId("")
      an[IllegalArgumentException] should be thrownBy UserNotificationAccountSubjectId("x" * 513)
      UserNotificationAccountSubjectId.createC("").isFaillure shouldBe true
      UserNotificationAccountSubjectId.createC("x" * 513).isFaillure shouldBe true

      And("operation metadata publishes the same nominal datatype and range")
      parameter.datatype.name shouldBe "usernotificationaccountsubjectid"
      parameter.web.validation.minLength shouldBe Some(1)
      parameter.web.validation.maxLength shouldBe Some(512)
    }
  }
}
