package com.musehelm.app.update

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

/** Expected user-facing failure during OTA check, download, verification, or install. */
class UpdateException(message: String, cause: Throwable? = null) : Exception(message, cause)

@Immutable
data class AndroidUpdateManifest(
    val versionCode: Long,
    val versionName: String,
    val fileName: String,
    val sha256: String,
    val sizeBytes: Long,
    val minSdk: Int,
    val changelog: List<String>,
    val publishedAt: String?,
) {
    companion object {
        private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")

        fun parseOrNull(obj: JSONObject?): AndroidUpdateManifest? {
            if (obj == null) return null
            return runCatching { parseStrict(obj) }.getOrNull()
        }

        fun parseStrict(obj: JSONObject): AndroidUpdateManifest = fromFields(
            versionCode = obj.optLong("versionCode", 0L),
            versionName = obj.optString("versionName"),
            fileName = obj.optString("fileName"),
            sha256 = obj.optString("sha256"),
            sizeBytes = obj.optLong("sizeBytes", 0L),
            minSdk = obj.optInt("minSdk", 28),
            changelog = obj.optJSONArray("changelog").toStringList(),
            publishedAt = obj.optString("publishedAt"),
        )

        fun fromFields(
            versionCode: Long,
            versionName: String,
            fileName: String,
            sha256: String,
            sizeBytes: Long,
            minSdk: Int = 28,
            changelog: List<String> = emptyList(),
            publishedAt: String? = null,
        ): AndroidUpdateManifest {
            val cleanName = versionName.trim()
            val cleanFile = fileName.trim().ifBlank { "Muse_Helm-android.apk" }
            val cleanSha = sha256.trim().lowercase()

            if (versionCode <= 0L) throw UpdateException("更新清单缺少有效的 versionCode")
            if (cleanName.isEmpty()) throw UpdateException("更新清单缺少 versionName")
            if (!SHA256_REGEX.matches(cleanSha)) throw UpdateException("更新清单校验值格式无效")
            if (sizeBytes <= 0L) throw UpdateException("更新清单缺少安装包大小")

            return AndroidUpdateManifest(
                versionCode = versionCode,
                versionName = cleanName,
                fileName = cleanFile,
                sha256 = cleanSha,
                sizeBytes = sizeBytes,
                minSdk = minSdk,
                changelog = changelog.map { it.trim() }.filter { it.isNotEmpty() },
                publishedAt = publishedAt?.trim()?.ifBlank { null },
            )
        }

        private fun JSONArray?.toStringList(): List<String> {
            if (this == null) return emptyList()
            return buildList {
                for (i in 0 until length()) {
                    val item = optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        }
    }
}
