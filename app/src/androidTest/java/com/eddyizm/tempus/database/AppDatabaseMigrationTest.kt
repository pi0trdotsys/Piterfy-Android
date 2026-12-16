package com.eddyizm.tempus.database

import androidx.media3.common.util.UnstableApi
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Prawdziwe wykonanie migracji Room na bazie SQLite (nie tylko deklaracje, które sprawdza PiterfyRoomMigrationGuardTest na JVM).
 * Każdy krok `@AutoMigration` N→N+1 jest uruchamiany osobno, a potem cały łańcuch od najstarszej wspieranej wersji do bieżącej;
 * `runMigrationsAndValidate` porównuje wynikowy schemat z wyeksportowanym (`app/schemas`, dostępnym jako assety androidTest).
 *
 * NIESPRAWDZONE w tym repozytorium: ten test wymaga urządzenia albo emulatora (`connected*AndroidTest`); skompilowano go, ale nie uruchomiono.
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class AppDatabaseMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    private val name = "migration-test"
    private val oldest = 10
    private val current = 23   // przy podniesieniu version w AppDatabase podnieś też tutaj (PiterfyRoomMigrationGuardTest pilnuje ciągłości)

    @Test fun everySingleStepMigrates() {
        for (from in oldest until current) {
            val database = "$name-$from"
            helper.createDatabase(database, from).close()
            helper.runMigrationsAndValidate(database, from + 1, true).close()
        }
    }

    @Test fun wholeChainMigrates() {
        helper.createDatabase("$name-chain", oldest).apply {
            // Wiersz pobrania sprzed migracji ma przetrwać cały łańcuch (tabela `download` jest podstawą uzgadniania pobrań).
            execSQL("INSERT OR REPLACE INTO download (id, download_state, is_dir, is_video) VALUES ('song-1', 1, 0, 0)")
            close()
        }
        helper.runMigrationsAndValidate("$name-chain", current, true).use { db ->
            db.query("SELECT download_state FROM download WHERE id = 'song-1'").use { cursor ->
                check(cursor.moveToFirst()) { "wiersz pobrania zniknął w trakcie migracji" }
                check(cursor.getInt(0) == 1) { "download_state zmieniony przez migrację" }
            }
        }
    }
}
