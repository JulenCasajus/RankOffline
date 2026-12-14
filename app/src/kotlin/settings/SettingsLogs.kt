package org.rankoffline.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun SettingsLogsScreen(onBack: () -> Unit) {
    val revision by AppLog.revision.collectAsState()
    var lines by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(revision) {
        lines = withContext(Dispatchers.IO) { AppLog.readRecent() }
    }
    SettingsSubscreen(stringResource(R.string.settings_view_logs), onBack) {
        LazyColumn(
            Modifier.fillMaxSize().background(Bg).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = floatingNavigationContentPadding(bottom = 16.dp)
        ) {
            if (lines?.isEmpty() == true) item {
                Text(stringResource(R.string.settings_logs_empty),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(lines.orEmpty().asReversed()) { line ->
                Text(line, fontFamily = FontFamily.Monospace, fontSize = 10.sp,
                    lineHeight = 12.sp, color = MaterialTheme.colorScheme.onBackground)
            }
        }
    }
}
