package com.example.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.FormatColorText
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.FormulaEngine
import com.example.i18n.LocalStrings
import com.example.model.CellAddress
import com.example.model.CellData
import com.example.model.CellFontFamily
import com.example.model.CellStyle
import com.example.model.CellValidationType
import com.example.model.SheetData
import com.example.model.SortOrder
import com.example.model.ThemeMode
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.CellMatchTintDark
import com.example.ui.theme.CellMatchTintLight
import com.example.ui.theme.CellModifiedTintDark
import com.example.ui.theme.CellModifiedTintLight
import com.example.ui.theme.CellSelectedTintDark
import com.example.ui.theme.CellSelectedTintLight
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PlusJakartaSansFamily
import com.example.viewmodel.EditorUiState
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ROW_NUM_WIDTH = 52.dp
private val CELL_WIDTH = 122.dp
private val CELL_HEIGHT = 40.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    editorState: EditorUiState,
    themeMode: ThemeMode,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSelectCell: (CellAddress) -> Unit,
    onUpdateCell: (Int, Int, String, CellValidationType) -> Unit,
    onUpdateCellStyle: (Int, Int, CellStyle) -> Unit,
    onCopyCell: () -> Unit,
    onPasteCell: () -> Unit,
    onToggleFreezeHeader: () -> Unit,
    onInsertRowBelow: () -> Unit,
    onDeleteRow: () -> Unit,
    onInsertColRight: () -> Unit,
    onDeleteCol: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onNextMatch: () -> CellAddress?,
    onPrevMatch: () -> CellAddress?,
    onSortColumn: (Int, SortOrder) -> Unit,
    onApplyFilter: (Int, String) -> Unit,
    onSwitchSheet: (Int) -> Unit,
    onAddSheet: (String) -> Unit,
    onRenameSheet: (String) -> Unit,
    onDeleteSheet: () -> Unit,
    onProtectSheet: (String) -> Unit,
    onUnlockSheet: (String) -> Boolean,
    onSaveBackup: () -> Unit,
    onExportPreview: () -> Unit
) {
    val strings = LocalStrings.current
    val workbook = editorState.workbook ?: return
    val sheet = workbook.activeSheet
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val listState = rememberLazyListState()
    val horizontalScroll = rememberScrollState()
    val scope = rememberCoroutineScope()

    var showSearchBar by remember { mutableStateOf(false) }
    var editingCell by remember { mutableStateOf<CellAddress?>(null) }
    var formattingCell by remember { mutableStateOf<CellAddress?>(null) }
    var columnMenuIndex by remember { mutableStateOf<Int?>(null) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var showAddSheetDialog by remember { mutableStateOf(false) }
    var showRenameSheetDialog by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }

    val selectedAddr = editorState.selectedCell ?: CellAddress(0, 0)
    val selectedCell = sheet.rows.getOrNull(selectedAddr.row)?.getOrNull(selectedAddr.col) ?: CellData()
    val matchSet = remember(editorState.searchMatches) {
        editorState.searchMatches.toHashSet()
    }

    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = workbook.fileName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val autoSaveLabel = editorState.lastAutoSaveTime?.let {
                            "${strings.autoSavedAt} ${timeFmt.format(Date(it))}"
                        } ?: "${sheet.rowCount} ${strings.rowsLabel}"
                        Text(
                            text = "$autoSaveLabel • ${editorState.modifiedCellCount} ${strings.modifiedCountLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("editor_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                actions = {
                    IconButton(
                        onClick = onUndo,
                        enabled = editorState.canUndo,
                        modifier = Modifier.testTag("undo_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = strings.undo)
                    }
                    IconButton(
                        onClick = onRedo,
                        enabled = editorState.canRedo,
                        modifier = Modifier.testTag("redo_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = strings.redo)
                    }
                    IconButton(
                        onClick = { showSearchBar = !showSearchBar },
                        modifier = Modifier.testTag("toggle_search_button")
                    ) {
                        Icon(Icons.Default.Search, contentDescription = strings.search)
                    }
                    IconButton(
                        onClick = onExportPreview,
                        modifier = Modifier.testTag("export_preview_button")
                    ) {
                        Icon(Icons.Default.IosShare, contentDescription = strings.exportPreviewTitle)
                    }
                    Box {
                        IconButton(
                            onClick = { showOverflowMenu = true },
                            modifier = Modifier.testTag("editor_more_button")
                        ) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More")
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(if (sheet.frozenHeaderRows > 0) strings.unfreezeHeader else strings.freezeHeader)
                                },
                                leadingIcon = { Icon(Icons.Default.PushPin, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onToggleFreezeHeader()
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(if (sheet.isProtected) strings.unlockSheet else strings.lockSheet)
                                },
                                leadingIcon = {
                                    Icon(
                                        if (sheet.isProtected) Icons.Default.LockOpen else Icons.Default.Lock,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    showPasswordDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(strings.saveVersionBackup) },
                                leadingIcon = { Icon(Icons.Default.Save, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onSaveBackup()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(strings.renameSheet) },
                                leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showRenameSheetDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(strings.deleteSheet) },
                                leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onDeleteSheet()
                                }
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
        ) {
            // Search Bar
            if (showSearchBar) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = editorState.searchQuery,
                        onValueChange = onSearchQueryChange,
                        placeholder = { Text(strings.searchCellsHint) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("editor_search_input")
                    )
                    if (editorState.searchMatches.isNotEmpty()) {
                        Text(
                            text = "${editorState.currentMatchIndex + 1}/${editorState.searchMatches.size}",
                            style = MaterialTheme.typography.labelMedium
                        )
                        IconButton(onClick = {
                            val target = onPrevMatch()
                            if (target != null) {
                                val visiblePos = editorState.visibleRowIndices.indexOf(target.row)
                                if (visiblePos >= 0) {
                                    scope.launch { listState.animateScrollToItem(visiblePos) }
                                }
                            }
                        }) {
                            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous")
                        }
                        IconButton(onClick = {
                            val target = onNextMatch()
                            if (target != null) {
                                val visiblePos = editorState.visibleRowIndices.indexOf(target.row)
                                if (visiblePos >= 0) {
                                    scope.launch { listState.animateScrollToItem(visiblePos) }
                                }
                            }
                        }) {
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next")
                        }
                    }
                    IconButton(onClick = {
                        onSearchQueryChange("")
                        showSearchBar = false
                    }) {
                        Icon(Icons.Default.Close, contentDescription = strings.close)
                    }
                }
            }

            // Active Filter Banner
            editorState.activeFilter?.let { filter ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${strings.activeFilterBadge}: ${CellAddress.colIndexToLetters(filter.colIndex)} ~ \"${filter.query}\" (${editorState.visibleRowIndices.size} ${strings.rowsLabel})",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    TextButton(onClick = { onApplyFilter(filter.colIndex, "") }) {
                        Text(strings.clearFilter)
                    }
                }
            }

            // Protected Sheet Banner
            if (sheet.isProtected) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.tertiaryContainer)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = strings.sheetLockedBanner,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                    TextButton(
                        onClick = { showPasswordDialog = true },
                        modifier = Modifier.testTag("unlock_sheet_banner_button")
                    ) {
                        Text(strings.unlockSheet)
                    }
                }
            }

            // Formula & Cell Action Bar
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !sheet.isProtected) { editingCell = selectedAddr }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = selectedAddr.toA1(),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = selectedCell.validationType.name.take(3),
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                            )
                        }
                        Text(
                            text = selectedCell.rawValue.ifEmpty { strings.formulaBarEmpty },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selectedCell.rawValue.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Compact Action Strip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ToolChip(
                            label = strings.editCell,
                            icon = Icons.Default.Edit,
                            enabled = !sheet.isProtected,
                            onClick = { editingCell = selectedAddr },
                            testTag = "toolbar_edit_cell"
                        )
                        ToolChip(
                            label = strings.formatCell,
                            icon = Icons.Default.FormatColorText,
                            enabled = !sheet.isProtected,
                            onClick = { formattingCell = selectedAddr },
                            testTag = "toolbar_format_cell"
                        )
                        ToolChip(
                            label = strings.copyCell,
                            icon = Icons.Default.ContentCopy,
                            enabled = true,
                            onClick = onCopyCell,
                            testTag = "toolbar_copy_cell"
                        )
                        ToolChip(
                            label = strings.pasteCell,
                            icon = Icons.Default.ContentPaste,
                            enabled = !sheet.isProtected && editorState.copiedCell != null,
                            onClick = onPasteCell,
                            testTag = "toolbar_paste_cell"
                        )
                        ToolChip(
                            label = strings.insertRowBelow,
                            icon = null,
                            enabled = !sheet.isProtected,
                            onClick = onInsertRowBelow,
                            testTag = "toolbar_insert_row"
                        )
                        ToolChip(
                            label = strings.deleteRow,
                            icon = null,
                            enabled = !sheet.isProtected && sheet.rowCount > 1,
                            onClick = onDeleteRow,
                            testTag = "toolbar_delete_row"
                        )
                        ToolChip(
                            label = strings.insertColRight,
                            icon = null,
                            enabled = !sheet.isProtected,
                            onClick = onInsertColRight,
                            testTag = "toolbar_insert_col"
                        )
                        ToolChip(
                            label = strings.deleteCol,
                            icon = null,
                            enabled = !sheet.isProtected && sheet.colCount > 1,
                            onClick = onDeleteCol,
                            testTag = "toolbar_delete_col"
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                }
            }

            // Column Header Row (A, B, C...)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Box(
                    modifier = Modifier
                        .width(ROW_NUM_WIDTH)
                        .height(34.dp)
                        .border(0.5.dp, MaterialTheme.colorScheme.outline),
                    contentAlignment = Alignment.Center
                ) {
                    if (sheet.frozenHeaderRows > 0) {
                        Icon(
                            Icons.Default.PushPin,
                            contentDescription = "Frozen",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                Row(modifier = Modifier.horizontalScroll(horizontalScroll)) {
                    for (c in 0 until sheet.colCount) {
                        val isFiltered = editorState.activeFilter?.colIndex == c
                        Row(
                            modifier = Modifier
                                .width(CELL_WIDTH)
                                .height(34.dp)
                                .border(0.5.dp, MaterialTheme.colorScheme.outline)
                                .clickable { columnMenuIndex = c }
                                .padding(horizontal = 6.dp)
                                .testTag("col_header_${CellAddress.colIndexToLetters(c)}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = CellAddress.colIndexToLetters(c),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (isFiltered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Default.FilterList,
                                contentDescription = "Column Options",
                                tint = if (isFiltered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }

            // Frozen Header Row (Row 1) when enabled
            val freezeRow0 = sheet.frozenHeaderRows > 0 && editorState.visibleRowIndices.firstOrNull() == 0
            if (freezeRow0) {
                SpreadsheetGridRow(
                    rowIndex = 0,
                    sheet = sheet,
                    horizontalScroll = horizontalScroll,
                    selectedAddr = selectedAddr,
                    matchSet = matchSet,
                    isDark = isDark,
                    isFrozen = true,
                    onSelect = onSelectCell,
                    onDoubleTap = { addr ->
                        onSelectCell(addr)
                        if (!sheet.isProtected) editingCell = addr
                    }
                )
                HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.primary)
            }

            // Lazy Rows for 10,000+ rows
            val bodyIndices = if (freezeRow0) {
                editorState.visibleRowIndices.drop(1)
            } else {
                editorState.visibleRowIndices
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("spreadsheet_lazy_grid")
            ) {
                items(
                    items = bodyIndices,
                    key = { it }
                ) { rowIdx ->
                    SpreadsheetGridRow(
                        rowIndex = rowIdx,
                        sheet = sheet,
                        horizontalScroll = horizontalScroll,
                        selectedAddr = selectedAddr,
                        matchSet = matchSet,
                        isDark = isDark,
                        isFrozen = false,
                        onSelect = onSelectCell,
                        onDoubleTap = { addr ->
                            onSelectCell(addr)
                            if (!sheet.isProtected) editingCell = addr
                        }
                    )
                }
            }

            // Bottom Sheet Tab Bar
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    workbook.sheets.forEachIndexed { idx, s ->
                        val active = idx == workbook.activeSheetIndex
                        FilterChip(
                            selected = active,
                            onClick = { onSwitchSheet(idx) },
                            leadingIcon = if (s.isProtected) {
                                {
                                    Icon(
                                        Icons.Default.Lock,
                                        contentDescription = "Protected",
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            } else null,
                            label = { Text(s.name) },
                            modifier = Modifier.testTag("sheet_tab_$idx")
                        )
                    }
                    IconButton(
                        onClick = { showAddSheetDialog = true },
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("add_sheet_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = strings.addSheet)
                    }
                }
            }
        }
    }

    // Dialogs
    editingCell?.let { addr ->
        val cell = sheet.rows.getOrNull(addr.row)?.getOrNull(addr.col) ?: CellData()
        CellEditDialog(
            address = addr,
            cell = cell,
            onDismiss = { editingCell = null },
            onSave = { value, valType ->
                onUpdateCell(addr.row, addr.col, value, valType)
                editingCell = null
            }
        )
    }

    formattingCell?.let { addr ->
        val cell = sheet.rows.getOrNull(addr.row)?.getOrNull(addr.col) ?: CellData()
        CellFormatDialog(
            address = addr,
            initialStyle = cell.style,
            onDismiss = { formattingCell = null },
            onApply = { newStyle ->
                onUpdateCellStyle(addr.row, addr.col, newStyle)
                formattingCell = null
            }
        )
    }

    columnMenuIndex?.let { colIdx ->
        ColumnOptionsDialog(
            colIndex = colIdx,
            currentFilterQuery = if (editorState.activeFilter?.colIndex == colIdx) {
                editorState.activeFilter.query
            } else "",
            isProtected = sheet.isProtected,
            onDismiss = { columnMenuIndex = null },
            onSort = { order ->
                onSortColumn(colIdx, order)
                columnMenuIndex = null
            },
            onFilter = { query ->
                onApplyFilter(colIdx, query)
                columnMenuIndex = null
            }
        )
    }

    if (showPasswordDialog) {
        SheetPasswordDialog(
            isCurrentlyProtected = sheet.isProtected,
            onDismiss = { showPasswordDialog = false },
            onProtect = onProtectSheet,
            onUnlock = onUnlockSheet
        )
    }

    if (showAddSheetDialog) {
        SheetNameDialog(
            title = strings.addSheet,
            initialName = "Sheet${workbook.sheets.size + 1}",
            onDismiss = { showAddSheetDialog = false },
            onConfirm = { name ->
                onAddSheet(name)
                showAddSheetDialog = false
            }
        )
    }

    if (showRenameSheetDialog) {
        SheetNameDialog(
            title = strings.renameSheet,
            initialName = sheet.name,
            onDismiss = { showRenameSheetDialog = false },
            onConfirm = { name ->
                onRenameSheet(name)
                showRenameSheetDialog = false
            }
        )
    }
}

@Composable
private fun ToolChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (enabled) MaterialTheme.colorScheme.secondaryContainer
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (enabled) MaterialTheme.colorScheme.onSecondaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSecondaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SpreadsheetGridRow(
    rowIndex: Int,
    sheet: SheetData,
    horizontalScroll: androidx.compose.foundation.ScrollState,
    selectedAddr: CellAddress,
    matchSet: Set<CellAddress>,
    isDark: Boolean,
    isFrozen: Boolean,
    onSelect: (CellAddress) -> Unit,
    onDoubleTap: (CellAddress) -> Unit
) {
    val rowCells = sheet.rows.getOrNull(rowIndex) ?: return
    val gridBorder = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
    val rowBg = if (isFrozen) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
    else MaterialTheme.colorScheme.surface

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
    ) {
        // Row number cell
        Box(
            modifier = Modifier
                .width(ROW_NUM_WIDTH)
                .height(CELL_HEIGHT)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(0.5.dp, gridBorder),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = (rowIndex + 1).toString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Scrollable data cells
        Row(modifier = Modifier.horizontalScroll(horizontalScroll)) {
            for (c in 0 until sheet.colCount) {
                val addr = CellAddress(rowIndex, c)
                val cell = rowCells.getOrNull(c) ?: CellData()
                val isSelected = selectedAddr == addr
                val isMatch = addr in matchSet

                val customFill = parseHexColor(cell.style.fillColorHex)
                val cellBg = when {
                    isSelected -> if (isDark) CellSelectedTintDark else CellSelectedTintLight
                    customFill != null -> customFill
                    isMatch -> if (isDark) CellMatchTintDark else CellMatchTintLight
                    cell.isModified -> if (isDark) CellModifiedTintDark else CellModifiedTintLight
                    else -> Color.Transparent
                }

                val customTextColor = parseHexColor(cell.style.textColorHex)
                val textColor = when {
                    customTextColor != null && customFill != null -> customTextColor
                    customTextColor != null && !isDark -> customTextColor
                    customTextColor != null && isDark && cell.style.textColorHex != "FF0F172A" -> customTextColor
                    else -> MaterialTheme.colorScheme.onSurface
                }

                val displayText = if (cell.isFormula) {
                    FormulaEngine.evaluateCell(sheet, rowIndex, c).displayValue
                } else {
                    cell.rawValue
                }

                val fontFam = when (cell.style.fontFamily) {
                    CellFontFamily.SANS -> PlusJakartaSansFamily
                    CellFontFamily.SERIF -> FontFamily.Serif
                    CellFontFamily.MONO -> JetBrainsMonoFamily
                }

                val isNumeric = cell.validationType == CellValidationType.NUMBER ||
                    (cell.isFormula && !displayText.startsWith("#"))

                Box(
                    modifier = Modifier
                        .width(CELL_WIDTH)
                        .height(CELL_HEIGHT)
                        .background(cellBg)
                        .border(
                            width = if (isSelected) 2.dp else 0.5.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else gridBorder
                        )
                        .combinedClickable(
                            onClick = { onSelect(addr) },
                            onDoubleClick = { onDoubleTap(addr) }
                        )
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    contentAlignment = if (isNumeric) Alignment.CenterEnd else Alignment.CenterStart
                ) {
                    Text(
                        text = displayText,
                        color = textColor,
                        fontFamily = fontFam,
                        fontSize = cell.style.fontSizeSp.sp,
                        fontWeight = if (cell.style.bold) FontWeight.Bold else FontWeight.Normal,
                        textAlign = if (isNumeric) TextAlign.End else TextAlign.Start,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (cell.isModified) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(AmberAccent)
                        )
                    }
                }
            }
        }
    }
}
