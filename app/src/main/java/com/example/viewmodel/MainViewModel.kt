package com.example.viewmodel

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.DraftEntity
import com.example.data.PreferencesRepository
import com.example.data.StorageRepository
import com.example.data.VersionBackupEntity
import com.example.engine.CellValidator
import com.example.engine.FormulaEngine
import com.example.engine.OcrTableParser
import com.example.model.AppLanguage
import com.example.model.CellAddress
import com.example.model.CellData
import com.example.model.CellStyle
import com.example.model.CellValidationType
import com.example.model.ColumnFilter
import com.example.model.CorruptReason
import com.example.model.CorruptXlsxException
import com.example.model.ScannedXlsxFile
import com.example.model.SheetData
import com.example.model.SortOrder
import com.example.model.ThemeMode
import com.example.model.WorkbookDocument
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.coroutines.resume

sealed interface UiMessageEvent {
    data class ToastKey(val key: String) : UiMessageEvent
    data class ExportSaved(val uri: Uri, val fileName: String) : UiMessageEvent
    data class ShareReady(val uri: Uri, val fileName: String, val targetPackage: String?) : UiMessageEvent
}

data class HomeUiState(
    val scannedFiles: List<ScannedXlsxFile> = emptyList(),
    val isScanning: Boolean = false,
    val isLoadingWorkbook: Boolean = false,
    val fileSearchQuery: String = "",
    val corruptError: CorruptReason? = null
)

data class EditorUiState(
    val workbook: WorkbookDocument? = null,
    val selectedCell: CellAddress? = null,
    val searchQuery: String = "",
    val searchMatches: List<CellAddress> = emptyList(),
    val currentMatchIndex: Int = -1,
    val activeFilter: ColumnFilter? = null,
    val visibleRowIndices: List<Int> = emptyList(),
    val copiedCell: CellData? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isDirty: Boolean = false,
    val lastAutoSaveTime: Long? = null,
    val modifiedCellCount: Int = 0,
    val isExporting: Boolean = false
)

data class OcrUiState(
    val isProcessing: Boolean = false,
    val extractedTable: List<List<String>> = emptyList(),
    val noTextFound: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getInstance(application)
    private val storage = StorageRepository(application, db)
    private val prefs = PreferencesRepository(application)

    val themeMode: StateFlow<ThemeMode> = prefs.themeMode.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        ThemeMode.SYSTEM
    )

    val language: StateFlow<AppLanguage> = prefs.language.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        AppLanguage.ID
    )

    val activeDraft: StateFlow<DraftEntity?> = db.draftDao().observeActiveDraft().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        null
    )

    val versionBackups: StateFlow<List<VersionBackupEntity>> =
        db.versionBackupDao().observeAllBackups().stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            emptyList()
        )

    private val _homeState = MutableStateFlow(HomeUiState())
    val homeState: StateFlow<HomeUiState> = _homeState.asStateFlow()

    private val _editorState = MutableStateFlow(EditorUiState())
    val editorState: StateFlow<EditorUiState> = _editorState.asStateFlow()

    private val _ocrState = MutableStateFlow(OcrUiState())
    val ocrState: StateFlow<OcrUiState> = _ocrState.asStateFlow()

    private val _events = MutableSharedFlow<UiMessageEvent>()
    val events = _events.asSharedFlow()

    private val undoStack = ArrayDeque<WorkbookDocument>()
    private val redoStack = ArrayDeque<WorkbookDocument>()
    private val maxHistory = 25
    private var lastTreeUri: Uri? = null

    init {
        refreshScannedFiles()
        startAutoSaveLoop()
    }

    private fun startAutoSaveLoop() {
        viewModelScope.launch {
            while (true) {
                delay(30_000L)
                val state = _editorState.value
                val doc = state.workbook
                if (doc != null && state.isDirty) {
                    storage.saveDraft(doc)
                    _editorState.update {
                        it.copy(
                            isDirty = false,
                            lastAutoSaveTime = System.currentTimeMillis()
                        )
                    }
                }
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { prefs.setThemeMode(mode) }
    }

    fun setLanguage(lang: AppLanguage) {
        viewModelScope.launch { prefs.setLanguage(lang) }
    }

    fun updateFileSearchQuery(query: String) {
        _homeState.update { it.copy(fileSearchQuery = query) }
    }

    fun dismissCorruptError() {
        _homeState.update { it.copy(corruptError = null) }
    }

    fun refreshScannedFiles(treeUri: Uri? = lastTreeUri) {
        if (treeUri != null) lastTreeUri = treeUri
        viewModelScope.launch {
            _homeState.update { it.copy(isScanning = true) }
            val files = storage.scanDeviceXlsx(lastTreeUri)
            _homeState.update { it.copy(scannedFiles = files, isScanning = false) }
        }
    }

    fun openXlsxUri(uri: Uri, onOpened: () -> Unit) {
        viewModelScope.launch {
            _homeState.update { it.copy(isLoadingWorkbook = true, corruptError = null) }
            val result = storage.openXlsxFromUri(uri)
            result.fold(
                onSuccess = { doc ->
                    loadWorkbookIntoEditor(doc)
                    _homeState.update { it.copy(isLoadingWorkbook = false) }
                    onOpened()
                },
                onFailure = { err ->
                    val reason = (err as? CorruptXlsxException)?.reason ?: CorruptReason.IO_ERROR
                    _homeState.update {
                        it.copy(isLoadingWorkbook = false, corruptError = reason)
                    }
                }
            )
        }
    }

    fun openBlankWorkbook(onOpened: () -> Unit) {
        val doc = storage.createBlankWorkbook()
        loadWorkbookIntoEditor(doc)
        onOpened()
    }

    fun open12kBenchmarkWorkbook(onOpened: () -> Unit) {
        viewModelScope.launch {
            _homeState.update { it.copy(isLoadingWorkbook = true) }
            val doc = storage.create12kBenchmarkWorkbook()
            loadWorkbookIntoEditor(doc)
            _homeState.update { it.copy(isLoadingWorkbook = false) }
            _events.emit(UiMessageEvent.ToastKey("generating12kToast"))
            onOpened()
        }
    }

    fun restoreDraft(onRestored: () -> Unit) {
        viewModelScope.launch {
            _homeState.update { it.copy(isLoadingWorkbook = true) }
            val draft = storage.loadDraft()
            _homeState.update { it.copy(isLoadingWorkbook = false) }
            if (draft != null) {
                loadWorkbookIntoEditor(draft)
                onRestored()
            }
        }
    }

    fun discardDraft() {
        viewModelScope.launch { storage.clearDraft() }
    }

    private fun loadWorkbookIntoEditor(doc: WorkbookDocument) {
        undoStack.clear()
        redoStack.clear()
        val sheet = doc.activeSheet
        _editorState.value = EditorUiState(
            workbook = doc,
            selectedCell = CellAddress(0, 0),
            visibleRowIndices = sheet.rows.indices.toList(),
            canUndo = false,
            canRedo = false,
            isDirty = false,
            modifiedCellCount = countModifiedCells(doc)
        )
    }

    private fun countModifiedCells(doc: WorkbookDocument): Int {
        return doc.sheets.sumOf { sheet ->
            sheet.rows.sumOf { row -> row.count { it.isModified } }
        }
    }

    private fun pushWorkbookMutation(newDoc: WorkbookDocument, clearFilter: Boolean = false) {
        val prev = _editorState.value.workbook
        if (prev != null) {
            undoStack.addLast(prev)
            if (undoStack.size > maxHistory) undoStack.removeFirst()
            redoStack.clear()
        }
        val currentFilter = if (clearFilter) null else _editorState.value.activeFilter
        val sheet = newDoc.activeSheet
        val visible = computeVisibleRows(sheet, currentFilter)
        val matches = recomputeSearchMatches(sheet, _editorState.value.searchQuery)
        _editorState.update {
            it.copy(
                workbook = newDoc.copy(lastModified = System.currentTimeMillis()),
                activeFilter = currentFilter,
                visibleRowIndices = visible,
                searchMatches = matches,
                canUndo = undoStack.isNotEmpty(),
                canRedo = false,
                isDirty = true,
                modifiedCellCount = countModifiedCells(newDoc)
            )
        }
    }

    fun undo() {
        val current = _editorState.value.workbook ?: return
        if (undoStack.isEmpty()) return
        val prev = undoStack.removeLast()
        redoStack.addLast(current)
        val sheet = prev.activeSheet
        _editorState.update {
            it.copy(
                workbook = prev,
                visibleRowIndices = computeVisibleRows(sheet, it.activeFilter),
                searchMatches = recomputeSearchMatches(sheet, it.searchQuery),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                isDirty = true,
                modifiedCellCount = countModifiedCells(prev)
            )
        }
    }

    fun redo() {
        val current = _editorState.value.workbook ?: return
        if (redoStack.isEmpty()) return
        val next = redoStack.removeLast()
        undoStack.addLast(current)
        val sheet = next.activeSheet
        _editorState.update {
            it.copy(
                workbook = next,
                visibleRowIndices = computeVisibleRows(sheet, it.activeFilter),
                searchMatches = recomputeSearchMatches(sheet, it.searchQuery),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                isDirty = true,
                modifiedCellCount = countModifiedCells(next)
            )
        }
    }

    fun selectCell(address: CellAddress) {
        _editorState.update { it.copy(selectedCell = address) }
    }

    fun switchSheet(index: Int) {
        val doc = _editorState.value.workbook ?: return
        if (index !in doc.sheets.indices || index == doc.activeSheetIndex) return
        val updated = doc.copy(activeSheetIndex = index)
        val sheet = updated.activeSheet
        _editorState.update {
            it.copy(
                workbook = updated,
                selectedCell = CellAddress(0, 0),
                activeFilter = null,
                visibleRowIndices = sheet.rows.indices.toList(),
                searchMatches = recomputeSearchMatches(sheet, it.searchQuery),
                currentMatchIndex = -1
            )
        }
    }

    fun addSheet(name: String) {
        val doc = _editorState.value.workbook ?: return
        val cleanName = name.trim().ifEmpty { "Sheet${doc.sheets.size + 1}" }
        val newSheet = SheetData(
            name = cleanName,
            rows = List(20) { List(5) { CellData() } },
            colCount = 5
        )
        val updated = doc.copy(
            sheets = doc.sheets + newSheet,
            activeSheetIndex = doc.sheets.size
        )
        pushWorkbookMutation(updated, clearFilter = true)
    }

    fun renameActiveSheet(newName: String) {
        val doc = _editorState.value.workbook ?: return
        val clean = newName.trim()
        if (clean.isEmpty()) return
        val updatedSheets = doc.sheets.mapIndexed { idx, s ->
            if (idx == doc.activeSheetIndex) s.copy(name = clean) else s
        }
        pushWorkbookMutation(doc.copy(sheets = updatedSheets))
    }

    fun deleteActiveSheet() {
        val doc = _editorState.value.workbook ?: return
        if (doc.sheets.size <= 1) {
            viewModelScope.launch { _events.emit(UiMessageEvent.ToastKey("cannotDeleteLastSheet")) }
            return
        }
        val idx = doc.activeSheetIndex
        val updatedSheets = doc.sheets.filterIndexed { i, _ -> i != idx }
        val nextIdx = idx.coerceAtMost(updatedSheets.lastIndex)
        pushWorkbookMutation(doc.copy(sheets = updatedSheets, activeSheetIndex = nextIdx), clearFilter = true)
    }

    fun updateCell(
        row: Int,
        col: Int,
        newValue: String,
        validationType: CellValidationType
    ) {
        val doc = _editorState.value.workbook ?: return
        val sheet = doc.activeSheet
        if (sheet.isProtected) return

        val isFormula = newValue.trim().startsWith("=")
        val updatedRows = sheet.rows.mapIndexed { rIdx, rowList ->
            if (rIdx != row) rowList
            else rowList.mapIndexed { cIdx, cell ->
                if (cIdx != col) cell
                else cell.copy(
                    rawValue = newValue,
                    formula = if (isFormula) newValue.trim() else null,
                    validationType = validationType,
                    isModified = true
                )
            }
        }
        val updatedSheet = sheet.copy(rows = updatedRows)
        val updatedSheets = doc.sheets.mapIndexed { idx, s ->
            if (idx == doc.activeSheetIndex) updatedSheet else s
        }
        pushWorkbookMutation(doc.copy(sheets = updatedSheets))
    }

    fun updateCellStyle(row: Int, col: Int, newStyle: CellStyle) {
        val doc = _editorState.value.workbook ?: return
        val sheet = doc.activeSheet
        if (sheet.isProtected) return

        val updatedRows = sheet.rows.mapIndexed { rIdx, rowList ->
            if (rIdx != row) rowList
            else rowList.mapIndexed { cIdx, cell ->
                if (cIdx != col) cell
                else cell.copy(style = newStyle, isModified = true)
            }
        }
        val updatedSheet = sheet.copy(rows = updatedRows)
        val updatedSheets = doc.sheets.mapIndexed { idx, s ->
            if (idx == doc.activeSheetIndex) updatedSheet else s
        }
        pushWorkbookMutation(doc.copy(sheets = updatedSheets))
    }

    fun copySelectedCell() {
        val doc = _editorState.value.workbook ?: return
        val sel = _editorState.value.selectedCell ?: return
        val cell = doc.activeSheet.rows.getOrNull(sel.row)?.getOrNull(sel.col) ?: return
        _editorState.update { it.copy(copiedCell = cell) }

        val clipboard = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val display = FormulaEngine.displayTextForCell(doc.activeSheet, sel.row, sel.col, cell)
        clipboard.setPrimaryClip(ClipData.newPlainText("SheetForge Cell", display))
        viewModelScope.launch { _events.emit(UiMessageEvent.ToastKey("copiedToast")) }
    }

    fun pasteToSelectedCell() {
        val doc = _editorState.value.workbook ?: return
        val sheet = doc.activeSheet
        if (sheet.isProtected) return
        val sel = _editorState.value.selectedCell ?: return
        val copied = _editorState.value.copiedCell ?: return

        val updatedRows = sheet.rows.mapIndexed { rIdx, rowList ->
            if (rIdx != sel.row) rowList
            else rowList.mapIndexed { cIdx, _ ->
                if (cIdx != sel.col) rowList[cIdx]
                else copied.copy(isModified = true)
            }
        }
        val updatedSheet = sheet.copy(rows = updatedRows)
        val updatedSheets = doc.sheets.mapIndexed { idx, s ->
            if (idx == doc.activeSheetIndex) updatedSheet else s
        }
        pushWorkbookMutation(doc.copy(sheets = updatedSheets))
        viewModelScope.launch { _events.emit(UiMessageEvent.ToastKey("pastedToast")) }
    }

    fun toggleFreezeHeader() {
        val doc = _editorState.value.workbook ?: return
        val sheet = doc.activeSheet
        val newFrozen = if (sheet.frozenHeaderRows > 0) 0 else 1
        val updatedSheets = doc.sheets.mapIndexed { idx, s ->
            if (idx == doc.activeSheetIndex) s.copy(frozenHeaderRows = newFrozen) else s
        }
        pushWorkbookMutation(doc.copy(sheets = updatedSheets))
    }

    fun insertRowBelow() {
        val doc = _editorState.value.workbook ?: return
        val sheet = doc.activeSheet
        if (sheet.isProtected) return
        val targetIdx = ((_editorState.value.selectedCell?.row ?: sheet.rows.lastIndex) + 1)
            .coerceIn(0, sheet.rows.size)
        val newRow = List(sheet.colCount) { CellData(isModified = true) }

        val updatedRows = ArrayList<List<CellData>>(sheet.rows.size + 1)
        sheet.rows.forEachIndexed { idx, row ->
            if (idx == targetIdx) updatedRows.add(newRow)
            updatedRows.add(
                row.map { cell ->
                    val f = cell.effectiveFormula
                    if (f != null) {
                        val shifted = FormulaEngine.shiftFormulaReferences(f, 1, targetIdx, 0, Int.MAX_VALUE)
                        cell.copy(rawValue = shifted, formula = shifted)
                    } else cell
                }
            )
        }
        if (targetIdx == sheet.rows.size) updatedRows.add(newRow)

        val updatedSheets = doc.sheets.mapIndexed { idx, s ->
            if (idx == doc.activeSheetIndex) s.copy(rows = updatedRows) else s
        }
        pushWorkbookMutation(doc.copy(sheets = updatedSheets))
    }

    fun deleteSelectedRow() {
        val doc = _editorState.value.workbook ?: return
        val sheet = doc.activeSheet
        if (sheet.isProtected || sheet.rows.size <= 1) return
        val targetIdx = (_editorState.value.selectedCell?.row ?: return).coerceIn(sheet.rows.indices)
        val updatedRows = sheet.rows.filterIndexed { idx, _ -> idx != targetIdx }.map { row ->
            row.map { cell ->
                val f = cell.effectiveFormula
                if (f != null) {
                    val shifted = FormulaEngine.shiftFormulaReferences(f, -1, targetIdx + 1, 0, Int.MAX_VALUE)
                    cell.copy(rawValue = shifted, formula = shifted)
                } else cell
            }
        }
        val updatedSheets = doc.sheets.mapIndexed { idx, s ->
            if (idx == doc.activeSheetIndex) s.copy(rows = updatedRows) else s
        }
        val nextSelRow = targetIdx.coerceAtMost(updatedRows.lastIndex)
        _editorState.update {
            it.copy(selectedCell = it.selectedCell?.copy(row = nextSelRow))
        }
        pushWorkbookMutation(doc.copy(sheets = updatedSheets))
    }

    fun insertColRight() {
        val doc = _editorState.value.workbook ?: return
        val sheet = doc.activeSheet
        if (sheet.isProtected) return
        val targetCol = ((_editorState.value.selectedCell?.col ?: (sheet.colCount - 1)) + 1)
            .coerceIn(0, sheet.colCount)
        val updatedRows = sheet.rows.map { row ->
            val mutable = row.toMutableList()
            while (mutable.size < sheet.colCount) mutable.add(CellData())
            val shiftedRow = mutable.map { cell ->
                val f = cell.effectiveFormula
                if (f != null) {
                    val shifted = FormulaEngine.shiftFormulaReferences(f, 0, Int.MAX_VALUE, 1, targetCol)
                    cell.copy(rawValue = shifted, formula = shifted)
                } else cell
            }.toMutableList()
            shiftedRow.add(targetCol, CellData(isModified = true))
            shiftedRow
        }
        val updatedSheets = doc.sheets.mapIndexed { idx, s ->
            if (idx == doc.activeSheetIndex) s.copy(rows = updatedRows, colCount = sheet.colCount + 1) else s
        }
        pushWorkbookMutation(doc.copy(sheets = updatedSheets))
    }

    fun deleteSelectedCol() {
        val doc = _editorState.value.workbook ?: return
        val sheet = doc.activeSheet
        if (sheet.isProtected || sheet.colCount <= 1) return
        val targetCol = (_editorState.value.selectedCell?.col ?: return).coerceIn(0, sheet.colCount - 1)
        val updatedRows = sheet.rows.map { row ->
            row.filterIndexed { cIdx, _ -> cIdx != targetCol }.map { cell ->
                val f = cell.effectiveFormula
                if (f != null) {
                    val shifted = FormulaEngine.shiftFormulaReferences(f, 0, Int.MAX_VALUE, -1, targetCol + 1)
                    cell.copy(rawValue = shifted, formula = shifted)
                } else cell
            }
        }
        val newColCount = sheet.colCount - 1
        val updatedSheets = doc.sheets.mapIndexed { idx, s ->
            if (idx == doc.activeSheetIndex) s.copy(rows = updatedRows, colCount = newColCount) else s
        }
        val nextSelCol = targetCol.coerceAtMost(newColCount - 1)
        _editorState.update {
            it.copy(selectedCell = it.selectedCell?.copy(col = nextSelCol))
        }
        pushWorkbookMutation(doc.copy(sheets = updatedSheets), clearFilter = true)
    }

    // --- Search, Sort, Filter ---

    fun updateSearchQuery(query: String) {
        val sheet = _editorState.value.workbook?.activeSheet
        if (sheet == null || query.isBlank()) {
            _editorState.update {
                it.copy(searchQuery = query, searchMatches = emptyList(), currentMatchIndex = -1)
            }
            return
        }
        viewModelScope.launch {
            val matches = withContext(Dispatchers.Default) {
                recomputeSearchMatches(sheet, query)
            }
            _editorState.update {
                it.copy(
                    searchQuery = query,
                    searchMatches = matches,
                    currentMatchIndex = if (matches.isNotEmpty()) 0 else -1,
                    selectedCell = matches.firstOrNull() ?: it.selectedCell
                )
            }
        }
    }

    fun nextSearchMatch(): CellAddress? {
        val matches = _editorState.value.searchMatches
        if (matches.isEmpty()) return null
        val nextIdx = (_editorState.value.currentMatchIndex + 1) % matches.size
        val addr = matches[nextIdx]
        _editorState.update { it.copy(currentMatchIndex = nextIdx, selectedCell = addr) }
        return addr
    }

    fun prevSearchMatch(): CellAddress? {
        val matches = _editorState.value.searchMatches
        if (matches.isEmpty()) return null
        val prevIdx = if (_editorState.value.currentMatchIndex <= 0) matches.lastIndex else _editorState.value.currentMatchIndex - 1
        val addr = matches[prevIdx]
        _editorState.update { it.copy(currentMatchIndex = prevIdx, selectedCell = addr) }
        return addr
    }

    fun sortColumn(colIndex: Int, order: SortOrder) {
        val doc = _editorState.value.workbook ?: return
        val sheet = doc.activeSheet
        if (sheet.isProtected || order == SortOrder.NONE || sheet.rows.size <= 1) return

        viewModelScope.launch {
            val sortedRows = withContext(Dispatchers.Default) {
                val keepHeader = sheet.frozenHeaderRows > 0 ||
                    sheet.rows.firstOrNull()?.any { it.style.bold } == true
                val headerRows = if (keepHeader) listOf(sheet.rows.first()) else emptyList()
                val bodyRows = if (keepHeader) sheet.rows.drop(1) else sheet.rows

                val comparator = Comparator<List<CellData>> { r1, r2 ->
                    val s1 = r1.getOrNull(colIndex)?.rawValue ?: ""
                    val s2 = r2.getOrNull(colIndex)?.rawValue ?: ""
                    val n1 = s1.trim().replace(",", ".").toDoubleOrNull()
                    val n2 = s2.trim().replace(",", ".").toDoubleOrNull()
                    val cmp = if (n1 != null && n2 != null) {
                        n1.compareTo(n2)
                    } else {
                        s1.compareTo(s2, ignoreCase = true)
                    }
                    if (order == SortOrder.ASCENDING) cmp else -cmp
                }
                headerRows + bodyRows.sortedWith(comparator)
            }
            val updatedSheets = doc.sheets.mapIndexed { idx, s ->
                if (idx == doc.activeSheetIndex) s.copy(rows = sortedRows) else s
            }
            pushWorkbookMutation(doc.copy(sheets = updatedSheets))
        }
    }

    fun applyColumnFilter(colIndex: Int, query: String) {
        val sheet = _editorState.value.workbook?.activeSheet ?: return
        val filter = if (query.isBlank()) null else ColumnFilter(colIndex, query.trim())
        viewModelScope.launch {
            val visible = withContext(Dispatchers.Default) {
                computeVisibleRows(sheet, filter)
            }
            _editorState.update {
                it.copy(activeFilter = filter, visibleRowIndices = visible)
            }
        }
    }

    private fun computeVisibleRows(sheet: SheetData, filter: ColumnFilter?): List<Int> {
        if (filter == null || filter.query.isBlank()) {
            return sheet.rows.indices.toList()
        }
        val q = filter.query.lowercase()
        val keepHeader = sheet.frozenHeaderRows > 0
        val out = ArrayList<Int>()
        sheet.rows.forEachIndexed { rIdx, row ->
            if (keepHeader && rIdx == 0) {
                out.add(0)
            } else {
                val cell = row.getOrNull(filter.colIndex)
                val txt = if (cell != null) {
                    if (cell.isFormula) FormulaEngine.evaluateCell(sheet, rIdx, filter.colIndex).displayValue
                    else cell.rawValue
                } else ""
                if (txt.lowercase().contains(q)) {
                    out.add(rIdx)
                }
            }
        }
        return out
    }

    private fun recomputeSearchMatches(sheet: SheetData, query: String): List<CellAddress> {
        if (query.isBlank()) return emptyList()
        val q = query.lowercase()
        val matches = mutableListOf<CellAddress>()
        sheet.rows.forEachIndexed { rIdx, row ->
            row.forEachIndexed { cIdx, cell ->
                if (cell.rawValue.lowercase().contains(q)) {
                    matches.add(CellAddress(rIdx, cIdx))
                }
            }
        }
        return matches
    }

    // --- Sheet Password Protection ---

    fun protectActiveSheet(password: String) {
        val doc = _editorState.value.workbook ?: return
        if (password.isBlank()) return
        val sha = CellValidator.sha256(password)
        val excelHash = CellValidator.computeExcelProtectionHash(password)
        val updatedSheets = doc.sheets.mapIndexed { idx, s ->
            if (idx == doc.activeSheetIndex) {
                s.copy(isProtected = true, passwordHash = sha, excelProtectionHash = excelHash)
            } else s
        }
        pushWorkbookMutation(doc.copy(sheets = updatedSheets))
        viewModelScope.launch { _events.emit(UiMessageEvent.ToastKey("passwordSetSuccess")) }
    }

    fun unlockActiveSheet(password: String): Boolean {
        val doc = _editorState.value.workbook ?: return false
        val sheet = doc.activeSheet
        val matchesSha = sheet.passwordHash != null &&
            CellValidator.sha256(password) == sheet.passwordHash
        val matchesExcel = sheet.excelProtectionHash != null &&
            CellValidator.computeExcelProtectionHash(password) == sheet.excelProtectionHash
        val noPwd = sheet.passwordHash == null && sheet.excelProtectionHash == null

        if (matchesSha || matchesExcel || noPwd) {
            val updatedSheets = doc.sheets.mapIndexed { idx, s ->
                if (idx == doc.activeSheetIndex) {
                    s.copy(isProtected = false, passwordHash = null, excelProtectionHash = null)
                } else s
            }
            pushWorkbookMutation(doc.copy(sheets = updatedSheets))
            viewModelScope.launch { _events.emit(UiMessageEvent.ToastKey("passwordRemoved")) }
            return true
        }
        return false
    }

    // --- Version Backups ---

    fun saveManualVersionBackup(labelPrefix: String = "Snapshot") {
        val doc = _editorState.value.workbook ?: return
        viewModelScope.launch {
            storage.createVersionBackup(doc, "$labelPrefix • ${doc.activeSheet.name}")
            _events.emit(UiMessageEvent.ToastKey("backupSavedToast"))
        }
    }

    fun restoreVersionBackup(backupId: String, onRestored: () -> Unit) {
        viewModelScope.launch {
            val doc = storage.restoreVersionBackup(backupId)
            if (doc != null) {
                loadWorkbookIntoEditor(doc)
                _events.emit(UiMessageEvent.ToastKey("backupRestoredToast"))
                onRestored()
            }
        }
    }

    fun deleteVersionBackup(backupId: String) {
        viewModelScope.launch { storage.deleteVersionBackup(backupId) }
    }

    // --- Export & Share ---

    fun renameWorkbookForExport(newName: String) {
        val doc = _editorState.value.workbook ?: return
        _editorState.update {
            it.copy(workbook = doc.copy(fileName = newName))
        }
    }

    fun exportToDownloads(desiredName: String) {
        val doc = _editorState.value.workbook ?: return
        viewModelScope.launch {
            _editorState.update { it.copy(isExporting = true) }
            val cleanName = storage.ensureXlsxExtension(desiredName)
            val updatedDoc = doc.copy(fileName = cleanName)
            storage.createVersionBackup(updatedDoc, "Pre-Export")
            val result = storage.exportToDownloads(updatedDoc, cleanName)
            _editorState.update { it.copy(isExporting = false, workbook = updatedDoc) }
            result.onSuccess { uri ->
                storage.clearDraft()
                refreshScannedFiles()
                _events.emit(UiMessageEvent.ExportSaved(uri, cleanName))
            }
        }
    }

    fun shareExport(desiredName: String, targetPackage: String?) {
        val doc = _editorState.value.workbook ?: return
        viewModelScope.launch {
            _editorState.update { it.copy(isExporting = true) }
            val cleanName = storage.ensureXlsxExtension(desiredName)
            val updatedDoc = doc.copy(fileName = cleanName)
            val result = storage.prepareShareFileUri(updatedDoc, cleanName)
            _editorState.update { it.copy(isExporting = false, workbook = updatedDoc) }
            result.onSuccess { uri ->
                _events.emit(UiMessageEvent.ShareReady(uri, cleanName, targetPackage))
            }
        }
    }

    // --- OCR Document to Table ---

    fun processBitmapForOcr(bitmap: Bitmap) {
        viewModelScope.launch {
            _ocrState.update { it.copy(isProcessing = true, noTextFound = false) }
            val table = withContext(Dispatchers.Default) {
                runMlKitOcr(bitmap)
            }
            _ocrState.update {
                OcrUiState(
                    isProcessing = false,
                    extractedTable = table,
                    noTextFound = table.isEmpty()
                )
            }
        }
    }

    fun clearOcrState() {
        _ocrState.value = OcrUiState()
    }

    fun importOcrTableIntoEditor(onImported: () -> Unit) {
        val table = _ocrState.value.extractedTable
        if (table.isEmpty()) return
        val doc = storage.createWorkbookFromOcrTable(table)
        loadWorkbookIntoEditor(doc)
        clearOcrState()
        onImported()
    }

    private suspend fun runMlKitOcr(bitmap: Bitmap): List<List<String>> =
        suspendCancellableCoroutine { cont ->
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(inputImage)
                .addOnSuccessListener { visionText ->
                    val table = OcrTableParser.parseToTable(visionText)
                    if (cont.isActive) cont.resume(table)
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(emptyList())
                }
        }
}
