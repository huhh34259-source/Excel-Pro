package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.engine.CellValidator
import com.example.i18n.LocalStrings
import com.example.model.CellAddress
import com.example.model.CellData
import com.example.model.CellFontFamily
import com.example.model.CellStyle
import com.example.model.CellValidationType
import com.example.model.SortOrder
import com.example.ui.theme.CellPaletteFillHex
import com.example.ui.theme.CellPaletteTextHex

@Composable
fun CellEditDialog(
    address: CellAddress,
    cell: CellData,
    onDismiss: () -> Unit,
    onSave: (String, CellValidationType) -> Unit
) {
    val strings = LocalStrings.current
    var text by remember { mutableStateOf(cell.rawValue) }
    var valType by remember { mutableStateOf(cell.validationType) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(strings.editCell)
                Text(
                    text = address.toA1(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                // Quick formula chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("=SUM(", "=AVERAGE(", "=COUNT(").forEach { fn ->
                        FilterChip(
                            selected = false,
                            onClick = { text = "$fn${address.toA1()}:${address.toA1()})" },
                            label = { Text(fn.removeSuffix("("), style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        errorMsg = null
                    },
                    label = { Text(strings.cellValueOrFormula) },
                    isError = errorMsg != null,
                    supportingText = errorMsg?.let { err -> { Text(err) } },
                    singleLine = false,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cell_edit_input")
                )

                Text(
                    text = strings.validationTypeLabel,
                    style = MaterialTheme.typography.labelLarge
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        CellValidationType.TEXT to strings.validationText,
                        CellValidationType.NUMBER to strings.validationNumber,
                        CellValidationType.DATE to strings.validationDate
                    ).forEach { (type, label) ->
                        FilterChip(
                            selected = valType == type,
                            onClick = {
                                valType = type
                                errorMsg = null
                            },
                            label = { Text(label) },
                            modifier = Modifier.testTag("validation_${type.name.lowercase()}")
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (CellValidator.validate(text, valType)) {
                        onSave(text, valType)
                    } else {
                        errorMsg = when (valType) {
                            CellValidationType.NUMBER -> strings.validationErrorNumber
                            CellValidationType.DATE -> strings.validationErrorDate
                            CellValidationType.TEXT -> null
                        }
                    }
                },
                modifier = Modifier.testTag("cell_edit_save_button")
            ) {
                Text(strings.save)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel)
            }
        }
    )
}

@Composable
fun CellFormatDialog(
    address: CellAddress,
    initialStyle: CellStyle,
    onDismiss: () -> Unit,
    onApply: (CellStyle) -> Unit
) {
    val strings = LocalStrings.current
    var bold by remember { mutableStateOf(initialStyle.bold) }
    var fontFamily by remember { mutableStateOf(initialStyle.fontFamily) }
    var fontSizeSp by remember { mutableIntStateOf(initialStyle.fontSizeSp) }
    var textColorHex by remember { mutableStateOf(initialStyle.textColorHex) }
    var fillColorHex by remember { mutableStateOf(initialStyle.fillColorHex) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${strings.formatCell} (${address.toA1()})") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(strings.bold, style = MaterialTheme.typography.titleMedium)
                    Switch(
                        checked = bold,
                        onCheckedChange = { bold = it },
                        modifier = Modifier.testTag("format_bold_switch")
                    )
                }

                Text(strings.fontFamily, style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CellFontFamily.entries.forEach { fam ->
                        FilterChip(
                            selected = fontFamily == fam,
                            onClick = { fontFamily = fam },
                            label = { Text(fam.name) },
                            modifier = Modifier.testTag("format_font_${fam.name.lowercase()}")
                        )
                    }
                }

                Text(strings.fontSize, style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(11, 13, 15, 18).forEach { sz ->
                        FilterChip(
                            selected = fontSizeSp == sz,
                            onClick = { fontSizeSp = sz },
                            label = { Text("${sz}sp") }
                        )
                    }
                }

                Text(strings.textColor, style = MaterialTheme.typography.labelLarge)
                ColorSwatchRow(
                    palette = CellPaletteTextHex,
                    selectedHex = textColorHex,
                    onSelect = { textColorHex = it }
                )

                Text(strings.fillColor, style = MaterialTheme.typography.labelLarge)
                ColorSwatchRow(
                    palette = CellPaletteFillHex,
                    selectedHex = fillColorHex,
                    onSelect = { fillColorHex = it }
                )

                TextButton(
                    onClick = {
                        bold = false
                        fontFamily = CellFontFamily.SANS
                        fontSizeSp = 13
                        textColorHex = null
                        fillColorHex = null
                    }
                ) {
                    Text(strings.resetStyle)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onApply(
                        CellStyle(
                            bold = bold,
                            fontFamily = fontFamily,
                            fontSizeSp = fontSizeSp,
                            textColorHex = textColorHex,
                            fillColorHex = fillColorHex
                        )
                    )
                },
                modifier = Modifier.testTag("format_apply_button")
            ) {
                Text(strings.apply)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel)
            }
        }
    )
}

@Composable
private fun ColorSwatchRow(
    palette: List<String>,
    selectedHex: String?,
    onSelect: (String?) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .border(
                    width = if (selectedHex == null) 2.5.dp else 1.dp,
                    color = if (selectedHex == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    shape = CircleShape
                )
                .clickable { onSelect(null) },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Close, contentDescription = "Default", modifier = Modifier.size(16.dp))
        }
        palette.forEach { hex ->
            val color = parseHexColor(hex) ?: Color.Transparent
            val isSelected = selectedHex == hex
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(color)
                    .border(
                        width = if (isSelected) 2.5.dp else 1.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        shape = CircleShape
                    )
                    .clickable { onSelect(hex) },
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = null,
                        tint = if (hex == "FFFFFFFF" || hex == "FFCCFBF1" || hex == "FFFEF3C7") Color.Black else Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun ColumnOptionsDialog(
    colIndex: Int,
    currentFilterQuery: String,
    isProtected: Boolean,
    onDismiss: () -> Unit,
    onSort: (SortOrder) -> Unit,
    onFilter: (String) -> Unit
) {
    val strings = LocalStrings.current
    val colLabel = CellAddress.colIndexToLetters(colIndex)
    var filterText by remember { mutableStateOf(currentFilterQuery) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Column $colLabel") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!isProtected) {
                    OutlinedButton(
                        onClick = { onSort(SortOrder.ASCENDING) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sort_asc_button")
                    ) {
                        Text(strings.sortAscending)
                    }
                    OutlinedButton(
                        onClick = { onSort(SortOrder.DESCENDING) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sort_desc_button")
                    ) {
                        Text(strings.sortDescending)
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(strings.filterColumn, style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(
                    value = filterText,
                    onValueChange = { filterText = it },
                    placeholder = { Text(strings.filterContainsHint) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("column_filter_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onFilter(filterText) },
                modifier = Modifier.testTag("apply_filter_button")
            ) {
                Text(strings.apply)
            }
        },
        dismissButton = {
            Row {
                if (currentFilterQuery.isNotBlank()) {
                    TextButton(onClick = { onFilter("") }) {
                        Text(strings.clearFilter)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(strings.close)
                }
            }
        }
    )
}

@Composable
fun SheetPasswordDialog(
    isCurrentlyProtected: Boolean,
    onDismiss: () -> Unit,
    onProtect: (String) -> Unit,
    onUnlock: (String) -> Boolean
) {
    val strings = LocalStrings.current
    var password by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (isCurrentlyProtected) strings.unlockSheetTitle else strings.setPasswordTitle)
        },
        text = {
            OutlinedTextField(
                value = password,
                onValueChange = {
                    password = it
                    errorMsg = null
                },
                label = { Text(strings.enterPassword) },
                visualTransformation = PasswordVisualTransformation(),
                isError = errorMsg != null,
                supportingText = errorMsg?.let { err -> { Text(err) } },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sheet_password_input")
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isCurrentlyProtected) {
                        if (onUnlock(password)) {
                            onDismiss()
                        } else {
                            errorMsg = strings.wrongPassword
                        }
                    } else if (password.isNotBlank()) {
                        onProtect(password)
                        onDismiss()
                    }
                },
                modifier = Modifier.testTag("sheet_password_confirm_button")
            ) {
                Text(if (isCurrentlyProtected) strings.unlockSheet else strings.lockSheet)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel)
            }
        }
    )
}

@Composable
fun SheetNameDialog(
    title: String,
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val strings = LocalStrings.current
    var name by remember { mutableStateOf(initialName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(strings.sheetNameHint) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank()) onConfirm(name)
                }
            ) {
                Text(strings.ok)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel)
            }
        }
    )
}

fun parseHexColor(hex: String?): Color? {
    if (hex.isNullOrBlank()) return null
    return try {
        val normalized = if (hex.length == 6) "FF$hex" else hex
        Color(normalized.toLong(16))
    } catch (_: Exception) {
        null
    }
}
