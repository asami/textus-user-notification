/*
 * @since   Dec. 28, 2026
 * @version Dec. 28, 2026
 * @author  ASAMI, Tomoharu
 */
package org.simplemodeling.textus.usernotification

import java.nio.file.{Files, LinkOption, Path}
import java.sql.Connection
import org.goldenport.cncf.datastore.sql.SqliteExactOwnerMigration
import org.goldenport.cncf.datastore.sql.SqliteExactOwnerMigration.VerifiedOwnerBinding
import org.goldenport.cncf.entity.EntityPersistent
import org.goldenport.cncf.security.AuthenticationProviderIdentity
import org.goldenport.record.{Field, Record}
import org.simplemodeling.model.datatype.{EntityCollectionId, EntityId}
import org.simplemodeling.textus.usernotification.entity.{
  Notification,
  NotificationDeliveryAttempt,
  NotificationPreference,
  NotificationUserState
}
import org.sqlite.SQLiteDataSource
import scala.util.Using
import scala.util.control.NonFatal

object UserNotificationDatabaseUpgrade {
  private val _batch_size = 256
  private val _owner_collections = Set(Notification.collectionId, NotificationUserState.collectionId)
  private val _owner_reference_column = "cncf_owner_reference_v1"
  private val _account_provider = "textus-user-account"
  private val _account_component = "org.simplemodeling.textus.UserAccount"

  final case class Result(rewrittenRows: Int, boundOwners: Int, alreadyBoundOwners: Int, unmatchedOwners: Int)

  private final case class OwnerSource(
    accounts: LegacyNotificationOwners.Index,
    provider: AuthenticationProviderIdentity
  )

  private final case class OwnerCounts(written: Int = 0, alreadybound: Int = 0, unmatched: Int = 0)

  def main(args: Array[String]): Unit =
    args match {
      case Array(source, destination) =>
        val count = upgrade(Path.of(source), Path.of(destination))
        println(s"Upgraded $count notification rows in $destination")
      case Array(source, destination, "--user-accounts", accounts, "--authentication-binding", binding) =>
        val result = upgradeWithUserAccounts(Path.of(source), Path.of(destination), Path.of(accounts), binding)
        println(s"Upgraded ${result.rewrittenRows} notification rows in $destination")
        println(s"Owners bound=${result.boundOwners} already-bound=${result.alreadyBoundOwners} unmatched=${result.unmatchedOwners}")
      case _ =>
        throw new IllegalArgumentException(
          "Supply a User Notification 0.6.0 SQLite source and a new destination. " +
            "For multi-user owner migration also supply --user-accounts <paired-snapshot> --authentication-binding <binding>."
        )
    }

  def upgrade(source: Path, destination: Path): Int =
    _upgrade(source, destination, None).rewrittenRows

  def upgradeWithUserAccounts(
    source: Path,
    destination: Path,
    accountSnapshot: Path,
    authenticationBinding: String
  ): Result = {
    require(Files.isRegularFile(accountSnapshot), "The paired User Account snapshot must be an existing SQLite file.")
    require(!Files.isSameFile(source, accountSnapshot), "The User Account snapshot must be separate from the notification database.")
    require(authenticationBinding.nonEmpty && authenticationBinding == authenticationBinding.trim,
      "Supply the selected User Account provider binding for this deployment.")
    val accounts = Using.resource(_open_database(_readonly_url(accountSnapshot)))(LegacyNotificationOwners.load)
    val provider = AuthenticationProviderIdentity(authenticationBinding, _account_provider, _account_component)
    _upgrade(source, destination, Some(OwnerSource(accounts, provider)))
  }

  private def _upgrade(source: Path, destination: Path, owners: Option[OwnerSource]): Result = {
    require(Files.isRegularFile(source), "The source must be an existing SQLite file.")
    require(Files.notExists(destination, LinkOption.NOFOLLOW_LINKS), "The destination must be a new file.")
    val output = destination.toAbsolutePath.normalize()
    val snapshot = Files.createTempFile(output.getParent, ".user-notification-0.6.1-", ".sqlite")
    try {
      Using.resource(_open_database(_readonly_url(source))) { connection =>
        Using.resource(connection.prepareStatement("VACUUM INTO ?")) { statement =>
          statement.setString(1, snapshot.toString)
          statement.executeUpdate()
        }
      }
      val result = Using.resource(_open_database(s"jdbc:sqlite:$snapshot")) { connection =>
        connection.setAutoCommit(false)
        try {
          val counts = Vector(
            _upgrade_table[Notification](connection, Notification.collectionId),
            _upgrade_table[NotificationDeliveryAttempt](connection, NotificationDeliveryAttempt.collectionId),
            _upgrade_table[NotificationPreference](connection, NotificationPreference.collectionId),
            _upgrade_table[NotificationUserState](connection, NotificationUserState.collectionId)
          ).flatten
          require(counts.nonEmpty, "The source does not contain a User Notification entity table.")
          val bound = owners.fold(OwnerCounts())(value => _bind_owners(connection, value))
          connection.commit()
          Result(counts.sum, bound.written, bound.alreadybound, bound.unmatched)
        } catch {
          case NonFatal(error) =>
            connection.rollback()
            throw error
        }
      }
      Files.move(snapshot, output)
      result
    } finally {
      Files.deleteIfExists(snapshot)
    }
  }

  private def _readonly_url(path: Path): String =
    s"jdbc:sqlite:${path.toRealPath().toUri.toASCIIString}?mode=ro"

  private def _bind_owners(connection: Connection, source: OwnerSource): OwnerCounts = {
    var counts = OwnerCounts()
    val hasnotifications = _table_exists(connection, Notification.collectionId.name)
    Vector(Notification.collectionId, NotificationUserState.collectionId).foreach { collection =>
      if (_table_exists(connection, collection.name)) {
        val table = _quote_identifier(collection.name)
        var rows = _read_batch(connection, table, None)
        while (rows.nonEmpty) {
          val bindings = rows.flatMap { row =>
            val linked = collection != NotificationUserState.collectionId ||
              (hasnotifications && _has_notification(connection, row))
            Option.when(linked)(row).flatMap(source.accounts.find(collection, _)).map { matched =>
              VerifiedOwnerBinding(collection, matched.entityId.print, matched.legacyOwner, matched.principalId)
            }
          }
          val bound = SqliteExactOwnerMigration.bindVerifiedOwnersC(
            connection, _owner_collections, source.provider, bindings
          ).TAKE
          counts = OwnerCounts(
            counts.written + bound.written,
            counts.alreadybound + bound.alreadyBound,
            counts.unmatched + rows.size - bindings.size
          )
          rows = _read_batch(connection, table, rows.last.getString("id"))
        }
      }
    }
    counts
  }

  private def _has_notification(connection: Connection, row: Record): Boolean =
    row.getString("notificationId").exists { text =>
      EntityId.parse(text).toOption.exists(id => id.collection == Notification.collectionId && id.print == text) &&
        Using.resource(connection.prepareStatement("SELECT 1 FROM notification WHERE id = ?")) { statement =>
          statement.setString(1, text)
          Using.resource(statement.executeQuery())(_.next())
        }
    }

  private def _table_exists(connection: Connection, name: String): Boolean =
    Using.resource(connection.prepareStatement(
      "SELECT 1 FROM sqlite_schema WHERE type = 'table' AND name = ?"
    )) { statement =>
      statement.setString(1, name)
      Using.resource(statement.executeQuery())(_.next())
    }

  private def _open_database(url: String): Connection = {
    val datasource = new SQLiteDataSource()
    datasource.setUrl(url)
    datasource.getConnection()
  }

  private def _quote_identifier(value: String): String =
    "\"" + value.replace("\"", "\"\"") + "\""

  private def _upgrade_table[A](connection: Connection, collection: EntityCollectionId)(
    using persistent: EntityPersistent[A]
  ): Option[Int] = {
    Option.when(_table_exists(connection, collection.name)) {
      val mapping = persistent.storeRowMapping.getOrElse(
        throw new IllegalStateException(s"Missing store mapping for ${collection.name}")
      )
      val columns = mapping.fields.map(_.storageName).toSet - "id"
      val table = _quote_identifier(collection.name)
      var after = Option.empty[String]
      var changed = 0
      var rows = _read_batch(connection, table, after)
      while (rows.nonEmpty) {
        rows.foreach { row =>
          val id = row.getString("id").getOrElse(throw new IllegalArgumentException(s"Missing identity in $table"))
          // The framework checks and retains its managed owner reference separately from the entity codec.
          val payload = if (_owner_collections.contains(collection))
            Record(row.fields.filterNot(_.key == _owner_reference_column))
          else row
          val current = persistent.fromStoreRecordC(collection, payload)
          val entity = current.toOption.getOrElse(persistent.fromStoreRecord(payload).TAKE)
          require(persistent.id(entity).print == id, s"Storage conversion changed identity $id in $table")
          if (current.isFaillure) {
            val encoded = persistent.toStoreRecordC(collection, entity).TAKE
            val restored = persistent.fromStoreRecordC(collection, encoded).TAKE
            require(persistent.id(restored).print == id, s"Storage encoding changed identity $id in $table")
            val changes = encoded.fields.filter { field =>
              columns.contains(field.key) && row.getAny(field.key).exists(value => !encoded.getAny(field.key).contains(value))
            }
            if (changes.nonEmpty) {
              _write_row(connection, table, id, changes)
              changed += 1
            }
          }
          after = Some(id)
        }
        rows = _read_batch(connection, table, after)
      }
      changed
    }
  }

  private def _read_batch(connection: Connection, table: String, after: Option[String]): Vector[Record] = {
    val where = after.fold("")(_ => "WHERE id > ?")
    Using.resource(connection.prepareStatement(s"SELECT * FROM $table $where ORDER BY id LIMIT $_batch_size")) { statement =>
      after.foreach(statement.setString(1, _))
      Using.resource(statement.executeQuery()) { rows =>
        val metadata = rows.getMetaData
        val columns = (1 to metadata.getColumnCount).toVector
        Iterator.continually(rows.next()).takeWhile(identity).map { _ =>
          Record(columns.flatMap { index =>
            Option(rows.getObject(index)).map(value => Field(metadata.getColumnLabel(index), Field.Value.Single(value)))
          })
        }.toVector
      }
    }
  }

  private def _write_row(connection: Connection, table: String, id: String, fields: Vector[Field]): Unit = {
    val assignments = fields.map(field => s"${_quote_identifier(field.key)} = ?").mkString(", ")
    Using.resource(connection.prepareStatement(s"UPDATE $table SET $assignments WHERE id = ?")) { statement =>
      fields.zipWithIndex.foreach { case (field, index) =>
        statement.setObject(index + 1, field.value.single.asInstanceOf[AnyRef])
      }
      statement.setString(fields.size + 1, id)
      require(statement.executeUpdate() == 1, s"Expected one row for $id in $table")
    }
  }
}
