package com.assistant.personal

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class CalendarAndDeviceActions(private val context: Context) {

    fun hasCalendarPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED

    fun getUpcomingEvents(hoursAhead: Int = 336, limit: Int = 30): List<CalendarEventItem> {
        if (!hasCalendarPermission()) return emptyList()
        val now = System.currentTimeMillis() - 3600_000L
        val endWindow = System.currentTimeMillis() + hoursAhead * 3600_000L

        val events = mutableListOf<CalendarEventItem>()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(now.toString())
            .appendPath(endWindow.toString())
            .build()

        context.contentResolver.query(
            uri,
            arrayOf(
                CalendarContract.Instances.EVENT_ID,
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.EVENT_LOCATION
            ),
            null,
            null,
            "${CalendarContract.Instances.BEGIN} ASC"
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_ID)
            val titleIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.TITLE)
            val beginIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.BEGIN)
            val endIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.END)
            val locIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_LOCATION)

            while (cursor.moveToNext() && events.size < limit) {
                events.add(
                    CalendarEventItem(
                        id = cursor.getLong(idIdx),
                        title = cursor.getString(titleIdx) ?: "(No Title)",
                        startMillis = cursor.getLong(beginIdx),
                        endMillis = cursor.getLong(endIdx),
                        location = cursor.getString(locIdx).orEmpty()
                    )
                )
            }
        }
        return events
    }

    private fun findPrimaryWritableCalendarId(): Long? {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
            CalendarContract.Calendars.VISIBLE
        )
        var googleCalId: Long? = null
        var primaryCalId: Long? = null
        var fallbackCalId: Long? = null

        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?",
            arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()),
            null
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars._ID)
            val typeIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.ACCOUNT_TYPE)
            val primIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.IS_PRIMARY)
            val visIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.VISIBLE)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idIdx)
                val acctType = cursor.getString(typeIdx).orEmpty()
                val isPrimary = cursor.getInt(primIdx) == 1
                val isVisible = cursor.getInt(visIdx) == 1
                if (acctType == "com.google" && isPrimary) {
                    return id
                }
                if (acctType == "com.google" && googleCalId == null) {
                    googleCalId = id
                }
                if (isPrimary && primaryCalId == null) {
                    primaryCalId = id
                }
                if (isVisible && fallbackCalId == null) {
                    fallbackCalId = id
                }
            }
        }
        return googleCalId ?: primaryCalId ?: fallbackCalId
    }

    fun createQuickEvent(title: String, startMillis: Long, durationMinutes: Int = 30): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val calId = findPrimaryWritableCalendarId() ?: return false
        val values = ContentValues().apply {
            put(CalendarContract.Events.DTSTART, startMillis)
            put(CalendarContract.Events.DTEND, startMillis + durationMinutes * 60_000L)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.CALENDAR_ID, calId)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
        }
        val inserted = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
        return inserted != null
    }


    fun createGoogleMeetMeeting(
        title: String,
        startMillis: Long,
        durationMinutes: Int = 30,
        attendeeEmails: List<String> = emptyList(),
        meetLink: String = "https://meet.google.com/new"
    ): Pair<Boolean, Long> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return false to -1L
        }
        val calId = findPrimaryWritableCalendarId() ?: return false to -1L
        val cleanLink = meetLink.trim().ifBlank { "https://meet.google.com/new" }
        val values = ContentValues().apply {
            put(CalendarContract.Events.DTSTART, startMillis)
            put(CalendarContract.Events.DTEND, startMillis + durationMinutes * 60_000L)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.EVENT_LOCATION, cleanLink)
            put(CalendarContract.Events.DESCRIPTION, "Google Meet Link: $cleanLink")
            put(CalendarContract.Events.CALENDAR_ID, calId)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
        }
        val insertedUri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: return false to -1L
        val eventId = insertedUri.lastPathSegment?.toLongOrNull() ?: -1L
        if (eventId > 0) {
            attendeeEmails.filter { it.contains("@") }.distinct().forEach { email ->
                val att = ContentValues().apply {
                    put(CalendarContract.Attendees.EVENT_ID, eventId)
                    put(CalendarContract.Attendees.ATTENDEE_EMAIL, email.trim())
                    put(CalendarContract.Attendees.ATTENDEE_TYPE, CalendarContract.Attendees.TYPE_REQUIRED)
                    put(CalendarContract.Attendees.ATTENDEE_RELATIONSHIP, CalendarContract.Attendees.RELATIONSHIP_ATTENDEE)
                    put(CalendarContract.Attendees.ATTENDEE_STATUS, CalendarContract.Attendees.ATTENDEE_STATUS_INVITED)
                }
                runCatching { context.contentResolver.insert(CalendarContract.Attendees.CONTENT_URI, att) }
            }
            val rem = ContentValues().apply {
                put(CalendarContract.Reminders.EVENT_ID, eventId)
                put(CalendarContract.Reminders.MINUTES, 10)
                put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            }
            runCatching { context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, rem) }
        }
        return true to eventId
    }

    fun deleteEvent(eventId: Long): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val deleteUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
        return context.contentResolver.delete(deleteUri, null, null) > 0
    }

    fun parseEventTimestamp(dateStr: String, hour24: Int, minute: Int, tomorrow: Boolean = false): Long {
        val cal = Calendar.getInstance()
        if (dateStr.isNotBlank()) {
            val parsed = runCatching {
                SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dateStr.trim())
            }.getOrNull()
            if (parsed != null) {
                cal.time = parsed
            } else if (tomorrow) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }
        } else if (tomorrow) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        cal.set(Calendar.HOUR_OF_DAY, hour24.coerceIn(0, 23))
        cal.set(Calendar.MINUTE, minute.coerceIn(0, 59))
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    fun setAlarm(hour24: Int, minute: Int, label: String = "Assistant Alarm"): Boolean {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour24)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun setTimer(seconds: Int, label: String = "Assistant Timer"): Boolean {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun openAppByName(appName: String): Boolean {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val query = appName.trim().lowercase()
        val match = apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase().contains(query)
        } ?: return false

        val launchIntent = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
        return true
    }

    fun nextHourTimestamp(hour24: Int, minute: Int, tomorrow: Boolean = false): Long =
        parseEventTimestamp("", hour24, minute, tomorrow)
}
