package zone.gtfs.wifi.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [SessionEntity::class, SampleEntity::class, NetTestEntity::class],
    version = 2,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao

    companion object {
        fun open(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "wifi.db")
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}

private const val SESSIONS_V1_COLUMNS = "`id`, `kind`, `state`, `startedAt`, `endedAt`, `title`, `tripJson`, " +
    "`stationJson`, `shape`, `shapePrecision`, `reportsJson`, `checklistJson`, `payload`, `keptSamples`, " +
    "`keptNetTests`, `sentAt`, `lastError`"

/**
 * Makes `sessions.kind` nullable and adds the vehicle and trip detail
 * columns. SQLite cannot drop NOT NULL in place, so the table is rebuilt;
 * foreign keys are only enforced once the database is open, so the samples
 * and net tests stay.
 */
val MIGRATION_1_2_SQL = listOf(
    "CREATE TABLE `sessions_new` (`id` TEXT NOT NULL, `kind` TEXT, `state` TEXT NOT NULL, " +
        "`startedAt` INTEGER NOT NULL, `endedAt` INTEGER, `title` TEXT NOT NULL, `tripJson` TEXT, " +
        "`legJson` TEXT, `alightingStopId` TEXT, `carNumber` TEXT, `travelClass` TEXT, " +
        "`stationJson` TEXT, `shape` TEXT, `shapePrecision` INTEGER, `reportsJson` TEXT, " +
        "`checklistJson` TEXT, `payload` TEXT, `keptSamples` INTEGER, `keptNetTests` INTEGER, " +
        "`sentAt` INTEGER, `lastError` TEXT, PRIMARY KEY(`id`))",
    "INSERT INTO `sessions_new` ($SESSIONS_V1_COLUMNS) SELECT $SESSIONS_V1_COLUMNS FROM `sessions`",
    "DROP TABLE `sessions`",
    "ALTER TABLE `sessions_new` RENAME TO `sessions`",
)

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        for (sql in MIGRATION_1_2_SQL) db.execSQL(sql)
    }
}
