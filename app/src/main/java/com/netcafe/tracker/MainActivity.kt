package com.netcafe.tracker

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.netcafe.tracker.data.CafeRecord
import com.netcafe.tracker.data.NetCafeStorage
import com.netcafe.tracker.data.todayString
import com.netcafe.tracker.ui.theme.NetCafeTrackerTheme
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NetCafeTrackerTheme {
                NetCafeTrackerApp()
            }
        }
    }
}

private enum class AppTab(val label: String) {
    RECORDS("消费记录"),
    STATS("网吧统计")
}

private data class CafeSummary(
    val cafeName: String,
    val totalFee: Double,
    val count: Int,
    val totalHours: Double
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetCafeTrackerApp() {
    val context = LocalContext.current
    val storage = remember { NetCafeStorage(context) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var records by remember { mutableStateOf(storage.loadRecords()) }
    var currentTab by remember { mutableStateOf(AppTab.RECORDS) }
    var selectedCafe by remember { mutableStateOf("ALL") }
    var searchQuery by remember { mutableStateOf("") }
    var showDialog by remember { mutableStateOf(false) }
    var editingRecord by remember { mutableStateOf<CafeRecord?>(null) }

    fun updateRecords(newList: List<CafeRecord>) {
        records = newList
        storage.saveRecords(newList)
    }

    val uniqueCafes = remember(records) { records.map { it.cafeName }.distinct() }
    if (selectedCafe != "ALL" && selectedCafe !in uniqueCafes) {
        selectedCafe = "ALL"
    }

    val filteredRecords = remember(records, selectedCafe, searchQuery) {
        val q = searchQuery.trim().lowercase(Locale.getDefault())
        records.filter { rec ->
            (selectedCafe == "ALL" || rec.cafeName == selectedCafe) &&
                (q.isEmpty() || rec.cafeName.lowercase(Locale.getDefault()).contains(q) ||
                    rec.note.lowercase(Locale.getDefault()).contains(q))
        }.sortedWith(compareByDescending<CafeRecord> { it.date }.thenByDescending { it.id })
    }

    val summarySource = if (currentTab == AppTab.RECORDS) filteredRecords else records
    val totalFee = summarySource.sumOf { it.fee }
    val totalCount = summarySource.size
    val cafeCount = summarySource.map { it.cafeName }.distinct().size
    val avgFee = if (totalCount > 0) totalFee / totalCount else 0.0

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.Computer,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("网费记", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Material Design 3 · 网吧消费统计",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    editingRecord = null
                    showDialog = true
                },
                icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                text = { Text("记一笔") }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = currentTab == AppTab.RECORDS,
                    onClick = { currentTab = AppTab.RECORDS },
                    icon = { Icon(Icons.Outlined.ReceiptLong, contentDescription = null) },
                    label = { Text(AppTab.RECORDS.label) }
                )
                NavigationBarItem(
                    selected = currentTab == AppTab.STATS,
                    onClick = { currentTab = AppTab.STATS },
                    icon = { Icon(Icons.Outlined.BarChart, contentDescription = null) },
                    label = { Text(AppTab.STATS.label) }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
        ) {
            SummaryHeroCard(
                scopeLabel = if (currentTab == AppTab.RECORDS && (selectedCafe != "ALL" || searchQuery.isNotBlank())) {
                    "当前筛选网费合计"
                } else {
                    "累计网费支出"
                },
                totalFee = totalFee,
                totalCount = totalCount,
                cafeCount = cafeCount,
                avgFee = avgFee
            )

            Spacer(modifier = Modifier.height(12.dp))

            if (currentTab == AppTab.RECORDS) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索网吧名字或备注...") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedCafe == "ALL",
                        onClick = { selectedCafe = "ALL" },
                        label = { Text("全部网吧") }
                    )
                    uniqueCafes.forEach { cafe ->
                        FilterChip(
                            selected = selectedCafe == cafe,
                            onClick = { selectedCafe = cafe },
                            label = { Text(cafe) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (filteredRecords.isEmpty()) {
                    EmptyStateCard(
                        title = if (records.isEmpty()) "还没有网费记录" else "没有匹配的记录",
                        subtitle = if (records.isEmpty()) "点击右下角「记一笔」添加你的第一条网吧消费。" else "试试清空搜索关键词或切换到「全部网吧」。"
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 88.dp)
                    ) {
                        items(filteredRecords, key = { it.id }) { rec ->
                            RecordItemCard(
                                record = rec,
                                onEdit = {
                                    editingRecord = rec
                                    showDialog = true
                                },
                                onDelete = {
                                    val updated = records.filterNot { it.id == rec.id }
                                    updateRecords(updated)
                                    scope.launch {
                                        val res = snackbarHostState.showSnackbar(
                                            message = "已删除「${rec.cafeName}」",
                                            actionLabel = "撤销",
                                            duration = SnackbarDuration.Short
                                        )
                                        if (res == SnackbarResult.ActionPerformed) {
                                            updateRecords(listOf(rec) + records)
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            } else {
                val stats = remember(records) {
                    records.groupBy { it.cafeName }
                        .map { (name, list) ->
                            CafeSummary(
                                cafeName = name,
                                totalFee = list.sumOf { it.fee },
                                count = list.size,
                                totalHours = list.sumOf { it.hours }
                            )
                        }
                        .sortedByDescending { it.totalFee }
                }
                val grandTotal = records.sumOf { it.fee }

                if (stats.isEmpty()) {
                    EmptyStateCard(
                        title = "暂无统计数据",
                        subtitle = "记录网吧消费后，这里会自动汇总各网吧的总花费与占比。"
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 88.dp)
                    ) {
                        itemsIndexed(stats, key = { _, item -> item.cafeName }) { idx, item ->
                            CafeStatCard(rank = idx + 1, item = item, grandTotal = grandTotal)
                        }
                    }
                }
            }
        }
    }

    if (showDialog) {
        RecordEditorDialog(
            initial = editingRecord,
            recentCafes = uniqueCafes.take(6),
            onDismiss = { showDialog = false },
            onSave = { saved ->
                val newList = if (editingRecord != null) {
                    records.map { if (it.id == saved.id) saved else it }
                } else {
                    listOf(saved) + records
                }
                updateRecords(newList)
                showDialog = false
            }
        )
    }
}

@Composable
private fun SummaryHeroCard(
    scopeLabel: String,
    totalFee: Double,
    totalCount: Int,
    cafeCount: Int,
    avgFee: Double
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(scopeLabel, style = MaterialTheme.typography.labelMedium)
            Text(
                text = formatYen(totalFee),
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 4.dp, bottom = 14.dp)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricBox("消费次数", "${totalCount} 次", Modifier.weight(1f))
                MetricBox("去过网吧", "${cafeCount} 家", Modifier.weight(1f))
                MetricBox("次均网费", formatYen(avgFee), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MetricBox(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.45f))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun RecordItemCard(
    record: CafeRecord,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    ElevatedCard(
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = record.cafeName.firstOrNull()?.toString() ?: "网",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = record.cafeName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = buildList {
                    add(record.date)
                    if (record.hours > 0) add("${record.hours}小时")
                    if (record.note.isNotBlank()) add(record.note)
                }.joinToString(" · ")
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = formatYen(record.fee),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            IconButton(onClick = onEdit) {
                Icon(Icons.Outlined.Edit, contentDescription = "编辑")
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = "删除",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun CafeStatCard(rank: Int, item: CafeSummary, grandTotal: Double) {
    val ratio = if (grandTotal > 0) (item.totalFee / grandTotal).toFloat().coerceIn(0f, 1f) else 0f
    val avg = if (item.count > 0) item.totalFee / item.count else 0.0
    ElevatedCard(
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.tertiaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = rank.toString(),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = item.cafeName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = formatYen(item.totalFee),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { ratio },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "共去 ${item.count} 次 · 占比 ${String.format(Locale.getDefault(), "%.1f%%", ratio * 100)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "次均 ${formatYen(avg)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun EmptyStateCard(title: String, subtitle: String) {
    OutlinedCard(
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun RecordEditorDialog(
    initial: CafeRecord?,
    recentCafes: List<String>,
    onDismiss: () -> Unit,
    onSave: (CafeRecord) -> Unit
) {
    var cafeName by remember { mutableStateOf(initial?.cafeName ?: "") }
    var feeText by remember { mutableStateOf(initial?.fee?.toString() ?: "") }
    var hoursText by remember { mutableStateOf(if ((initial?.hours ?: 0.0) > 0) initial!!.hours.toString() else "") }
    var dateText by remember { mutableStateOf(initial?.date ?: todayString()) }
    var noteText by remember { mutableStateOf(initial?.note ?: "") }
    var showError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "添加网费记录" else "编辑网费记录") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = cafeName,
                    onValueChange = { cafeName = it; showError = false },
                    label = { Text("网吧名字 *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (recentCafes.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        recentCafes.forEach { name ->
                            AssistChip(
                                onClick = { cafeName = name },
                                label = { Text(name) }
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = feeText,
                        onValueChange = { feeText = it; showError = false },
                        label = { Text("网费 (元) *") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = hoursText,
                        onValueChange = { hoursText = it },
                        label = { Text("时长 (小时)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it },
                    label = { Text("消费日期 (YYYY-MM-DD)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text("备注（如包夜/包间）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (showError) {
                    Text(
                        "请填写网吧名字和有效的网费金额",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val fee = feeText.toDoubleOrNull()
                if (cafeName.isBlank() || fee == null || fee < 0.0) {
                    showError = true
                    return@Button
                }
                onSave(
                    CafeRecord(
                        id = initial?.id ?: System.currentTimeMillis(),
                        cafeName = cafeName.trim(),
                        fee = fee,
                        hours = hoursText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0,
                        date = dateText.ifBlank { todayString() },
                        note = noteText.trim()
                    )
                )
            }) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

private fun formatYen(amount: Double): String =
    String.format(Locale.getDefault(), "¥%.2f", amount)
