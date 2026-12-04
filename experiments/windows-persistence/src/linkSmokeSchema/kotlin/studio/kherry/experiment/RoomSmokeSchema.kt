package studio.kherry.experiment

import androidx.room.ConstructedBy
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor

@Entity
data class RoomSmokeEntry(@PrimaryKey val id: Int, val text: String)

@Dao
interface RoomSmokeDao {
    @Insert suspend fun insert(entry: RoomSmokeEntry)

    @Query("SELECT text FROM RoomSmokeEntry WHERE id = :id")
    suspend fun find(id: Int): String?
}

@Database(entities = [RoomSmokeEntry::class], version = 1, exportSchema = false)
@ConstructedBy(RoomSmokeDatabaseConstructor::class)
abstract class RoomSmokeDatabase : RoomDatabase() {
    abstract fun entries(): RoomSmokeDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object RoomSmokeDatabaseConstructor : RoomDatabaseConstructor<RoomSmokeDatabase> {
    override fun initialize(): RoomSmokeDatabase
}
