package org.nerogram.client

import org.json.JSONObject
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

data class PollBallot(val id: Long, val labels: List<String>, val multiple: Boolean, val chosen: List<Int>, val enabled: Boolean) {
    fun accepts(ids: List<Int>) = enabled && ids.isNotEmpty() && (multiple || ids.size == 1) &&
        ids.distinct().size == ids.size && ids.all { it in labels.indices }
}

internal fun JSONObject.ballot(): PollBallot? {
    if (type != "messagePoll") return null
    val poll = optJSONObject("poll") ?: return null
    val options = poll.optJSONArray("options") ?: return null
    val indices = 0 until options.length()
    val chosen = indices.filter { options.optJSONObject(it)?.optBoolean("is_chosen") == true }
    return PollBallot(poll.optLong("id"), indices.map { options.optJSONObject(it)?.optJSONObject("text")?.optString("text").orEmpty() },
        poll.optBoolean("allows_multiple_answers"), chosen, !poll.optBoolean("is_closed") && poll.optJSONObject("vote_restriction_reason") == null &&
            (chosen.isEmpty() || poll.optBoolean("allows_revoting")) && indices.none { options.optJSONObject(it)?.optBoolean("is_being_chosen") == true })
}

@Composable
internal fun PollOptions(poll: PollBallot, vote: (List<Int>) -> Unit) {
    var checked by remember(poll) { mutableStateOf(poll.chosen) }
    poll.labels.forEachIndexed { i, label ->
        Row(Modifier.fillMaxWidth().clickable(enabled = poll.enabled) {
            checked = if (!poll.multiple) listOf(i) else if (i in checked) checked - i else checked + i
        }, verticalAlignment = Alignment.CenterVertically) {
            if (poll.multiple) Checkbox(i in checked, null, enabled = poll.enabled)
            else RadioButton(i in checked, null, enabled = poll.enabled)
            Text(label)
        }
    }
    if (poll.enabled) FilledTonalButton({ vote(checked) }, enabled = poll.accepts(checked) && checked.toSet() != poll.chosen.toSet()) {
        Text(LocalContext.current.ui("提交投票"))
    }
}
