package bg.norbekov.ochi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateInfoTest {
    private fun rel(tag: String, body: String = "", asset: String = "Norbekov-Ochi.apk", pre: Boolean = false) = """
        {"tag_name":"$tag","name":"Норбеков Очи","draft":false,"prerelease":$pre,"body":"$body",
         "assets":[{"name":"$asset","size":1300000,
           "browser_download_url":"https://github.com/TomasBelchev/norbekov-ochi/releases/download/$tag/$asset"}]}
    """.trimIndent()

    @Test
    fun compareNames() {
        assertTrue(UpdateInfo.compareNames("4.1", "4.0") > 0)
        assertTrue(UpdateInfo.compareNames("4.10", "4.9") > 0)
        assertTrue(UpdateInfo.compareNames("5", "4.9") > 0)
        assertEquals(0, UpdateInfo.compareNames("4.0", "4"))
        assertTrue(UpdateInfo.compareNames("3.0", "4.0") < 0)
    }

    @Test
    fun parseAndCompare() {
        val u = UpdateInfo.parse(rel("v1.1", "Нови неща.\\nversionCode: 2"))!!
        assertEquals("1.1", u.versionName); assertEquals(2, u.versionCode); assertEquals(1300000L, u.sizeBytes)
        assertTrue(u.apkUrl.endsWith("/v1.1/Norbekov-Ochi.apk"))
        assertTrue(u.isNewerThan(1, "1.0"))
        assertFalse(u.isNewerThan(2, "1.1"))
        // без versionCode - по името от тага
        val t = UpdateInfo.parse(rel("v1.0"))!!
        assertFalse(t.isNewerThan(1, "1.0"))
        assertTrue(UpdateInfo.parse(rel("v1.2"))!!.isNewerThan(1, "1.0"))
        // по-старо издание никога не е „ново“
        assertFalse(UpdateInfo.parse(rel("v0.9"))!!.isNewerThan(1, "1.0"))
        // без APK или предварително издание - нищо
        assertNull(UpdateInfo.parse(rel("v9.0", asset = "notes.txt")))
        assertNull(UpdateInfo.parse(rel("v9.0", pre = true)))
        // запис/четене в настройките
        assertEquals(u, UpdateInfo.decode(u.encode()))
        assertNull(UpdateInfo.decode(null))
    }
}
