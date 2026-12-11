package io.github.dgproman.pihome.ui.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.dgproman.pihome.R
import io.github.dgproman.pihome.plan.MAX_LABEL

/**
 * An area's name and kind. A kind this app does not know is shown as "other"
 * and kept unless another is chosen. A name still the kind's own follows the kind.
 */
@Composable
internal fun AreaDialog(
    title: String,
    kind: String,
    label: String,
    onDone: (kind: String, label: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var chosen by rememberSaveable { mutableStateOf(kind) }
    var name by rememberSaveable { mutableStateOf(label) }
    val names = AREA_KINDS.associateWith { stringResource(kindName(it)) }
    val shown = if (chosen in AREA_KINDS) chosen else "other"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.takeCodePoints(MAX_LABEL) },
                    label = { Text(stringResource(R.string.area_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.area_kind), style = MaterialTheme.typography.titleSmall)
                Column(Modifier.selectableGroup()) {
                    AREA_KINDS.forEach { option ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .selectable(selected = shown == option, role = Role.RadioButton) {
                                    if (shown != option) {
                                        if (name.trim() == names[shown]) name = names.getValue(option)
                                        chosen = option
                                    }
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = shown == option, onClick = null)
                            Text(names.getValue(option), modifier = Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onDone(chosen, name.trim()) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.dismiss))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** At most [n] characters, never cutting one in two. */
private fun String.takeCodePoints(n: Int): String = if (codePointCount(0, length) <= n) this else substring(0, offsetByCodePoints(0, n))
