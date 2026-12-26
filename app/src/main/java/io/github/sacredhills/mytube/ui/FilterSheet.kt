package io.github.sacredhills.mytube.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.sacredhills.mytube.core.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterSheet(current: Filters, onDismiss: () -> Unit, onApply: (Filters) -> Unit) {
    var f by remember { mutableStateOf(current) }
    var min by remember { mutableStateOf(current.minMinutes?.toString() ?: "") }
    var max by remember { mutableStateOf(current.maxMinutes?.toString() ?: "") }
    var views by remember { mutableStateOf(current.minViews?.toString() ?: "") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Choice("Prioritize", Priority.entries, f.priority, { it.label }) { f = f.copy(priority = it) }
            Choice("Upload date", UploadDate.entries, f.uploadDate, { it.label }) { f = f.copy(uploadDate = it) }
            Choice("Order the results", Order.entries, f.order, { it.label }) { f = f.copy(order = it) }

            Text("Priority, features and Hide Shorts only affect YouTube.", style = MaterialTheme.typography.bodySmall)
            Text("Features", style = MaterialTheme.typography.titleSmall)
            Chips {
                Feature.entries.forEach { feature ->
                    FilterChip(
                        selected = feature in f.features,
                        onClick = {
                            f = f.copy(
                                features = if (feature in f.features) f.features - feature else f.features + feature
                            )
                        },
                        label = { Text(feature.label) },
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Hide Shorts", Modifier.weight(1f))
                Switch(
                    checked = f.hideShorts,
                    onCheckedChange = { f = f.copy(hideShorts = it, shortsOnly = f.shortsOnly && !it) },
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Shorts only (YouTube)", Modifier.weight(1f))
                Switch(
                    checked = f.shortsOnly,
                    onCheckedChange = { f = f.copy(shortsOnly = it, hideShorts = f.hideShorts && !it) },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Min minutes", min, Modifier.weight(1f)) { min = it }
                NumberField("Max minutes", max, Modifier.weight(1f)) { max = it }
            }
            NumberField("Minimum views", views, Modifier.fillMaxWidth()) { views = it }
            TextFilter("Only these channels (comma separated)", f.onlyChannels) { f = f.copy(onlyChannels = it) }
            TextFilter("Block channels", f.blockedChannels) { f = f.copy(blockedChannels = it) }
            TextFilter("Block words in titles", f.blockedWords) { f = f.copy(blockedWords = it) }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    f = Filters()
                    min = ""
                    max = ""
                    views = ""
                }) { Text("Reset") }
                Spacer(Modifier.weight(1f))
                Button(onClick = {
                    onApply(f.copy(minMinutes = min.toIntOrNull(), maxMinutes = max.toIntOrNull(), minViews = views.toLongOrNull()))
                }) { Text("Apply") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun <T> Choice(title: String, options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    Chips {
        options.forEach { option ->
            FilterChip(selected = option == selected, onClick = { onSelect(option) }, label = { Text(label(option)) })
        }
    }
}

@Composable
private fun NumberField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { text -> onChange(text.filter { it.isDigit() }.take(9)) },
        label = { Text(label) },
        singleLine = true,
        modifier = modifier,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
private fun TextFilter(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
}
