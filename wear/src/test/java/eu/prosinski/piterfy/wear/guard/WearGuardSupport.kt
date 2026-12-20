package eu.prosinski.piterfy.wear.guard

import java.io.File

/** Ścieżki projektu dla testów-strażników: testy jednostkowe Gradle biegną w katalogu modułu `wear/`. */
object Project {
    val wear: File = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "src/main/AndroidManifest.xml").exists() && File(it, "build.gradle").exists() }
    val root: File = wear.parentFile
    val app: File = File(root, "app")

    fun wearFile(path: String) = File(wear, path).also { check(it.exists()) { "Brak pliku: $it" } }
    fun rootFile(path: String) = File(root, path).also { check(it.exists()) { "Brak pliku: $it" } }

    fun kotlinSources(): List<File> = File(wear, "src/main/java").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    /** Nazwy i wartości `<string>` z pliku zasobów. */
    fun strings(file: File): Map<String, String> =
        Regex("""<string\s+name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(file.readText()).associate { it.groupValues[1] to it.groupValues[2] }
}
