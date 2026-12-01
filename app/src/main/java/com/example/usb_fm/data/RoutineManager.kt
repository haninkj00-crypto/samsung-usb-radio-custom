package com.example.usb_fm.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import com.example.usb_fm.AlarmReceiver
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID

data class Routine(
    val id: String = UUID.randomUUID().toString(),
    val startHour: Int,
    val startMinute: Int,
    val endHour: Int,
    val endMinute: Int,
    val frequency: Double,
    val volume: Int,
    val isEnabled: Boolean = true
)

class RoutineManager(private val context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("routines", Context.MODE_PRIVATE)
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun getRoutines(): List<Routine> {
        val routinesString = prefs.getString("routine_list", "[]") ?: "[]"
        val jsonArray = JSONArray(routinesString)
        val list = mutableListOf<Routine>()
        for (i in 0 until jsonArray.length()) {
            val json = jsonArray.getJSONObject(i)
            list.add(
                Routine(
                    json.getString("id"),
                    json.getInt("startHour"),
                    json.getInt("startMinute"),
                    json.getInt("endHour"),
                    json.getInt("endMinute"),
                    json.getDouble("frequency"),
                    json.getInt("volume"),
                    json.getBoolean("isEnabled")
                )
            )
        }
        return list
    }

    fun saveRoutine(routine: Routine) {
        val current = getRoutines().toMutableList()
        val index = current.indexOfFirst { it.id == routine.id }
        if (index != -1) {
            current[index] = routine
        } else {
            current.add(routine)
        }
        updateAndSchedule(current)
    }

    fun deleteRoutine(id: String) {
        val current = getRoutines().filter { it.id != id }
        cancelAlarm(id)
        updateAndSchedule(current)
    }

    private fun updateAndSchedule(list: List<Routine>) {
        val jsonArray = JSONArray()
        list.forEach { routine ->
            val json = JSONObject().apply {
                put("id", routine.id)
                put("startHour", routine.startHour)
                put("startMinute", routine.startMinute)
                put("endHour", routine.endHour)
                put("endMinute", routine.endMinute)
                put("frequency", routine.frequency)
                put("volume", routine.volume)
                put("isEnabled", routine.isEnabled)
            }
            jsonArray.put(json)

            if (routine.isEnabled) {
                scheduleAlarm(routine)
            } else {
                cancelAlarm(routine.id)
            }
        }
        prefs.edit().putString("routine_list", jsonArray.toString()).apply()
    }

    private fun scheduleAlarm(routine: Routine) {
        val now = Calendar.getInstance()

        val startCalendar = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, routine.startHour)
            set(Calendar.MINUTE, routine.startMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (!after(now)) add(Calendar.DATE, 1)
        }

        val endCalendar = (startCalendar.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, routine.endHour)
            set(Calendar.MINUTE, routine.endMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (!after(startCalendar)) add(Calendar.DATE, 1)
        }

        val startIntent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra("ACTION", "START")
            putExtra("frequency", routine.frequency)
            putExtra("volume", routine.volume)
            putExtra("id", routine.id)
        }
        val startPendingIntent = PendingIntent.getBroadcast(
            context,
            routine.id.hashCode(),
            startIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val endIntent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra("ACTION", "STOP")
            putExtra("id", routine.id)
        }
        val endPendingIntent = PendingIntent.getBroadcast(
            context,
            routine.id.hashCode() + 1,
            endIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        setExactCompat(startCalendar.timeInMillis, startPendingIntent)
        setExactCompat(endCalendar.timeInMillis, endPendingIntent)
    }

    private fun setExactCompat(triggerAtMillis: Long, operation: PendingIntent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, operation)
        } else {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, operation)
        }
    }

    private fun cancelAlarm(id: String) {
        val startIntent = Intent(context, AlarmReceiver::class.java)
        PendingIntent.getBroadcast(
            context, id.hashCode(), startIntent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )?.let { alarmManager.cancel(it) }

        val endIntent = Intent(context, AlarmReceiver::class.java)
        PendingIntent.getBroadcast(
            context, id.hashCode() + 1, endIntent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )?.let { alarmManager.cancel(it) }
    }
}