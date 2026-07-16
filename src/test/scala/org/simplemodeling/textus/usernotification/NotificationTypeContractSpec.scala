package org.simplemodeling.textus.usernotification

import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.usernotification.datatype.UserNotificationType

/*
 * @since   Jul. 16, 2026
 * @version Jul. 16, 2026
 * @author  ASAMI, Tomoharu
 */
final class NotificationTypeContractSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "UserNotificationType" should {
    "remain an open application-extensible type key within its declared boundary" in {
      Given("notification type keys owned by independent applications")
      val cncf = "cncf.job"
      val artscene = "artscene.exhibition.new"

      When("the generated nominal scalar constructs both keys")
      val cncfvalue = UserNotificationType(cncf)
      val artscenevalue = UserNotificationType.createC(Record.dataAuto("value" -> artscene)).TAKE

      Then("the scalar preserves each application namespace without closed-vocabulary normalization")
      cncfvalue.value shouldBe cncf
      artscenevalue.value shouldBe artscene
      artscenevalue.toDataStore() shouldBe artscene
    }

    "enforce the same length contract in construction and operation metadata" in {
      Given("the generated notification type scalar and create operation parameter")
      val parameter = UserNotificationComponent.NotificationService.CreateNotificationOperation.
        specification.request.parameters.find(_.name == "notificationType").getOrElse(
          fail("createNotification notificationType parameter is missing")
        )

      When("boundary and out-of-bound values are constructed")
      val minimum = UserNotificationType("x")
      val maximum = UserNotificationType("x" * 255)

      Then("the scalar accepts both declared boundaries")
      minimum.value.length shouldBe 1
      maximum.value.length shouldBe 255

      And("the scalar rejects empty and overlong values")
      an[IllegalArgumentException] should be thrownBy UserNotificationType("")
      an[IllegalArgumentException] should be thrownBy UserNotificationType("x" * 256)
      UserNotificationType.createC("").isFaillure shouldBe true
      UserNotificationType.createC("x" * 256).isFaillure shouldBe true

      And("the operation exposes the same nominal datatype and length range")
      parameter.datatype.name shouldBe "usernotificationtype"
      parameter.web.validation.minLength shouldBe Some(1)
      parameter.web.validation.maxLength shouldBe Some(255)
    }
  }
}
