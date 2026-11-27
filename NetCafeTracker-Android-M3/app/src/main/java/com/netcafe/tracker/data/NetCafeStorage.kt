package com.netcafe.tracker.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CafeAccount(
    val id: Long = System.currentTimeMillis(),
    val name: String,
    val balance: Double,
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

fun nowString(): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())

class NetCafeStorage(context: Context) {
    private val prefs = context.getSharedPreferences("netcafe_balance_prefs_v2", Context.MODE_PRIVATE)

    fun loadCafes(): List<CafeAccount> {
        val raw = prefs.getString(KEY_CAFES, "[]") ?: "[]"
        val result = mutableListOf<CafeAccount>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                result.add(
                    CafeAccount(
                        id = obj.optLong("id", System.currentTimeMillis() + i),
                        name = obj.optString("name", ""),
                        balance = obj.optDouble("balance", 0.0),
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
            arr.put(
                JSONObject().apply {
                    put("id", c.id)
                    put("name", c.name)
                    put("balance", c.balance)
                    put("note", c.note)
                    put("updatedAt", c.updatedAt)
                }
            )
        }
        prefs.edit().putString(KEY_CAFES, arr.toString()).apply()
    }

    fun loadLogs(): List<BalanceLog> {
        val raw = prefs.getString(KEY_LOGS, "[]") ?: "[]"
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
        prefs.edit().putString(KEY_LOGS, arr.toString()).apply()
    }

    companion object {
        private const val KEY_CAFES = "cafes_json"
        private const val KEY_LOGS = "logs_json"
    }
}
