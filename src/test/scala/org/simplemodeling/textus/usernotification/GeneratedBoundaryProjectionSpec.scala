package org.simplemodeling.textus.usernotification

import org.goldenport.configuration.{Configuration, ConfigurationTrace, ResolvedConfiguration}
import org.goldenport.cncf.component.{Component, ComponentCreate, ComponentOrigin}
import org.goldenport.cncf.http.StaticFormAppRenderer
import org.goldenport.cncf.openapi.OpenApiProjector
import org.goldenport.cncf.projection.HelpProjection
import org.goldenport.cncf.subsystem.Subsystem
import org.goldenport.record.Record
import org.scalatest.GivenWhenThen
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.simplemodeling.textus.usernotification.datatype.UserNotificationDeliveryProvider
import org.simplemodeling.textus.usernotification.impl.ComponentFactory

/*
 * @since   Jul. 16, 2026
 * @version Jul. 16, 2026
 * @author  ASAMI, Tomoharu
 */
final class GeneratedBoundaryProjectionSpec extends AnyWordSpec with Matchers with GivenWhenThen {
  "User Notification generated boundary projections" should {
    "preserve one provider contract from datastore encoding through Form, REST, and Help" in {
      Given("the generated delivery provider scalar and its createDeliveryAttempt operation")
      val component = _component()
      val subsystem = component.subsystem.getOrElse(fail("User Notification subsystem is missing"))
      val servicename = UserNotificationComponent.DeliveryService.name
      val operationname = UserNotificationComponent.DeliveryService.CreateDeliveryAttemptOperation.name
      val parameter = UserNotificationComponent.DeliveryService.CreateDeliveryAttemptOperation.
        specification.request.parameters.find(_.name == "provider").getOrElse(
          fail("createDeliveryAttempt provider parameter is missing")
        )
      val minlength = parameter.web.validation.minLength.getOrElse(fail("provider minimum length is missing"))
      val maxlength = parameter.web.validation.maxLength.getOrElse(fail("provider maximum length is missing"))
      val provider = UserNotificationDeliveryProvider("smtp.primary")

      When("the scalar and standard CNCF boundary projectors consume the generated contract")
      val restored = UserNotificationDeliveryProvider.createC(Record.dataAuto("value" -> provider.toDataStore())).TAKE
      val form = StaticFormAppRenderer().
        renderOperationForm(subsystem, component.name, servicename, operationname).
        map(_.body).
        getOrElse(fail("createDeliveryAttempt form is missing"))
      val providercontrol = _control(form, "provider")
      val openapi = OpenApiProjector.forSubsystem(subsystem)
      val help = HelpProjection.projectModel(
        component,
        Some(s"${component.name}.$servicename.$operationname")
      )

      Then("validation and datastore encoding preserve the nominal provider value")
      restored shouldBe provider
      restored.toDataStore() shouldBe "smtp.primary"
      UserNotificationDeliveryProvider.createC("").isFaillure shouldBe true

      And("Form uses the same optional field and canonical length range")
      providercontrol should include ("""name="provider"""")
      providercontrol should include (s"""minlength="$minlength"""")
      providercontrol should include (s"""maxlength="$maxlength"""")
      providercontrol should not include (" required")

      And("REST OpenAPI preserves the same semantic datatype and constraints")
      openapi should include (
        "\"provider\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":64," +
          "\"x-textus-datatype\":\"UserNotificationDeliveryProvider\"," +
          "\"x-textus-confidentiality\":\"public\"}"
      )

      And("Help derives the same multiplicity and constraints from the generated parameter")
      help.details("argumentDetails").contains(
        s"provider: ${parameter.datatype.name} ${parameter.multiplicity.mark} " +
          s"[min-length=$minlength, max-length=$maxlength]"
      ) shouldBe true
    }
  }

  private def _component(): Component = {
    val subsystem = Subsystem(
      name = "user-notification-boundary-projection-spec",
      configuration = ResolvedConfiguration(Configuration.empty, ConfigurationTrace.empty)
    )
    val bundle = new ComponentFactory().create(ComponentCreate(subsystem, ComponentOrigin.Main))
    subsystem.add(bundle)
    subsystem.components.find(_.name == UserNotificationComponent.name).getOrElse(
      fail("User Notification component is missing")
    )
  }

  private def _control(form: String, name: String): String =
    form.linesIterator.find(_.contains(s"""name="$name"""")).getOrElse(
      fail(s"$name form control is missing")
    )
}
