package com.haishinkit.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

@Suppress("ktlint:standard:function-naming")
@Composable
internal fun ScreenObjectWebPageEditor(
    initial: SampleWebPageSettings,
    saving: Boolean,
    saveError: String?,
    onConfirm: (SampleWebPageSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    var url by rememberSaveable { mutableStateOf(initial.url) }
    var html by rememberSaveable { mutableStateOf(initial.html) }
    var rate by rememberSaveable { mutableStateOf(initial.frameRate.toString()) }
    var usesHTML by rememberSaveable { mutableStateOf(initial.html.isNotEmpty()) }
    val settings = SampleWebPageSettings(url.trim(), if (usesHTML) html else "", rate.toIntOrNull() ?: 0)
    val validation = if (usesHTML && html.isBlank()) R.string.web_page_html_required else settings.error
    AlertDialog(
        modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(0.94f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.web_page_edit)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !usesHTML, onClick = { usesHTML = false }, enabled = !saving, label = { Text("URL") })
                    FilterChip(selected = usesHTML, onClick = { usesHTML = true }, enabled = !saving, label = { Text("HTML") })
                }
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    enabled = !saving,
                    label = { Text(stringResource(if (usesHTML) R.string.web_page_base_url else R.string.web_page_url)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    isError = validation == R.string.web_page_invalid_url,
                )
                if (usesHTML) {
                    OutlinedTextField(
                        value = html, onValueChange = { html = it }, enabled = !saving,
                        label = { Text("HTML") }, textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 240.dp), minLines = 4, maxLines = 8,
                        isError = validation == R.string.web_page_html_required,
                    )
                }
                OutlinedTextField(
                    value = rate,
                    onValueChange = { rate = it },
                    enabled = !saving,
                    label = { Text(stringResource(R.string.web_page_rate)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    isError = validation == R.string.web_page_invalid_rate,
                )
                if (validation != null) Text(stringResource(validation), color = MaterialTheme.colorScheme.error)
                if (saveError != null) Text(saveError, color = MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.web_page_audio_notice), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(settings) }, enabled = !saving && validation == null) {
                Text(stringResource(if (saving) R.string.web_page_applying else R.string.web_page_apply))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text(stringResource(R.string.web_page_cancel)) } },
    )
}
