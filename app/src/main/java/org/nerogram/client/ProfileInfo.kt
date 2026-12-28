package org.nerogram.client

import org.json.JSONObject

data class ProfileInfo(
    val username: String = "", val description: String = "", val count: Int = 0,
    val joined: Boolean? = null, val canList: Boolean = false, val canEdit: Boolean = false,
    val administrator: Boolean = false, val adminCount: Int = 0, val blocked: Boolean? = null
)

enum class ProfileList { MEMBERS, ADMINS, COMMON }
data class ProfileEntry(val id: Long, val name: String)
sealed class ProfileChange {
    data class BlockBot(val blocked: Boolean) : ProfileChange()
    data class InviteBot(val target: Long) : ProfileChange()
    data class Description(val text: String) : ProfileChange()
}

internal fun groupProfileInfo(group: JSONObject, full: JSONObject): ProfileInfo {
    val status = group.optJSONObject("status")
    val creator = status?.type == "chatMemberStatusCreator"
    val admin = creator || status?.type == "chatMemberStatusAdministrator"
    val member = when (status?.type) {
        "chatMemberStatusCreator", "chatMemberStatusRestricted" -> status.optBoolean("is_member")
        "chatMemberStatusAdministrator", "chatMemberStatusMember" -> true
        "chatMemberStatusLeft" -> false
        else -> null
    }
    return ProfileInfo(
        username = group.optJSONObject("usernames")?.optJSONArray("active_usernames")?.optString(0).orEmpty(),
        description = full.optString("description"), count = full.optInt("member_count", group.optInt("member_count")),
        joined = member, canList = full.optBoolean("can_get_members") || full.has("members"),
        canEdit = full.type != "error" && (creator || status?.optJSONObject("rights")?.optBoolean("can_change_info") == true),
        administrator = admin, adminCount = full.optInt("administrator_count")
    )
}
