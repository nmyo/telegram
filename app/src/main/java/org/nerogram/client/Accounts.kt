package org.nerogram.client

import android.content.SharedPreferences
import org.json.JSONObject

internal data class AccountInfo(val slot: Int, val name: String, val phone: String, val avatar: String) {
    val title get() = name.ifBlank { phone.ifBlank { "已登录账号" } }
    fun encode() = JSONObject().put("name", name).put("phone", phone).put("avatar", avatar).toString()

    companion object {
        fun fromUser(slot: Int, user: JSONObject): AccountInfo {
            val name = (user.optString("first_name") + " " + user.optString("last_name")).trim()
            val phone = user.optString("phone_number").trimStart('+')
            val avatar = user.optJSONObject("profile_photo")?.optJSONObject("minithumbnail")?.optString("data").orEmpty()
            return AccountInfo(slot, name, if (phone.isEmpty()) "" else "+$phone", avatar)
        }
    }
}

internal fun SharedPreferences.accounts() = (1..3).mapNotNull { slot ->
    val data = getString("identity-$slot", null) ?: return@mapNotNull null
    val info = JSONObject(data)
    AccountInfo(slot, info.optString("name"), info.optString("phone"), info.optString("avatar"))
}

internal fun List<AccountInfo>.freeAccount(current: Int) =
    (1..3).firstOrNull { id -> id != current && none { it.slot == id } }
