package studio.kherry.experiment

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

fun roomSmokeMain(args: Array<String>) = runBlocking {
    val path = args.single()
    val contents = "Kherry Windows 真机"
    open(path).let { database ->
        try {
            database.entries().insert(RoomSmokeEntry(270, contents))
        } finally {
            database.close()
        }
    }
    open(path).let { database ->
        try {
            check(database.entries().find(270) == contents)
        } finally {
            database.close()
        }
    }
    println("Windows Jetpack Room persisted and reopened bundled SQLite data")
}

private fun open(path: String): RoomSmokeDatabase =
    Room.databaseBuilder<RoomSmokeDatabase>(path)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.Default)
        .build()
