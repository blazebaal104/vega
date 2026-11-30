package com.blazebaal.vega.proactive

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.blazebaal.vega.Access
import com.blazebaal.vega.Routine
import com.blazebaal.vega.VegaApp
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Pianifica routine giornaliere e promemoria (sopravvivono anche al riavvio del telefono). */
object Scheduler {

    fun scheduleAll(ctx: Context, routines: List<Routine>) {
        routines.forEach { if (it.enabled) schedule(ctx, it) else cancel(ctx, it.id) }
    }

    fun schedule(ctx: Context, routine: Routine) {
        val next = nextOccurrence(routine) ?: return
        val delay = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() - System.currentTimeMillis()
        val request = OneTimeWorkRequestBuilder<RoutineWorker>()
            .setInitialDelay(delay.coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("id" to routine.id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag("routine")
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("routine-${routine.id}", ExistingWorkPolicy.REPLACE, request)
    }

    fun cancel(ctx: Context, id: String) {
        WorkManager.getInstance(ctx).cancelUniqueWork("routine-$id")
    }

    fun reminder(ctx: Context, at: LocalDateTime, text: String) {
        val delay = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() - System.currentTimeMillis()
        val request = OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInitialDelay(delay.coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("text" to text))
            .addTag("reminder")
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("reminder-" + UUID.randomUUID(), ExistingWorkPolicy.REPLACE, request)
    }

    fun nextOccurrence(r: Routine, from: LocalDateTime = LocalDateTime.now()): LocalDateTime? {
        var candidate = from.withHour(r.hour).withMinute(r.minute).withSecond(0).withNano(0)
        if (!candidate.isAfter(from.plusSeconds(30))) candidate = candidate.plusDays(1)
        repeat(8) {
            if (r.days.isEmpty() || candidate.dayOfWeek.value in r.days) return candidate
            candidate = candidate.plusDays(1)
        }
        return null
    }
}

class RoutineWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = VegaApp.instance
        val routine = app.prefs.routines.value.firstOrNull { it.id == inputData.getString("id") } ?: return Result.success()
        if (!routine.enabled) return Result.success()
        try {
            val text = app.assistant.runHeadless(routine.prompt, speak = routine.speak)
            Notifier.routine(app, "Routine delle %02d:%02d".format(routine.hour, routine.minute), text)
        } catch (e: Exception) {
            Notifier.routine(app, "Routine non riuscita", e.message ?: "errore")
        } finally {
            Scheduler.schedule(app, routine)
        }
        return Result.success()
    }
}

class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = VegaApp.instance
        val text = inputData.getString("text") ?: return Result.success()
        Notifier.reminder(app, text)
        if (!app.prefs.announceOnlyHeadphones.value || Access.headphonesConnected(app)) {
            app.assistant.sayNow("Promemoria: $text")
        }
        return Result.success()
    }
}
