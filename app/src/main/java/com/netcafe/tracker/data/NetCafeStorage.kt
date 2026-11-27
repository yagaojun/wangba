package com.netcafe.tracker.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CafeRecord(
    val id: Long = System.currentTimeMillis(),
    val cafeName: String,
    val fee: Double,
    val hours: Double = 0.0,
    val date: String = todayString(),
    val note: String = ""
)

fun todayString(): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

class NetCafeStorage(context: Context) {
    private val prefs = context.getSharedPreferences("netcafe_tracker_prefs", Context.MODE_PRIVATE)

    fun loadRecords(): List<CafeRecord> {
        val raw = prefs.getString(KEY_RECORDS, "[]") ?: "[]"
        val result = mutableListOf<CafeRecord>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                result.add(
                    CafeRecord(
                        id = obj.optLong("id", System.currentTimeMillis() + i),
                        cafeName = obj.optString("cafeName", ""),
                        fee = obj.optDouble("fee", 0.0),
                        hours = obj.optDouble("hours", 0.0),
                        date = obj.optString("date", todayString()),
                        note = obj.optString("note", "")
                    )
                )
            }
        }
        return result
    }

    fun saveRecords(records: List<CafeRecord>) {
        val arr = JSONArray()
        records.forEach { rec ->
            arr.put(
                JSONObject().apply {
                    put("id", rec.id)
                    put("cafeName", rec.cafeName)
                    put("fee", rec.fee)
                    put("hours", rec.hours)
                    put("date", rec.date)
                    put("note", rec.note)
                }
            )
        }
        prefs.edit().putString(KEY_RECORDS, arr.toString()).apply()
    }

    companion object {
        private const val KEY_RECORDS = "records_json"
    }
}
