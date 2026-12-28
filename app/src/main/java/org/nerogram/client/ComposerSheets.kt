package org.nerogram.client

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SheetPanel(close: () -> Unit, composer: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    if (composer) {
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(Unit) { keyboard?.hide() }
    }
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = composer),
        containerColor = MaterialTheme.colorScheme.surface,
        content = content
    )
}

@Composable
internal fun ActionSheet(title: String, items: List<String>, destructive: Int, choose: (Int) -> Unit, close: () -> Unit) {
    SheetPanel(close, composer = false) {
        LazyColumn(Modifier.fillMaxWidth()) {
            item {
                Text(title, Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            itemsIndexed(items) { index, name ->
                Box(Modifier.fillMaxWidth().heightIn(min = 50.dp)
                    .clickable(role = Role.Button) { close(); choose(index) }
                    .padding(horizontal = 20.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                    Text(name, fontSize = 16.sp, color = if (index == destructive) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}
