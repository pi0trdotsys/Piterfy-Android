package com.eddyizm.tempus.database

import com.google.gson.JsonParser
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Strażnik migracji Room, bez urządzenia: czyta źródło `AppDatabase.java` i wyeksportowane schematy `app/schemas` (pliki JSON).
 *
 * Pilnuje tego, co kiedyś się zepsuło (podniesienie wersji bez migracji skasowało wszystkie tabele użytkownikom 4.22.x, zob.
 * `DownloadRepair`): (1) deklarowana `version` ma swój plik schematu, (2) każdy krok N→N+1 od początku łańcucha do bieżącej wersji jest
 * zadeklarowany jako `@AutoMigration` (albo ręczna `Migration`), (3) oba końce każdego kroku mają eksport schematu (Room bez niego nie zbuduje
 * migracji), (4) wersje starsze niż początek łańcucha mają jawną, świadomą ścieżkę awaryjną (`fallbackToDestructiveMigration`).
 *
 * UWAGA: to sprawdza DEKLARACJE, nie SQL. Prawdziwe wykonanie migracji na bazie z danymi robi `AppDatabaseMigrationTest` w `androidTest`
 * (`MigrationTestHelper`), który wymaga urządzenia albo emulatora i nie jest uruchamiany przez `test*UnitTest`.
 */
class PiterfyRoomMigrationGuardTest {
    private fun root(): File =
        listOf(".", "app").map { File(it) }.firstOrNull { File(it, "src/main/java/com/eddyizm/tempus/database/AppDatabase.java").isFile }
            ?: error("nie znaleziono AppDatabase.java")

    private fun source(): String = File(root(), "src/main/java/com/eddyizm/tempus/database/AppDatabase.java").readText(Charsets.UTF_8)

    private fun schemaDir(): File = File(root(), "schemas/com.eddyizm.tempus.database.AppDatabase").also { assertTrue("brak $it", it.isDirectory) }

    private fun declaredVersion(): Int =
        Regex("""@Database\([^)]*?version\s*=\s*(\d+)""", RegexOption.DOT_MATCHES_ALL).find(source())?.groupValues?.get(1)?.toInt()
            ?: error("nie znaleziono version w @Database")

    private fun autoMigrations(): List<Pair<Int, Int>> =
        Regex("""@AutoMigration\s*\(\s*from\s*=\s*(\d+)\s*,\s*to\s*=\s*(\d+)""").findAll(source())
            .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()

    private fun manualMigrations(): List<Pair<Int, Int>> =
        Regex("""new\s+Migration\s*\(\s*(\d+)\s*,\s*(\d+)\s*\)""").findAll(source())
            .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()

    private fun schemaVersions(): Map<Int, File> =
        schemaDir().listFiles { f -> f.extension == "json" }!!.associateBy { it.nameWithoutExtension.toInt() }.toSortedMap()

    @Test fun guardReadsSomethingReal() {
        assertTrue("wersja bazy wygląda nierealnie: ${declaredVersion()}", declaredVersion() >= 23)
        assertTrue("strażnik nie widzi migracji", autoMigrations().isNotEmpty())
        assertTrue("strażnik nie widzi schematów", schemaVersions().size >= 10)
    }

    @Test fun currentVersionHasItsExportedSchema() {
        val version = declaredVersion()
        val file = schemaVersions()[version] ?: error("brak schematu $version.json: uruchom build, który go eksportuje, i dodaj plik do repo")
        val database = JsonParser.parseString(file.readText(Charsets.UTF_8)).asJsonObject.getAsJsonObject("database")
        assertEquals("version w $version.json", version, database.get("version").asInt)
        assertTrue("pusty identityHash w $version.json", database.get("identityHash").asString.isNotBlank())
        assertEquals("nie ma schematu nowszego niż deklarowana wersja (zapomniane podniesienie version?)", version, schemaVersions().keys.max())
    }

    @Test fun everySchemaFileDeclaresItsOwnVersion() {
        for ((version, file) in schemaVersions()) {
            val database = JsonParser.parseString(file.readText(Charsets.UTF_8)).asJsonObject.getAsJsonObject("database")
            assertEquals("${file.name}: version w pliku", version, database.get("version").asInt)
        }
    }

    @Test fun everyStepFromTheChainStartToTheCurrentVersionIsDeclared() {
        val steps = (autoMigrations() + manualMigrations()).toSet()
        val start = steps.minOf { it.first }
        val current = declaredVersion()
        val missing = (start until current).filter { (it to it + 1) !in steps }
        assertEquals("brak migracji N→N+1 dla N=$missing (podniesienie wersji bez migracji kasuje dane użytkowników)", emptyList<Int>(), missing)
        assertTrue("najwyższy cel migracji (${steps.maxOf { it.second }}) ≠ bieżąca wersja $current", steps.maxOf { it.second } == current)
    }

    @Test fun noStepJumpsBackwardsOrSkipsVersionsSilently() {
        for ((from, to) in autoMigrations()) assertEquals("@AutoMigration($from→$to) przeskakuje wersje: każda ma być N→N+1", from + 1, to)
    }

    @Test fun bothEndsOfEveryAutoMigrationHaveSchemas() {
        val have = schemaVersions().keys
        val missing = autoMigrations().flatMap { listOf(it.first, it.second) }.distinct().filter { it !in have }
        assertEquals("@AutoMigration wymaga eksportu schematu obu końców; brakuje wersji", emptyList<Int>(), missing)
    }

    @Test fun versionsBeforeTheChainStartHaveAnExplicitDestructiveFallback() {
        val start = (autoMigrations() + manualMigrations()).minOf { it.first }
        if (start <= 1) return
        // Użytkownik z wersją sprzed łańcucha nie ma ścieżki migracji: bez tego aplikacja rzuciłaby wyjątek przy otwarciu bazy.
        assertTrue(
            "łańcuch zaczyna się od $start, a nie ma fallbackToDestructiveMigration(): starsze bazy wywróciłyby aplikację",
            source().contains("fallbackToDestructiveMigration()"),
        )
    }

    @Test fun downloadTableKeepsTheColumnsTheReconcilerReliesOn() {
        // PiterfyDownloadReconcile czyta id i download_state; zmiana nazwy któregoś bez zmiany zapytań DAO zepsułaby uzgadnianie po cichu.
        val schema = JsonParser.parseString(schemaVersions().getValue(declaredVersion()).readText(Charsets.UTF_8)).asJsonObject
        val entity = schema.getAsJsonObject("database").getAsJsonArray("entities").map { it.asJsonObject }.first { it.get("tableName").asString == "download" }
        val columns = entity.getAsJsonArray("fields").map { it.asJsonObject.get("columnName").asString }.toSet()
        assertTrue("tabela download bez id/download_state: $columns", columns.containsAll(listOf("id", "download_state")))
    }
}
