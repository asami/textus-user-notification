/*
 * @since   Jan.  1, 2027
 * @version Jan.  1, 2027
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.usernotification.impl

import org.goldenport.Consequence
import org.goldenport.cncf.action.ActionCall
import org.goldenport.cncf.unitofwork.ExecUowM
import org.goldenport.protocol.Request
import org.goldenport.protocol.operation.OperationResponse
import org.simplemodeling.model.datatype.EntityId
import org.simplemodeling.textus.usernotification.UserNotificationComponentEntityServiceNotificationOperations1.*

/** Keeps the receipt and its reservation identity stable through generated Entity operations. */
private[impl] final class NotificationReservationEntityFactory extends Factory {
  private val _protected_fields = Set("metadata", "recipientuserid", "dedupekey", "audiencekind", "audiencequery")

  private def _reservation(request: Request): Boolean =
    request.toRecord.getAs[EntityId]("id").exists(NotificationDedupe.isReservation)

  private def _field_name(name: String): String =
    name.filter(_.isLetterOrDigit).toLowerCase(java.util.Locale.ROOT)

  private def _sets_dedupe_key(request: Request): Boolean =
    request.toRecord.fields.exists(field => _field_name(field.key) == "dedupekey")

  private def _changes_reservation(request: Request): Boolean =
    _reservation(request) && request.toRecord.fields.exists(field => _protected_fields.contains(_field_name(field.key)))

  private def _reject_keyed_write(): Consequence[OperationResponse] =
    Consequence.stateConflict("Use Notification.createNotification to publish a notification with a dedupe key.")

  private def _check_write(request: Request, changesreservation: Boolean): Option[Consequence[OperationResponse]] =
    if (changesreservation)
      Some(_reject())
    else if (_sets_dedupe_key(request))
      Some(_reject_keyed_write())
    else
      None

  private def _reject(): Consequence[OperationResponse] =
    Consequence.stateConflict("The notification delivery reservation and receipt must be retained.")

  override def createCreateNotificationActionCall(
    core: ActionCall.Core,
    action: CreateNotificationCommand
  ): CreateNotificationActionCall = {
    val corearg = core
    val rejectedaction = action
    _check_write(action.request, _reservation(action.request)) match {
      case Some(rejection) =>
        new CreateNotificationActionCall with ActionCall.Core.Holder {
          override def core: ActionCall.Core = corearg
          override val action: CreateNotificationCommand = rejectedaction
          protected def build_Program: ExecUowM[OperationResponse] = exec_from(rejection)
        }
      case None => super.createCreateNotificationActionCall(core, action)
    }
  }

  override def createCreateNotificationRecordActionCall(
    core: ActionCall.Core,
    action: CreateNotificationRecordCommand
  ): CreateNotificationRecordActionCall = {
    val corearg = core
    val rejectedaction = action
    _check_write(action.request, _reservation(action.request)) match {
      case Some(rejection) =>
        new CreateNotificationRecordActionCall with ActionCall.Core.Holder {
          override def core: ActionCall.Core = corearg
          override val action: CreateNotificationRecordCommand = rejectedaction
          protected def build_Program: ExecUowM[OperationResponse] = exec_from(rejection)
        }
      case None => super.createCreateNotificationRecordActionCall(core, action)
    }
  }

  override def createSaveNotificationActionCall(
    core: ActionCall.Core,
    action: SaveNotificationCommand
  ): SaveNotificationActionCall = {
    val corearg = core
    val rejectedaction = action
    _check_write(action.request, _reservation(action.request)) match {
      case Some(rejection) =>
        new SaveNotificationActionCall with ActionCall.Core.Holder {
          override def core: ActionCall.Core = corearg
          override val action: SaveNotificationCommand = rejectedaction
          protected def build_Program: ExecUowM[OperationResponse] = exec_from(rejection)
        }
      case None => super.createSaveNotificationActionCall(core, action)
    }
  }

  override def createSaveNotificationRecordActionCall(
    core: ActionCall.Core,
    action: SaveNotificationRecordCommand
  ): SaveNotificationRecordActionCall = {
    val corearg = core
    val rejectedaction = action
    _check_write(action.request, _reservation(action.request)) match {
      case Some(rejection) =>
        new SaveNotificationRecordActionCall with ActionCall.Core.Holder {
          override def core: ActionCall.Core = corearg
          override val action: SaveNotificationRecordCommand = rejectedaction
          protected def build_Program: ExecUowM[OperationResponse] = exec_from(rejection)
        }
      case None => super.createSaveNotificationRecordActionCall(core, action)
    }
  }

  override def createUpdateNotificationActionCall(
    core: ActionCall.Core,
    action: UpdateNotificationCommand
  ): UpdateNotificationActionCall = {
    val corearg = core
    val rejectedaction = action
    _check_write(action.request, _changes_reservation(action.request)) match {
      case Some(rejection) =>
        new UpdateNotificationActionCall with ActionCall.Core.Holder {
          override def core: ActionCall.Core = corearg
          override val action: UpdateNotificationCommand = rejectedaction
          protected def build_Program: ExecUowM[OperationResponse] = exec_from(rejection)
        }
      case None => super.createUpdateNotificationActionCall(core, action)
    }
  }

  override def createUpdateNotificationRecordActionCall(
    core: ActionCall.Core,
    action: UpdateNotificationRecordCommand
  ): UpdateNotificationRecordActionCall = {
    val corearg = core
    val rejectedaction = action
    _check_write(action.request, _changes_reservation(action.request)) match {
      case Some(rejection) =>
        new UpdateNotificationRecordActionCall with ActionCall.Core.Holder {
          override def core: ActionCall.Core = corearg
          override val action: UpdateNotificationRecordCommand = rejectedaction
          protected def build_Program: ExecUowM[OperationResponse] = exec_from(rejection)
        }
      case None => super.createUpdateNotificationRecordActionCall(core, action)
    }
  }

  override def createDeleteNotificationActionCall(
    core: ActionCall.Core,
    action: DeleteNotificationCommand
  ): DeleteNotificationActionCall = {
    val corearg = core
    val rejectedaction = action
    if (_reservation(action.request))
      new DeleteNotificationActionCall with ActionCall.Core.Holder {
        override def core: ActionCall.Core = corearg
        override val action: DeleteNotificationCommand = rejectedaction
        protected def build_Program: ExecUowM[OperationResponse] = exec_from(_reject())
      }
    else
      super.createDeleteNotificationActionCall(core, action)
  }

  override def createDeleteNotificationHardActionCall(
    core: ActionCall.Core,
    action: DeleteNotificationHardCommand
  ): DeleteNotificationHardActionCall = {
    val corearg = core
    val rejectedaction = action
    if (_reservation(action.request))
      new DeleteNotificationHardActionCall with ActionCall.Core.Holder {
        override def core: ActionCall.Core = corearg
        override val action: DeleteNotificationHardCommand = rejectedaction
        protected def build_Program: ExecUowM[OperationResponse] = exec_from(_reject())
      }
    else
      super.createDeleteNotificationHardActionCall(core, action)
  }
}
