package bg.norbekov.ochi

import org.json.JSONObject

/** Последното издание от GitHub (releases/latest). */
data class UpdateInfo(
    val versionName: String, // напр. "1.1" (от тага v1.1)
    val versionCode: Int?, // ред „versionCode: 5“ в описанието, ако го има
    val apkUrl: String,
    val sizeBytes: Long,
) {
    fun encode() = listOf(versionName, versionCode?.toString().orEmpty(), apkUrl, sizeBytes.toString()).joinToString("|")

    companion object {
        const val ASSET = "Norbekov-Ochi.apk"
        private val codeRe = Regex("versionCode\\s*[:=]\\s*(\\d+)", RegexOption.IGNORE_CASE)

        fun decode(s: String?): UpdateInfo? {
            val f = s?.split('|') ?: return null
            if (f.size < 4) return null
            return UpdateInfo(f[0], f[1].toIntOrNull(), f[2], f[3].toLongOrNull() ?: 0)
        }

        /** Чете отговора на GitHub API; null, ако няма APK файл или таг. */
        fun parse(json: String): UpdateInfo? {
            val o = JSONObject(json)
            if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
            val tag = o.optString("tag_name").trim().removePrefix("v").removePrefix("V")
            if (tag.isEmpty()) return null
            val assets = o.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name") == ASSET) {
                    val code = codeRe.find(o.optString("body"))?.groupValues?.get(1)?.toIntOrNull()
                    return UpdateInfo(tag, code, a.optString("browser_download_url"), a.optLong("size"))
                }
            }
            return null
        }

        /** Сравнява "4.1" > "4.0", "4.10" > "4.9", "5" > "4.9". */
        fun compareNames(a: String, b: String): Int {
            val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
            val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(x.size, y.size)) {
                val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
                if (c != 0) return c
            }
            return 0
        }
    }

    /** По-нова ли е от инсталираната? versionCode има предимство, ако е в описанието. */
    fun isNewerThan(curCode: Int, curName: String): Boolean =
        if (versionCode != null) versionCode > curCode else compareNames(versionName, curName) > 0
}
