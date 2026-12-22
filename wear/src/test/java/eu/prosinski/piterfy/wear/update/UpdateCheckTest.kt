package eu.prosinski.piterfy.wear.update

import eu.prosinski.piterfy.wear.update.UpdateCheck.Problem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class UpdateCheckTest {
    private val installed = ApkInfo("eu.prosinski.piterfy", 117, "4.29.0-piterfy.69", setOf("klucz"))
    private val newer = installed.copy(versionCode = 118, versionName = "4.29.0-piterfy.70")

    @Test fun `nowsza wersja z tym samym kluczem jest przyjmowana`() = assertNull(UpdateCheck.problem(newer, installed))

    @Test fun `plik ktory nie jest aplikacja`() = assertEquals(Problem.NOT_APP, UpdateCheck.problem(null, installed))

    @Test fun `obca aplikacja`() = assertEquals(Problem.OTHER_APP, UpdateCheck.problem(newer.copy(packageName = "zly.pakiet"), installed))

    @Test fun `ta sama albo starsza wersja`() {
        assertEquals(Problem.OLD_VERSION, UpdateCheck.problem(installed, installed))
        assertEquals(Problem.OLD_VERSION, UpdateCheck.problem(newer.copy(versionCode = 100), installed))
    }

    @Test fun `inny albo pusty podpis`() {
        assertEquals(Problem.OTHER_KEY, UpdateCheck.problem(newer.copy(signers = setOf("inny")), installed))
        assertEquals(Problem.OTHER_KEY, UpdateCheck.problem(newer.copy(signers = emptySet()), installed))
        assertEquals(Problem.OTHER_KEY, UpdateCheck.problem(newer.copy(signers = setOf("klucz", "drugi")), installed))
    }
}

class PhoneUpdateTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `odpowiedz o wersji niesie numer i nazwe`() {
        val o = Json.parseToJsonElement(PhoneUpdate.status(117, "4.29.0-piterfy.69").toString(Charsets.UTF_8)).jsonObject
        assertEquals("1", o["v"]!!.jsonPrimitive.content)
        assertEquals("117", o["versionCode"]!!.jsonPrimitive.content)
        assertEquals("4.29.0-piterfy.69", o["versionName"]!!.jsonPrimitive.content)
    }

    @Test fun `kopiowanie zapisuje caly strumien`() {
        val data = ByteArray(200_000) { (it % 251).toByte() }
        val out = File(tmp.root, "a/b.apk")
        PhoneUpdate.copy(data.inputStream(), out)
        assertArrayEquals(data, out.readBytes())
    }

    @Test fun `za duzy plik jest przerywany i kasowany`() {
        val out = File(tmp.root, "big.apk")
        try { PhoneUpdate.copy(ByteArray(1000).inputStream(), out, limit = 999); fail() } catch (e: IOException) { /* oczekiwane */ }
        assertFalse(out.exists())
    }

    @Test fun `pusty strumien to blad`() {
        val out = File(tmp.root, "empty.apk")
        try { PhoneUpdate.copy(ByteArray(0).inputStream(), out); fail() } catch (e: IOException) { /* oczekiwane */ }
        assertFalse(out.exists())
    }
}
