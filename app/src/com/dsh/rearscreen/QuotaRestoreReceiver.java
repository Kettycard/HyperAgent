package com.dsh.rearscreen;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.dsh.rearscreen.data.StateStore;

/**
 * Schedules and triggers lock-screen notifications when an exhausted AI quota reaches its recorded
 * {@code resets_at} timestamp — works even if the PC goes to sleep afterwards.
 */
public class QuotaRestoreReceiver extends BroadcastReceiver {

    public static final String ACTION_QUOTA_RESTORED = "com.dsh.rearscreen.QUOTA_RESTORED";
    private static final String EXTRA_AGENT = "agent";
    private static final String EXTRA_RESET_AT = "reset_at";

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (ctx == null || intent == null) return;
        String agent = intent.getStringExtra(EXTRA_AGENT);
        long resetAt = intent.getLongExtra(EXTRA_RESET_AT, 0L);
        if (agent != null && !agent.isEmpty() && resetAt > 0L) {
            triggerRestoredIfDue(ctx.getApplicationContext(), agent, resetAt);
        }
    }

    public static void scheduleIfNeeded(Context ctx, String agent, long resetAtSec) {
        if (ctx == null || agent == null || agent.isEmpty() || resetAtSec <= 0L) return;
        long nowSec = System.currentTimeMillis() / 1000L;
        if (resetAtSec <= nowSec + 5L) return;
        if (StateStore.scheduledResetSec(ctx, agent) == resetAtSec) return;

        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;

            Intent i = new Intent(ctx, QuotaRestoreReceiver.class)
                    .setAction(ACTION_QUOTA_RESTORED)
                    .putExtra(EXTRA_AGENT, agent)
                    .putExtra(EXTRA_RESET_AT, resetAtSec);
            int reqCode = ("codex".equalsIgnoreCase(agent) ? 501 : 502);
            PendingIntent pi = PendingIntent.getBroadcast(
                    ctx, reqCode, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            long triggerMs = resetAtSec * 1000L;
            if (Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi);
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi);
            }
            StateStore.setScheduledResetSec(ctx, agent, resetAtSec);
        } catch (Throwable ignored) { }
    }

    public static void triggerRestoredIfDue(Context ctx, String agent, long resetAtSec) {
        if (ctx == null || agent == null || agent.isEmpty() || resetAtSec <= 0L) return;
        if (StateStore.notifiedResetSec(ctx, agent) >= resetAtSec) return;

        StateStore.setNotifiedResetSec(ctx, agent, resetAtSec);
        String name = "codex".equalsIgnoreCase(agent) ? "Codex" : "Antigravity";
        HyperFocusNotification.notifyLockEvent(
                ctx,
                "quota_restored",
                agent,
                name + " 额度已恢复可用",
                "已到达记录的重置时间，现在可以继续使用 " + name + " 了",
                "额度恢复",
                0xFF2DD4BF
        );
    }
}
