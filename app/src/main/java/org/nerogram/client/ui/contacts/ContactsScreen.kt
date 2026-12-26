package org.nerogram.client.ui.contacts

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.nerogram.client.Panel
import org.nerogram.client.Person
import org.nerogram.client.R
import org.nerogram.client.Screen
import org.nerogram.client.ui
import org.nerogram.client.ui.theme.NeroDimens

private val AvatarColors = listOf(
    Color(0xFFC65754), Color(0xFFBF762F), Color(0xFF8768CA), Color(0xFF43966D),
    Color(0xFF31939E), Color(0xFF4789C4), Color(0xFFC35589)
)

internal fun contactInitial(name: String): String {
    val value = name.ifBlank { "?" }
    return runCatching { value.substring(0, value.offsetByCodePoints(0, 1)) }.getOrDefault("?")
}

internal fun contactHandle(username: String): String =
    if (username.isBlank()) "" else "@" + username.removePrefix("@")

@Composable
internal fun ContactsRoute(viewModel: ContactsViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val secretTarget by viewModel.secretTarget.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val compact = remember(context) {
        context.getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE).getInt("density", 0) == 1
    }
    ContactsScreen(
        state = state,
        secretTarget = secretTarget,
        compact = compact,
        onPerson = viewModel::openPerson,
        onRequestSecret = viewModel::requestSecret,
        onConfirmSecret = viewModel::confirmSecret,
        onDismissSecret = viewModel::dismissSecret,
        onPanel = viewModel::showPanel,
        onDismissError = viewModel::dismissError,
        onBack = viewModel::back,
        loadAvatar = viewModel::avatar
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContactsScreen(
    state: Screen,
    secretTarget: Person?,
    compact: Boolean,
    onPerson: (Person) -> Unit,
    onRequestSecret: (Person) -> Unit,
    onConfirmSecret: () -> Unit,
    onDismissSecret: () -> Unit,
    onPanel: (Panel) -> Unit,
    onDismissError: () -> Unit,
    onBack: () -> Unit,
    loadAvatar: suspend (Int, Int) -> Bitmap?
) {
    val context = LocalContext.current
    val ui = { text: String -> context.ui(text) }
    val colors = MaterialTheme.colorScheme

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.surface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text(ui("联系人"), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_menu_revert),
                            contentDescription = ui("返回"),
                            modifier = Modifier.size(20.dp),
                            tint = colors.primary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = colors.primaryContainer,
                    titleContentColor = colors.onPrimaryContainer,
                    navigationIconContentColor = colors.primary
                ),
                windowInsets = WindowInsets(0, 0, 0, 0)
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = colors.surface,
                tonalElevation = 0.dp,
                windowInsets = WindowInsets(0, 0, 0, 0)
            ) {
                val panels = listOf(
                    Triple(Panel.CHATS, R.drawable.ic_chats to R.drawable.ic_chats_filled, "消息"),
                    Triple(Panel.CONTACTS, R.drawable.ic_people to R.drawable.ic_people_filled, "联系人"),
                    Triple(Panel.SETTINGS, R.drawable.ic_settings to R.drawable.ic_settings_filled, "设置")
                )
                panels.forEach { (panel, icons, label) ->
                    val selected = state.panel == panel
                    NavigationBarItem(
                        selected = selected,
                        onClick = { if (!selected) onPanel(panel) },
                        icon = {
                            Icon(
                                painter = painterResource(if (selected) icons.second else icons.first),
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        label = {
                            Text(
                                ui(label),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (state.panel == panel) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = colors.primary,
                            selectedTextColor = colors.primary,
                            indicatorColor = colors.secondaryContainer,
                            unselectedIconColor = colors.onSurfaceVariant,
                            unselectedTextColor = colors.onSurfaceVariant
                        )
                    )
                }
            }
        }
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner).background(colors.surface)) {
            if (!state.error.isNullOrBlank()) {
                Surface(
                    onClick = onDismissError,
                    color = colors.errorContainer,
                    contentColor = colors.onErrorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        state.error.orEmpty() + ui("　·　点此关闭"),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = NeroDimens.ErrorHorizontal, vertical = NeroDimens.ErrorVertical)
                    )
                }
            }
            Text(
                ui("按状态排序 · 长按开启秘密聊天"),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = NeroDimens.ScreenHorizontal, vertical = NeroDimens.SectionVertical)
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (state.people.isEmpty()) {
                    Text(
                        text = if (state.searching) ui("正在获取联系人…") else ui("暂无联系人"),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().testTag("contacts_list"),
                        contentPadding = PaddingValues(bottom = NeroDimens.ListBottom)
                    ) {
                        itemsIndexed(
                            items = state.people,
                            key = { _, person -> person.id },
                            contentType = { _, _ -> "contact" }
                        ) { index, person ->
                            ContactRow(
                                person = person,
                                account = state.account,
                                compact = compact,
                                loadAvatar = loadAvatar,
                                onClick = { onPerson(person) },
                                onLongClick = { onRequestSecret(person) }
                            )
                            if (index < state.people.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = NeroDimens.DividerStart, end = NeroDimens.DividerEnd),
                                    color = colors.outlineVariant.copy(alpha = 0.45f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    secretTarget?.let { person ->
        AlertDialog(
            onDismissRequest = onDismissSecret,
            title = { Text("与 ${person.name} 开启秘密聊天？") },
            text = { Text(ui("仅本机可用，不同步到其他设备。目前只支持文字，不支持阅后即焚。")) },
            confirmButton = {
                TextButton(onClick = onConfirmSecret) { Text(ui("开启")) }
            },
            dismissButton = {
                TextButton(onClick = onDismissSecret) { Text(ui("取消")) }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContactRow(
    person: Person,
    account: Int,
    compact: Boolean,
    loadAvatar: suspend (Int, Int) -> Bitmap?,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    val ui = { text: String -> context.ui(text) }
    val title = person.name.ifBlank { ui("未命名联系人") }
    val handle = contactHandle(person.username)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("contact_${person.id}")
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(
                horizontal = NeroDimens.RowHorizontal,
                vertical = if (compact) NeroDimens.RowVerticalCompact else NeroDimens.RowVertical
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ContactAvatar(
            id = person.id,
            name = title,
            file = person.avatar?.small ?: 0,
            account = account,
            compact = compact,
            loadAvatar = loadAvatar
        )
        Spacer(Modifier.width(NeroDimens.AvatarGap))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (handle.isNotEmpty()) {
                Spacer(Modifier.height(NeroDimens.TitleGap))
                Text(
                    text = handle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ContactAvatar(
    id: Long,
    name: String,
    file: Int,
    account: Int,
    compact: Boolean,
    loadAvatar: suspend (Int, Int) -> Bitmap?
) {
    val background = AvatarColors[Math.floorMod(id, AvatarColors.size.toLong()).toInt()]
    val bitmap by produceState<Bitmap?>(initialValue = null, account, file) {
        value = null
        if (file > 0) value = loadAvatar(file, 256)
    }
    Box(
        modifier = Modifier
            .size(if (compact) NeroDimens.AvatarCompact else NeroDimens.Avatar)
            .clip(CircleShape)
            .background(background),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = contactInitial(name),
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
        bitmap?.let { image ->
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = "$name 的头像",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
