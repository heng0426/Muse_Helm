package com.musehelm.app.data

import android.content.Context
import com.musehelm.app.model.*
import org.json.JSONObject
import java.io.File

/**
 * Persistent on-device layout bundle storage (`filesDir/phone_layout_v2.json`).
 * Remembers this phone's full custom pages + referenced macroGroups across disconnects
 * and enables one-click push when pairing with a freshly installed Windows PC.
 */
class PhoneLayoutStore(private val storageFile: File) {
    constructor(context: Context) : this(File(context.filesDir, "phone_layout_v2.json"))

    fun load(): LocalPhoneLayoutBundle? {
        if (!storageFile.exists()) return null
        return runCatching {
            val raw = storageFile.readText(Charsets.UTF_8)
            ProtocolParsers.parseLocalBundle(JSONObject(raw))
        }.getOrNull()
    }

    fun save(bundle: LocalPhoneLayoutBundle) {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(ProtocolSerializers.localBundleToJson(bundle).toString(), Charsets.UTF_8)
            if (!tmp.renameTo(storageFile)) {
                tmp.copyTo(storageFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    companion object {
        /**
         * Returns true when this phone already remembers a customized layout from another PC
         * and just connected to a brand-new PC that has no saved layout record for this phone.
         */
        fun shouldPromptPushToNewPc(
            local: LocalPhoneLayoutBundle?,
            incoming: ConsoleSnapshot,
        ): Boolean {
            if (local == null || !local.customized || local.pages.isEmpty()) return false
            if (incoming.hasDeviceLayout) return false
            if (incoming.serverId.isBlank()) return false
            return local.lastSyncedServerId != incoming.serverId
        }
    }
}
