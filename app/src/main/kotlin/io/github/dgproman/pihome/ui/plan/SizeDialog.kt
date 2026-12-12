package io.github.dgproman.pihome.ui.plan

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.dgproman.pihome.R
import io.github.dgproman.pihome.plan.PlanDraft

/** How many columns and rows [draft] has. A step that would leave anything off the grid is not offered. */
@Composable
internal fun SizeDialog(
    draft: PlanDraft,
    onDone: (columns: Int, rows: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var columns by rememberSaveable { mutableIntStateOf(draft.columns) }
    var rows by rememberSaveable { mutableIntStateOf(draft.rows) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.plan_size)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Stepper(
                    count = columns,
                    words = R.plurals.plan_columns,
                    fewer = R.string.plan_fewer_columns,
                    more = R.string.plan_more_columns,
                    mayFewer = draft.setGrid(columns - 1, rows) != null,
                    mayMore = draft.setGrid(columns + 1, rows) != null,
                    onChange = { columns = it },
                )
                Stepper(
                    count = rows,
                    words = R.plurals.plan_rows,
                    fewer = R.string.plan_fewer_rows,
                    more = R.string.plan_more_rows,
                    mayFewer = draft.setGrid(columns, rows - 1) != null,
                    mayMore = draft.setGrid(columns, rows + 1) != null,
                    onChange = { rows = it },
                )
            }
        },
        confirmButton = { TextButton(onClick = { onDone(columns, rows) }) { Text(stringResource(R.string.dismiss)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Stepper(
    count: Int,
    @PluralsRes words: Int,
    @StringRes fewer: Int,
    @StringRes more: Int,
    mayFewer: Boolean,
    mayMore: Boolean,
    onChange: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onChange(count - 1) }, enabled = mayFewer) {
            Icon(painterResource(R.drawable.ic_remove), contentDescription = stringResource(fewer))
        }
        Text(pluralStringResource(words, count, count), Modifier.weight(1f), textAlign = TextAlign.Center)
        IconButton(onClick = { onChange(count + 1) }, enabled = mayMore) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(more))
        }
    }
}
