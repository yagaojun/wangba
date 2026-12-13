package com.netcafe.tracker

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PhotoLibrary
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
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.netcafe.tracker.ui.theme.NetCafeTrackerTheme
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

data class HourlyRateTier(
    val label: String,
    val rate: Double
)

data class CafeAccount(
    val id: Long = System.currentTimeMillis(),
    val name: String,
    val balance: Double,
    val hourlyRates: List<HourlyRateTier> = emptyList(),
    val note: String = "",
    val updatedAt: String = nowString()
)

data class BalanceLog(
    val id: Long = System.currentTimeMillis(),
    val cafeId: Long,
    val cafeName: String,
    val type: String, // "topup", "spend", "init"
    val amount: Double,
    val balanceAfter: Double,
    val time: String = nowString(),
    val note: String = ""
)

private data class OcrSettleResult(
    val cafe: CafeAccount,
    val detectedBalance: Double?,
    val detectedSpend: Double?,
    val detectedDuration: String,
    val rawText: String
)

private fun nowString(): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())

private fun createTempPhotoUri(context: Context): Uri {
    val file = File(context.cacheDir, "netcafe_settle_${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}

private fun reconstructVisualRows(visionText: Text): List<String> {
    val allLines = visionText.textBlocks.flatMap { it.lines }
    if (allLines.isEmpty()) return emptyList()

    val sorted = allLines.sortedBy { it.boundingBox?.centerY() ?: 0 }
    val rows = mutableListOf<MutableList<Text.Line>>()

    for (line in sorted) {
        val box = line.boundingBox
        if (box == null) {
            rows.add(mutableListOf(line))
            continue
        }
        val cy = box.centerY()
        val h = max(box.height(), 20)
        val matchedRow = rows.lastOrNull()?.let { lastRow ->
            val lastBox = lastRow.first().boundingBox
            if (lastBox != null && abs(cy - lastBox.centerY()) <= max(h, lastBox.height()) * 0.65f) {
                lastRow
            } else null
        }
        if (matchedRow != null) {
            matchedRow.add(line)
        } else {
            rows.add(mutableListOf(line))
        }
    }

    return rows.map { row ->
        row.sortedBy { it.boundingBox?.left ?: 0 }
            .joinToString(" ") { it.text.trim() }
            .trim()
    }.filter { it.isNotEmpty() }
}

private fun parseCheckoutOcr(visionText: Text, cafe: CafeAccount): OcrSettleResult {
    val visualRows = reconstructVisualRows(visionText)
    val joinedRows = visualRows.joinToString("\n")

    var balance: Double? = null
    var spend: Double? = null
    var duration = ""
    var startTimeStr = ""
    var endTimeStr = ""

    val balanceRegex = Regex("""(?:卡上余额|当前余额|剩余金额|账户余额|卡内余额|本金余额|余额|还剩)\s*[:：]?\s*[¥￥]?\s*(\d+(?:\.\d+)?)""")
    val spendRegex = Regex("""(?:本次消费|消费金额|本次扣费|上机消费|实付金额|实付|消费)\s*[:：]?\s*[¥￥]?\s*(\d+(?:\.\d+)?)""")
    val durationRegex = Regex("""(?:上机时长|消费时长|使用时长|时长)\s*[:：]?\s*([0-9]+\s*小时\s*[0-9]+\s*分[钟]?|[0-9]+\s*小时|[0-9]+\s*分[钟]?)""")
    val startRegex = Regex("""上机时间\s*[:：]?\s*(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}(?::\d{2})?)""")
    val endRegex = Regex("""下机时间\s*[:：]?\s*(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}(?::\d{2})?)""")

    // Scan rows top-to-bottom; keeping the LAST match ensures newest bottom notification wins
    for (row in visualRows) {
        balanceRegex.find(row)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { balance = it }
        spendRegex.find(row)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { spend = it }
        durationRegex.find(row)?.groupValues?.getOrNull(1)?.replace(" ", "")?.let { duration = it }
        startRegex.find(row)?.groupValues?.getOrNull(1)?.let { startTimeStr = it }
        endRegex.find(row)?.groupValues?.getOrNull(1)?.let { endTimeStr = it }
    }

    if (duration.isBlank() && startTimeStr.isNotBlank() && endTimeStr.isNotBlank()) {
        runCatching {
            val fmt = SimpleDateFormat(
                if (startTimeStr.length > 16) "yyyy-MM-dd HH:mm:ss" else "yyyy-MM-dd HH:mm",
                Locale.getDefault()
            )
            val t1 = fmt.parse(startTimeStr)?.time
            val t2 = fmt.parse(endTimeStr)?.time
            if (t1 != null && t2 != null && t2 > t1) {
                val totalMin = ((t2 - t1) / 60000L).toInt()
                val h = totalMin / 60
                val m = totalMin % 60
                duration = when {
                    h > 0 && m > 0 -> "${h}小时${m}分钟"
                    h > 0 -> "${h}小时"
                    else -> "${m}分钟"
                }
            }
        }
    }

    return OcrSettleResult(
        cafe = cafe,
        detectedBalance = balance,
        detectedSpend = spend,
        detectedDuration = duration,
        rawText = joinedRows
    )
}

private class BalanceStorage(context: Context) {
    private val prefs = context.getSharedPreferences("netcafe_balance_prefs_v2", Context.MODE_PRIVATE)

    fun loadCafes(): List<CafeAccount> {
        val raw = prefs.getString("cafes_json", "[]") ?: "[]"
        val result = mutableListOf<CafeAccount>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val rates = mutableListOf<HourlyRateTier>()
                val ratesArr = obj.optJSONArray("hourlyRates")
                if (ratesArr != null) {
                    for (j in 0 until ratesArr.length()) {
                        val rObj = ratesArr.getJSONObject(j)
                        val rVal = rObj.optDouble("rate", 0.0)
                        if (rVal > 0.0) {
                            rates.add(
                                HourlyRateTier(
                                    label = rObj.optString("label", "普通区").ifBlank { "普通区" },
                                    rate = rVal
                                )
                            )
                        }
                    }
                } else {
                    val legacyMin = obj.optDouble("minHourlyRate", 0.0)
                    if (legacyMin > 0.0) {
                        rates.add(HourlyRateTier(label = "最低", rate = legacyMin))
                    }
                }

                result.add(
                    CafeAccount(
                        id = obj.optLong("id", System.currentTimeMillis() + i),
                        name = obj.optString("name", ""),
                        balance = obj.optDouble("balance", 0.0),
                        hourlyRates = rates,
                        note = obj.optString("note", ""),
                        updatedAt = obj.optString("updatedAt", nowString())
                    )
                )
            }
        }
        return result
    }

    fun saveCafes(cafes: List<CafeAccount>) {
        val arr = JSONArray()
        cafes.forEach { c ->
            val ratesArr = JSONArray()
            c.hourlyRates.forEach { tier ->
                ratesArr.put(
                    JSONObject().apply {
                        put("label", tier.label)
                        put("rate", tier.rate)
                    }
                )
            }
            arr.put(
                JSONObject().apply {
                    put("id", c.id)
                    put("name", c.name)
                    put("balance", c.balance)
                    put("hourlyRates", ratesArr)
                    put("minHourlyRate", c.hourlyRates.minOfOrNull { it.rate } ?: 0.0)
                    put("note", c.note)
                    put("updatedAt", c.updatedAt)
                }
            )
        }
        prefs.edit().putString("cafes_json", arr.toString()).apply()
    }

    fun loadLogs(): List<BalanceLog> {
        val raw = prefs.getString("logs_json", "[]") ?: "[]"
        val result = mutableListOf<BalanceLog>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                result.add(
                    BalanceLog(
                        id = obj.optLong("id", System.currentTimeMillis() + i),
                        cafeId = obj.optLong("cafeId", 0L),
                        cafeName = obj.optString("cafeName", ""),
                        type = obj.optString("type", "init"),
                        amount = obj.optDouble("amount", 0.0),
                        balanceAfter = obj.optDouble("balanceAfter", 0.0),
                        time = obj.optString("time", nowString()),
                        note = obj.optString("note", "")
                    )
                )
            }
        }
        return result
    }

    fun saveLogs(logs: List<BalanceLog>) {
        val arr = JSONArray()
        logs.forEach { l ->
            arr.put(
                JSONObject().apply {
                    put("id", l.id)
                    put("cafeId", l.cafeId)
                    put("cafeName", l.cafeName)
                    put("type", l.type)
                    put("amount", l.amount)
                    put("balanceAfter", l.balanceAfter)
                    put("time", l.time)
                    put("note", l.note)
                }
            )
        }
        prefs.edit().putString("logs_json", arr.toString()).apply()
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NetCafeTrackerTheme {
                NetCafeBalanceApp()
            }
        }
    }
}

private enum class AppTab(val label: String) {
    BALANCES("网吧余额"),
    HISTORY("变动明细")
}

private data class AdjustRequest(
    val cafe: CafeAccount,
    val type: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetCafeBalanceApp() {
    val context = LocalContext.current
    val storage = remember { BalanceStorage(context) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val recognizer = remember {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    var cafes by remember { mutableStateOf(storage.loadCafes()) }
    var logs by remember { mutableStateOf(storage.loadLogs()) }
    var currentTab by remember { mutableStateOf(AppTab.BALANCES) }
    var searchQuery by remember { mutableStateOf("") }
    var historyCafeFilter by remember { mutableStateOf<Long?>(null) }

    var showCafeDialog by remember { mutableStateOf(false) }
    var editingCafe by remember { mutableStateOf<CafeAccount?>(null) }
    var adjustRequest by remember { mutableStateOf<AdjustRequest?>(null) }

    var settleTargetCafe by remember { mutableStateOf<CafeAccount?>(null) }
    var showPhotoSourceDialog by remember { mutableStateOf<CafeAccount?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var isScanning by remember { mutableStateOf(false) }
    var ocrResult by remember { mutableStateOf<OcrSettleResult?>(null) }

    fun persist(newCafes: List<CafeAccount>, newLogs: List<BalanceLog>) {
        cafes = newCafes
        logs = newLogs
        storage.saveCafes(newCafes)
        storage.saveLogs(newLogs)
    }

    fun runOcrOnUri(uri: Uri, targetCafe: CafeAccount) {
        isScanning = true
        runCatching {
            val image = InputImage.fromFilePath(context, uri)
            recognizer.process(image)
                .addOnSuccessListener { visionText ->
                    isScanning = false
                    ocrResult = parseCheckoutOcr(visionText, targetCafe)
                }
                .addOnFailureListener { e ->
                    isScanning = false
                    scope.launch {
                        snackbarHostState.showSnackbar("识别失败：${e.localizedMessage ?: "请重拍清晰画面"}")
                    }
                }
        }.onFailure {
            isScanning = false
            scope.launch {
                snackbarHostState.showSnackbar("无法读取图片，请重试")
            }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        val target = settleTargetCafe
        if (success && uri != null && target != null) {
            runOcrOnUri(uri, target)
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        val target = settleTargetCafe
        if (uri != null && target != null) {
            runOcrOnUri(uri, target)
        }
    }

    val totalBalance = remember(cafes) { cafes.sumOf { it.balance } }
    val totalTopup = remember(logs) { logs.filter { it.type == "topup" }.sumOf { it.amount } }
    val totalSpend = remember(logs) { logs.filter { it.type == "spend" }.sumOf { it.amount } }

    val filteredCafes = remember(cafes, searchQuery) {
        val q = searchQuery.trim().lowercase(Locale.getDefault())
        cafes.filter {
            q.isEmpty() || it.name.lowercase(Locale.getDefault()).contains(q) ||
                it.note.lowercase(Locale.getDefault()).contains(q) ||
                it.hourlyRates.any { r -> r.label.lowercase(Locale.getDefault()).contains(q) }
        }.sortedByDescending { it.balance }
    }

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
                                "拍照自动结算 · 多档网费与余额",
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
                    editingCafe = null
                    showCafeDialog = true
                },
                icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                text = { Text("添加网吧") }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = currentTab == AppTab.BALANCES,
                    onClick = { currentTab = AppTab.BALANCES },
                    icon = { Icon(Icons.Outlined.AccountBalanceWallet, contentDescription = null) },
                    label = { Text(AppTab.BALANCES.label) }
                )
                NavigationBarItem(
                    selected = currentTab == AppTab.HISTORY,
                    onClick = { currentTab = AppTab.HISTORY },
                    icon = { Icon(Icons.Outlined.History, contentDescription = null) },
                    label = { Text(AppTab.HISTORY.label) }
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
            BalanceHeroCard(
                totalBalance = totalBalance,
                cafeCount = cafes.size,
                totalTopup = totalTopup,
                totalSpend = totalSpend
            )

            Spacer(modifier = Modifier.height(12.dp))

            if (currentTab == AppTab.BALANCES) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索网吧名称、区域或备注...") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                if (filteredCafes.isEmpty()) {
                    EmptyStateCard(
                        title = if (cafes.isEmpty()) "还没有记录网吧余额" else "没有找到匹配的网吧",
                        subtitle = if (cafes.isEmpty()) "点击右下角「添加网吧」，输入网吧名称、各档每小时网费和当前余额。" else "试试更换搜索关键词。"
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = 88.dp)
                    ) {
                        items(filteredCafes, key = { it.id }) { cafe ->
                            CafeBalanceCard(
                                cafe = cafe,
                                onTopup = { adjustRequest = AdjustRequest(cafe, "topup") },
                                onSpend = { adjustRequest = AdjustRequest(cafe, "spend") },
                                onPhotoSettle = {
                                    settleTargetCafe = cafe
                                    showPhotoSourceDialog = cafe
                                },
                                onEdit = {
                                    editingCafe = cafe
                                    showCafeDialog = true
                                },
                                onDelete = {
                                    val updatedCafes = cafes.filterNot { it.id == cafe.id }
                                    persist(updatedCafes, logs)
                                    scope.launch {
                                        val res = snackbarHostState.showSnackbar(
                                            message = "已删除「${cafe.name}」",
                                            actionLabel = "撤销",
                                            duration = SnackbarDuration.Short
                                        )
                                        if (res == SnackbarResult.ActionPerformed) {
                                            persist(listOf(cafe) + cafes, logs)
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = historyCafeFilter == null,
                        onClick = { historyCafeFilter = null },
                        label = { Text("全部网吧") }
                    )
                    cafes.forEach { cafe ->
                        FilterChip(
                            selected = historyCafeFilter == cafe.id,
                            onClick = { historyCafeFilter = cafe.id },
                            label = { Text(cafe.name) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                val filteredLogs = remember(logs, historyCafeFilter) {
                    logs.filter { historyCafeFilter == null || it.cafeId == historyCafeFilter }
                }

                if (filteredLogs.isEmpty()) {
                    EmptyStateCard(
                        title = "暂无变动明细",
                        subtitle = "添加网吧、充值、消费或拍照结算后，这里会自动记录每次余额变化。"
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 88.dp)
                    ) {
                        items(filteredLogs, key = { it.id }) { log ->
                            BalanceLogCard(log)
                        }
                    }
                }
            }
        }
    }

    if (isScanning) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("正在识别结账画面...") },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                    Text("正在提取消费金额与卡上余额")
                }
            },
            confirmButton = {}
        )
    }

    showPhotoSourceDialog?.let { cafe ->
        AlertDialog(
            onDismissRequest = { showPhotoSourceDialog = null },
            title = { Text("拍照自动结算 · ${cafe.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "拍下网吧结账弹窗（含「本次消费」「卡上余额」），将自动识别并更新余额。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FilledTonalButton(
                        onClick = {
                            showPhotoSourceDialog = null
                            val uri = createTempPhotoUri(context)
                            pendingCameraUri = uri
                            cameraLauncher.launch(uri)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.CameraAlt, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("直接拍照识别")
                    }
                    OutlinedButton(
                        onClick = {
                            showPhotoSourceDialog = null
                            galleryLauncher.launch("image/*")
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.PhotoLibrary, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("从相册选择照片")
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showPhotoSourceDialog = null }) { Text("取消") }
            }
        )
    }

    ocrResult?.let { result ->
        OcrSettleConfirmDialog(
            result = result,
            onDismiss = { ocrResult = null },
            onConfirm = { newBalance, spendAmount, note ->
                val t = nowString()
                val cafe = result.cafe
                val updatedCafes = cafes.map {
                    if (it.id == cafe.id) it.copy(balance = newBalance, updatedAt = t) else it
                }
                val logType = if (spendAmount > 0.0) "spend" else "init"
                val logAmount = if (spendAmount > 0.0) spendAmount else abs(cafe.balance - newBalance)
                val newLog = BalanceLog(
                    id = System.currentTimeMillis(),
                    cafeId = cafe.id,
                    cafeName = cafe.name,
                    type = logType,
                    amount = logAmount,
                    balanceAfter = newBalance,
                    time = t,
                    note = note.ifBlank { "拍照自动结算" }
                )
                persist(updatedCafes, listOf(newLog) + logs)
                ocrResult = null
                scope.launch {
                    snackbarHostState.showSnackbar(
                        "已结算「${cafe.name}」，当前还剩 ${formatYen(newBalance)}"
                    )
                }
            }
        )
    }

    if (showCafeDialog) {
        CafeEditorDialog(
            initial = editingCafe,
            onDismiss = { showCafeDialog = false },
            onSave = { name, balance, hourlyRates, note ->
                val t = nowString()
                val current = editingCafe
                if (current != null) {
                    val updated = current.copy(
                        name = name,
                        balance = balance,
                        hourlyRates = hourlyRates,
                        note = note,
                        updatedAt = t
                    )
                    val newCafes = cafes.map { if (it.id == updated.id) updated else it }
                    val newLogs = if (current.balance != balance) {
                        listOf(
                            BalanceLog(
                                id = System.currentTimeMillis(),
                                cafeId = updated.id,
                                cafeName = name,
                                type = "init",
                                amount = abs(balance - current.balance),
                                balanceAfter = balance,
                                time = t,
                                note = "手动修改余额"
                            )
                        ) + logs
                    } else logs
                    persist(newCafes, newLogs)
                } else {
                    val newId = System.currentTimeMillis()
                    val newCafe = CafeAccount(
                        id = newId,
                        name = name,
                        balance = balance,
                        hourlyRates = hourlyRates,
                        note = note,
                        updatedAt = t
                    )
                    val newLog = BalanceLog(
                        id = newId + 1,
                        cafeId = newId,
                        cafeName = name,
                        type = "init",
                        amount = balance,
                        balanceAfter = balance,
                        time = t,
                        note = "初始余额"
                    )
                    persist(listOf(newCafe) + cafes, listOf(newLog) + logs)
                }
                showCafeDialog = false
            }
        )
    }

    adjustRequest?.let { req ->
        AdjustBalanceDialog(
            cafe = req.cafe,
            type = req.type,
            onDismiss = { adjustRequest = null },
            onConfirm = { amount, note ->
                val t = nowString()
                val nextBal = if (req.type == "topup") {
                    ((req.cafe.balance + amount) * 100.0).roundToInt() / 100.0
                } else {
                    max(0.0, ((req.cafe.balance - amount) * 100.0).roundToInt() / 100.0)
                }
                val newCafes = cafes.map {
                    if (it.id == req.cafe.id) it.copy(balance = nextBal, updatedAt = t) else it
                }
                val newLog = BalanceLog(
                    id = System.currentTimeMillis(),
                    cafeId = req.cafe.id,
                    cafeName = req.cafe.name,
                    type = req.type,
                    amount = amount,
                    balanceAfter = nextBal,
                    time = t,
                    note = note
                )
                persist(newCafes, listOf(newLog) + logs)
                adjustRequest = null
                scope.launch {
                    snackbarHostState.showSnackbar(
                        "${req.cafe.name}${if (req.type == "topup") "充值" else "消费"} ${formatYen(amount)}，还剩 ${formatYen(nextBal)}"
                    )
                }
            }
        )
    }
}

@Composable
private fun BalanceHeroCard(
    totalBalance: Double,
    cafeCount: Int,
    totalTopup: Double,
    totalSpend: Double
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
            Text("所有网吧还剩总余额", style = MaterialTheme.typography.labelMedium)
            Text(
                text = formatYen(totalBalance),
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 4.dp, bottom = 14.dp)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricBox("已存网吧", "${cafeCount} 家", Modifier.weight(1f))
                MetricBox("累计充值", formatYen(totalTopup), Modifier.weight(1f))
                MetricBox("累计消费", formatYen(totalSpend), Modifier.weight(1f))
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
private fun CafeBalanceCard(
    cafe: CafeAccount,
    onTopup: () -> Unit,
    onSpend: () -> Unit,
    onPhotoSettle: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    ElevatedCard(
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = cafe.name.firstOrNull()?.toString() ?: "网",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = cafe.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = if (cafe.note.isNotBlank()) "${cafe.note} · ${cafe.updatedAt}" else "更新于 ${cafe.updatedAt}"
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "还剩余额",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = formatYen(cafe.balance),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (cafe.balance < 10.0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (cafe.hourlyRates.isNotEmpty()) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 10.dp)
                ) {
                    cafe.hourlyRates.sortedBy { it.rate }.forEach { tier ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${tier.label} · ${formatRate(tier.rate)}/小时",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "约可玩 ${formatPlayableTime(cafe.balance, tier.rate)}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilledTonalButton(
                        onClick = onPhotoSettle,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            Icons.Outlined.CameraAlt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("拍照结算", fontWeight = FontWeight.SemiBold)
                    }
                    FilledTonalButton(
                        onClick = onTopup,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("+充值", fontWeight = FontWeight.SemiBold)
                    }
                    FilledTonalButton(
                        onClick = onSpend,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("-消费", fontWeight = FontWeight.SemiBold)
                    }
                }
                Row {
                    IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Outlined.Edit, contentDescription = "修改网吧、各档网费或余额", modifier = Modifier.size(19.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Outlined.Delete,
                            contentDescription = "删除网吧",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OcrSettleConfirmDialog(
    result: OcrSettleResult,
    onDismiss: () -> Unit,
    onConfirm: (Double, Double, String) -> Unit
) {
    val initialBal = result.detectedBalance
        ?: if (result.detectedSpend != null) max(0.0, ((result.cafe.balance - result.detectedSpend) * 100.0).roundToInt() / 100.0) else result.cafe.balance
    val initialSpend = result.detectedSpend
        ?: if (result.detectedBalance != null && result.cafe.balance > result.detectedBalance) {
            ((result.cafe.balance - result.detectedBalance) * 100.0).roundToInt() / 100.0
        } else 0.0

    var balanceText by remember { mutableStateOf(String.format(Locale.getDefault(), "%.2f", initialBal)) }
    var spendText by remember { mutableStateOf(if (initialSpend > 0.0) String.format(Locale.getDefault(), "%.2f", initialSpend) else "") }
    var noteText by remember {
        mutableStateOf(
            if (result.detectedDuration.isNotBlank()) "拍照结算 · ${result.detectedDuration}" else "拍照结算"
        )
    }
    var showError by remember { mutableStateOf(false) }

    val recognizedAny = result.detectedBalance != null || result.detectedSpend != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("确认结算 · ${result.cafe.name}") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = if (recognizedAny) "已从照片识别出以下数据，核对无误后点击确认：" else "未识别到明确数字，请手动输入或重拍：",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = balanceText,
                    onValueChange = { balanceText = it; showError = false },
                    label = { Text("卡上余额 (元) *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = spendText,
                    onValueChange = { spendText = it },
                    label = { Text("本次消费 (元，选填)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text("备注 / 时长") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (showError) {
                    Text(
                        "请输入有效的卡上余额",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val bal = balanceText.toDoubleOrNull()
                if (bal == null || bal < 0.0) {
                    showError = true
                    return@Button
                }
                val spd = spendText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                onConfirm(bal, spd, noteText.trim())
            }) {
                Text("确认结算")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun BalanceLogCard(log: BalanceLog) {
    val label = when (log.type) {
        "topup" -> "充值"
        "spend" -> "消费"
        else -> "调整"
    }
    val deltaText = when (log.type) {
        "topup" -> "+${formatYen(log.amount)}"
        "spend" -> "-${formatYen(log.amount)}"
        else -> "设为 ${formatYen(log.balanceAfter)}"
    }
    val deltaColor = when (log.type) {
        "topup" -> MaterialTheme.colorScheme.tertiary
        "spend" -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }

    OutlinedCard(
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${log.cafeName} · $label",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = if (log.note.isNotBlank()) "${log.time} · ${log.note}" else log.time
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = deltaText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = deltaColor
                )
                Text(
                    text = "还剩 ${formatYen(log.balanceAfter)}",
                    style = MaterialTheme.typography.labelSmall,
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

private data class EditableRateRow(
    val id: Long,
    val label: String,
    val rateText: String
)

@Composable
private fun CafeEditorDialog(
    initial: CafeAccount?,
    onDismiss: () -> Unit,
    onSave: (String, Double, List<HourlyRateTier>, String) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var balanceText by remember { mutableStateOf(initial?.balance?.toString() ?: "") }
    var note by remember { mutableStateOf(initial?.note ?: "") }
    var showError by remember { mutableStateOf(false) }

    val initialRows = remember(initial) {
        if (initial != null && initial.hourlyRates.isNotEmpty()) {
            initial.hourlyRates.mapIndexed { idx, tier ->
                EditableRateRow(
                    id = idx.toLong() + 1L,
                    label = tier.label,
                    rateText = if (tier.rate % 1.0 == 0.0) tier.rate.toInt().toString() else tier.rate.toString()
                )
            }
        } else {
            listOf(EditableRateRow(id = 1L, label = "大厅", rateText = ""))
        }
    }
    var rateRows by remember { mutableStateOf(initialRows) }
    var nextRowId by remember { mutableStateOf((initialRows.maxOfOrNull { it.id } ?: 1L) + 1L) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "添加网吧" else "修改网吧与各档网费") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; showError = false },
                    label = { Text("网吧名称 *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = balanceText,
                    onValueChange = { balanceText = it; showError = false },
                    label = { Text("还剩多少钱 (元) *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "每小时网费档位（选填，可加多个）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                rateRows.forEach { row ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = row.label,
                            onValueChange = { newVal ->
                                rateRows = rateRows.map { if (it.id == row.id) it.copy(label = newVal) else it }
                            },
                            label = { Text("区域") },
                            placeholder = { Text("大厅") },
                            singleLine = true,
                            modifier = Modifier.weight(1.1f)
                        )
                        OutlinedTextField(
                            value = row.rateText,
                            onValueChange = { newVal ->
                                rateRows = rateRows.map { if (it.id == row.id) it.copy(rateText = newVal) else it }
                            },
                            label = { Text("元/小时") },
                            placeholder = { Text("5") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                rateRows = rateRows.filterNot { it.id == row.id }
                            }
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = "删除此档")
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("大厅", "包间", "电竞区", "VIP").forEach { preset ->
                        AssistChip(
                            onClick = {
                                val id = nextRowId++
                                rateRows = rateRows + EditableRateRow(id = id, label = preset, rateText = "")
                            },
                            label = { Text("+ $preset") }
                        )
                    }
                }

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（如卡号/位置）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (showError) {
                    Text(
                        "请填写网吧名称和有效的剩余金额",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val bal = balanceText.toDoubleOrNull()
                if (name.isBlank() || bal == null || bal < 0.0) {
                    showError = true
                    return@Button
                }
                val parsedRates = rateRows.mapNotNull { row ->
                    val r = row.rateText.toDoubleOrNull()
                    if (r != null && r > 0.0) {
                        HourlyRateTier(
                            label = row.label.trim().ifBlank { "普通区" },
                            rate = r
                        )
                    } else null
                }
                onSave(name.trim(), bal, parsedRates, note.trim())
            }) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun AdjustBalanceDialog(
    cafe: CafeAccount,
    type: String,
    onDismiss: () -> Unit,
    onConfirm: (Double, String) -> Unit
) {
    var amountText by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var showError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (type == "topup") "网吧充值" else "上网消费扣费") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "${cafe.name}（当前还剩 ${formatYen(cafe.balance)}）",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it; showError = false },
                    label = { Text(if (type == "topup") "充值金额 (元) *" else "消费金额 (元) *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（选填）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (showError) {
                    Text(
                        "请输入大于 0 的有效金额",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val amt = amountText.toDoubleOrNull()
                if (amt == null || amt <= 0.0) {
                    showError = true
                    return@Button
                }
                onConfirm(amt, note.trim())
            }) {
                Text("确认")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun formatYen(amount: Double): String =
    String.format(Locale.getDefault(), "¥%.2f", amount)

private fun formatRate(rate: Double): String =
    if (rate % 1.0 == 0.0) "¥${rate.toInt()}" else String.format(Locale.getDefault(), "¥%.1f", rate)

private fun formatPlayableTime(balance: Double, rate: Double): String {
    if (rate <= 0.0 || balance <= 0.0) return "0分钟"
    val totalMinutes = ((balance / rate) * 60.0).roundToInt()
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours > 0 && minutes > 0 -> "${hours}小时${minutes}分钟"
        hours > 0 -> "${hours}小时"
        else -> "${minutes}分钟"
    }
}
