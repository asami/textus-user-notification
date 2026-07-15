package org.simplemodeling.textus.usernotification

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/*
 * @since   Jul. 15, 2026
 * @version Jul. 15, 2026
 * @author  ASAMI, Tomoharu
 */
final class UserNotificationWebDescriptorSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "User Notification Web descriptor" should {
    "apply one component-owned locale asset to inbox and operation result pages" in {
      Given("the User Notification Web descriptor and locale asset")
      val webyaml = Files.readString(
        Paths.get("src/main/car/web/web.yaml"),
        StandardCharsets.UTF_8
      )
      val i18n = Files.readString(
        Paths.get("src/main/web/assets/notification-i18n.js"),
        StandardCharsets.UTF_8
      )

      Then("runtime locale is the default and an explicit language remains selectable")
      webyaml should include ("/web/textus-user-notification/notifications/assets/notification-i18n.js")
      webyaml should include ("  notifications.index:")
      webyaml should not include ("  index:\n    layout: notifications")
      i18n should include ("const storageKey = \"textus.locale\"")
      i18n should include ("new URLSearchParams(global.location.search).get(\"lang\")")
      i18n should include ("Unable to load notifications")
      i18n should include ("data-textus-locale-switch")
    }
  }
}
