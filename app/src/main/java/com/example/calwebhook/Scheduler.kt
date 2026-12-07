package com.example.calwebhook

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import java.time.Duration
import java.time.ZonedDateTime

object Scheduler {

    private val INTERVAL_MIN = longArrayOf(0, 30, 60, 180, 360)

    fun delayMs(p: Profile): Long {
        if (p.auto in 1..4) return INTERVAL_MIN[p.auto] * 60_000L
        val now = ZonedDateTime.now()
        var t = now.withHour(p.dailyHour).withMinute(p.dailyMin).withSecond(0).withNano(0)
        if (!t.isAfter(now.plusMinutes(1))) t = t.plusDays(1)
        return Duration.between(now, t).toMillis()
    }

    /**
     * Schedules the next run of [p]. Each profile uses two job ids (jobId*2 and jobId*2+1) and
     * alternates between them, so a running job is never replaced by its own successor.
     * Returns null on success, or a short error description.
     */
    fun schedule(ctx: Context, p: Profile, runningJobId: Int = -1): String? {
        try {
            val js = ctx.getSystemService(JobScheduler::class.java)
                ?: return "JobScheduler unavailable"
            val a = p.jobId * 2
            val b = a + 1
            if (p.auto == 0) {
                js.cancel(a)
                js.cancel(b)
                return null
            }
            if (runningJobId < 0) {
                js.cancel(a)
                js.cancel(b)
            }
            val id = if (runningJobId == a) b else a
            val delay = delayMs(p)
            val flex = if (p.auto == 5) 20 * 60_000L else maxOf(5 * 60_000L, delay / 6)
            val extras = PersistableBundle()
            extras.putString("pid", p.id)

            fun build(persisted: Boolean) = JobInfo.Builder(id, ComponentName(ctx, SyncJob::class.java))
                .setMinimumLatency(delay)
                .setOverrideDeadline(delay + flex)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(persisted)
                .setExtras(extras)
                .build()

            val result = try {
                js.schedule(build(true))
            } catch (e: Exception) {
                // e.g. boot-completed permission missing: still run, just not across reboots
                js.schedule(build(false))
            }
            return if (result == JobScheduler.RESULT_SUCCESS) null else "Android refused the job"
        } catch (e: Exception) {
            return "${e.javaClass.simpleName}: ${e.message}"
        }
    }

    fun cancel(ctx: Context, p: Profile) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        js.cancel(p.jobId * 2)
        js.cancel(p.jobId * 2 + 1)
    }

    /** Re-creates any schedule that went missing (e.g. after an app update). */
    fun ensure(ctx: Context, list: List<Profile>) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        for (p in list) {
            if (p.auto == 0) continue
            val has = js.getPendingJob(p.jobId * 2) != null ||
                js.getPendingJob(p.jobId * 2 + 1) != null
            if (!has) schedule(ctx, p)
        }
    }
}

class SyncJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val pid = params.extras.getString("pid")
        if (pid == null) return false
        Thread {
            try {
                val store = ProfileStore(applicationContext)
                val p = store.get(pid)
                if (p != null && p.auto != 0) {
                    Engine(applicationContext).runSafe(p)
                    val fresh = store.get(pid)
                    if (fresh != null) Scheduler.schedule(applicationContext, fresh, params.jobId)
                }
            } catch (e: Exception) {
            } finally {
                jobFinished(params, false)
            }
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
