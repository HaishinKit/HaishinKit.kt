package com.haishinkit.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Suppress("ktlint:standard:function-naming")
@Composable
fun LicenseScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var selectedPath by rememberSaveable { mutableStateOf<String?>(null) }
    val catalog by produceState<Result<List<LicenseEntry>>?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { loadLicenseCatalog(context.assets) } }
    }
    val entries = catalog?.getOrNull().orEmpty()
    val selected = entries.firstOrNull { it.path == selectedPath }
    val back = { if (selectedPath != null) selectedPath = null else onBack() }
    BackHandler(onBack = back)
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.widthIn(max = 800.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.licenses_back)) }
            Text(selected?.title ?: stringResource(R.string.licenses_title), style = MaterialTheme.typography.titleLarge)
        }
        when {
            catalog == null -> CircularProgressIndicator(Modifier.padding(24.dp))
            catalog?.isFailure == true -> Text(stringResource(R.string.licenses_error), modifier = Modifier.padding(16.dp))
            selected != null -> LicenseText(selected.path)
            else -> LazyColumn(
                Modifier.widthIn(max = 800.dp).fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                item { Text(stringResource(R.string.licenses_intro), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp)) }
                items(entries, key = { it.path }) { entry ->
                    ListItem(
                        headlineContent = { Text(entry.title) },
                        modifier = Modifier.fillMaxWidth().clickable { selectedPath = entry.path },
                    )
                }
            }
        }
    }
}

@Suppress("ktlint:standard:function-naming")
@Composable
private fun LicenseText(path: String) {
    val context = LocalContext.current
    val text by produceState<Result<String>?>(null, path) {
        value = null
        value = withContext(Dispatchers.IO) { runCatching { context.assets.open(path).bufferedReader().use { it.readText() } } }
    }
    when {
        text == null -> CircularProgressIndicator(Modifier.padding(24.dp))
        text?.isFailure == true -> Text(stringResource(R.string.licenses_error), modifier = Modifier.padding(16.dp))
        else -> LazyColumn(
            Modifier.widthIn(max = 800.dp).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(text!!.getOrThrow().split(Regex("\n\\s*\n"))) { paragraph ->
                SelectionContainer { Text(paragraph, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}
