package com.dsh.rearscreen;

import android.app.Notification;
import android.os.Handler;
import android.os.Looper;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import com.dsh.rearscreen.data.AgentState;
import com.dsh.rearscreen.data.StateStore;
import com.dsh.rearscreen.data.StatusSource;
import com.dsh.rearscreen.reareye.RearEyeBridge;
import com.dsh.rearscreen.shizuku.RearController;
import com.dsh.rearscreen.shizuku.Shell;



/**
 * The engine.
 *
 * Two jobs on one loop:
 *  - fetch the state source and publish the reading (the panel and the settings screen both
 *    listen, so one fetch serves both);
 *  - make sure the rear panel is alive: a killed activity runs no code and cannot revive
 *    itself, so something outside it has to check. This service is that something.
 *
 * The loop is paced by the request itself rather than by a timer (see runLoop).
 *
 * It is a foreground service because HyperOS freezes or clears ordinary background processes
 * (notably while the Camera runs) and a frozen poller looks exactly like a dead one.
 */
public class StatusService extends Service implements StateStore.Listener {

    private static final String TAG = "RearStatus";
    private static final int NOTE_ID = 41;
    private static final String ACTION_STOP = "com.dsh.rearscreen.STOP";
    public static final String ACTION_CYCLE_METRIC = "com.dsh.rearscreen.CYCLE_METRIC";
    public static final String ACTION_REFRESH = "com.dsh.rearscreen.REFRESH";
    public static final String ACTION_TEST_FOCUS = "com.dsh.rearscreen.TEST_FOCUS";
    public static final String ACTION_TEST_REAREYE = "com.dsh.rearscreen.TEST_REAREYE";

    private static volatile boolean running = false;
    private static volatile boolean showingGpu = false;

    public static class ActionReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            String act = intent == null ? "" : String.valueOf(intent.getAction());
            if (ACTION_CYCLE_METRIC.equals(act)) {
                if (StateStore.MODE_ROTATE.equals(StateStore.metricMode(ctx))) {
                    showingGpu = !showingGpu;
                } else {
                    String next = StateStore.cycleMetricMode(ctx);
                    showingGpu = StateStore.MODE_GPU.equals(next);
                }
                updateNotificationStatic(ctx, StateStore.current(), false);
            } else if (ACTION_REFRESH.equals(act)) {
                new Thread(() -> {
                    AgentState fetched = StatusSource.fetch(StateStore.source(ctx), 4000, 0, null);
                    StateStore.publish(ctx, fetched);
                }, "focus-refresh").start();
            }
        }
    }

    private volatile boolean stopped;
    private Thread loop;
    /** Last time an iteration finished, used to notice a wedged poll loop. */
    private volatile long lastBeat;
    private final Handler watchdog = new Handler(Looper.getMainLooper());
    /** Last reading applied, so the loop can tell "woken by a change" from "answered at once". */
    private String lastSignature;
    /** Whether the last fetch succeeded; one failure is retried before it is reported. */
    private boolean wasOk;
    private int tick;
    private long lastPlaceAttempt;

    public static boolean isRunning() { return running; }

    public static void start(Context ctx) {
        Intent i = new Intent(ctx, StatusService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    public static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, StatusService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        StateStore.addListener(this);
        HyperFocusNotification.createChannel(this);
        startForeground(NOTE_ID, HyperFocusNotification.build(this, StateStore.load(this), showingGpu, false));
        scheduleRotate();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent == null ? "" : String.valueOf(intent.getAction());
        if (ACTION_STOP.equals(act)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_TEST_FOCUS.equals(act)) {
            sendTestNotification(this);
        }
        startLoop();
        scheduleRotate();
        return START_STICKY;
    }

    private final Runnable rotateRunnable = new Runnable() {
        @Override public void run() {
            if (stopped || !running) return;
            if (StateStore.MODE_ROTATE.equals(StateStore.metricMode(StatusService.this))) {
                AgentState cur = StateStore.current();
                if (cur.ok && cur.pc.hasPc && cur.pc.gpuAvailable) {
                    showingGpu = !showingGpu;
                    updateNotification(cur, false);
                }
            }
            watchdog.postDelayed(this, StateStore.rotateSec(StatusService.this) * 1000L);
        }
    };

    private void scheduleRotate() {
        watchdog.removeCallbacks(rotateRunnable);
        watchdog.postDelayed(rotateRunnable, StateStore.rotateSec(this) * 1000L);
    }

    public static AgentState sampleDevState() {
        java.util.Set<String> agents = new java.util.LinkedHashSet<>();
        agents.add("antigravity");
        agents.add("codex");
        AgentState.PcMetrics pc = new AgentState.PcMetrics(
                true, "Mio", 24, 48, 15.4, 32.0,
                true, "RX 9070 GRE", 18, 5.3, 11.9, 42);
        long resetSec = System.currentTimeMillis() / 1000L + 7200L;
        AgentState.QuotaInfo quota = new AgentState.QuotaInfo(
                true, 81, 19, resetSec, 13, "plus", false,
                true, false, 0L, "正常可用");
        return new AgentState(
                true, "", 2, AgentState.DEV, agents, "工作区代码构建",
                System.currentTimeMillis(), System.currentTimeMillis(), "test", pc,
                AgentState.AlertInfo.EMPTY, quota);
    }

    public static AgentState sampleApprovalState() {
        java.util.Set<String> agents = new java.util.LinkedHashSet<>();
        agents.add("antigravity");
        AgentState.PcMetrics pc = new AgentState.PcMetrics(
                true, "Mio", 16, 44, 14.0, 32.0,
                true, "RX 9070 GRE", 8, 4.1, 11.9, 39);
        long resetSec = System.currentTimeMillis() / 1000L + 7200L;
        AgentState.QuotaInfo quota = new AgentState.QuotaInfo(
                true, 81, 19, resetSec, 13, "plus", false,
                true, false, 0L, "正常可用");
        AgentState.AlertInfo alert = new AgentState.AlertInfo(
                "question", "antigravity", "Antigravity 提问", "是否允许执行真机部署验证？", 0L);
        return new AgentState(
                true, "", 1, AgentState.DEV, agents, "等待确认",
                System.currentTimeMillis(), System.currentTimeMillis(), "test", pc, alert, quota);
    }

    public static AgentState sampleRateLimitState() {
        java.util.Set<String> agents = new java.util.LinkedHashSet<>();
        agents.add("codex");
        AgentState.PcMetrics pc = new AgentState.PcMetrics(
                true, "Mio", 10, 42, 13.4, 32.0,
                true, "RX 9070 GRE", 4, 3.2, 11.9, 36);
        long resetSec = System.currentTimeMillis() / 1000L + 5400L;
        AgentState.QuotaInfo quota = new AgentState.QuotaInfo(
                true, 100, 0, resetSec, 22, "plus", true,
                true, false, 0L, "正常可用");
        AgentState.AlertInfo alert = new AgentState.AlertInfo(
                "rate_limit", "codex", "Codex 额度已满", "", resetSec);
        return new AgentState(
                true, "", 0, AgentState.IDLE, agents, "",
                System.currentTimeMillis(), System.currentTimeMillis(), "test", pc, alert, quota);
    }

    public static void sendTestNotification(Context ctx) {
        HyperFocusNotification.createChannel(ctx);
        AgentState sample = sampleDevState();
        StateStore.publish(ctx, sample);
        updateNotificationStatic(ctx, sample, true);
        if (StateStore.reareyeEnabled(ctx) && RearEyeBridge.isInstalled(ctx)) {
            RearEyeBridge.push(ctx, sample, true, true, null);
        }
    }

    public static void sendTestRearEyeCard(Context ctx, boolean popup, Runnable onDone) {
        AgentState sample = sampleDevState();
        StateStore.publish(ctx, sample);
        RearEyeBridge.push(ctx, sample, popup, true, onDone);
    }

    private void startLoop() {
        if (loop != null && loop.isAlive()) return;
        stopped = false;
        loop = new Thread(this::runLoop, "status-loop");
        loop.setDaemon(true);
        loop.start();
        watchdog.removeCallbacks(checkLoop);
        watchdog.postDelayed(checkLoop, LOOP_CHECK_MS);
    }

    /**
     * Restarts a poll loop that stopped making progress.
     *
     * Observed once in the field: the thread was alive, the service was foreground, and the phone
     * had simply stopped asking — silently, until the panel went stale. A background thread that
     * can wedge must be watched by something that is not itself that thread.
     */
    private final Runnable checkLoop = new Runnable() {
        @Override public void run() {
            if (stopped) return;
            final long idle = System.currentTimeMillis() - lastBeat;
            if (lastBeat > 0 && idle > LOOP_STALL_MS) {
                Log.w(TAG, "poll loop made no progress for " + idle / 1000 + "s, restarting it");
                Thread dead = loop;
                loop = null;
                if (dead != null) dead.interrupt();
                startLoop();
            }
            watchdog.postDelayed(this, LOOP_CHECK_MS);
        }
    };

    /**
     * One loop, paced by the long-poll request instead of by a timer.
     *
     * A fixed tick meant a reading was on average five seconds old and up to ten — exactly the
     * lag the panel showed. Now each request asks the daemon to hold it until something
     * changes, and only the remainder of the interval is slept off: the same traffic, the same
     * ten-second cadence, but a change lands in a fraction of a second. A daemon that answers
     * immediately (or not at all) simply spends the rest of the interval asleep, so this cannot
     * busy-loop against an older or dead server.
     */
    private static final long LOOP_CHECK_MS = 30_000L;
    private static final long LOOP_STALL_MS = 45_000L;

    private void runLoop() {
        while (!stopped && running) {
            lastBeat = System.currentTimeMillis();
            final long started = System.currentTimeMillis();
            final int sec = Math.max(3, StateStore.intervalSec(this));
            final int waitSec = Math.max(0, sec - 2);
            AgentState fetched = null;
            try {
                final String source = StateStore.source(this);
                // Nothing seen yet: ask once without a hold so the first paint is immediate.
                final int wait = lastSignature == null ? 0 : waitSec;
                fetched = StatusSource.fetch(source, 4000, wait, lastSignature);
                // A held connection can be dropped by the phone's Wi-Fi going to sleep, and one
                // dropped read is not "the source is down". Retry once, briefly, before painting
                // the panel red for what is usually a reconnect.
                if (!fetched.ok && wasOk) fetched = StatusSource.fetch(source, 4000, 0, null);
                wasOk = fetched.ok;
                applyReading(fetched);
            } catch (Throwable t) {
                Log.w(TAG, "tick failed", t);
            }

            final long took = System.currentTimeMillis() - started;
            final long rest = pauseAfter(fetched, took, sec, waitSec);
            if (rest > 0) {
                try {
                    Thread.sleep(rest);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    /**
     * How long to wait before asking again.
     *
     * A held request that came back early came back because the reading changed — so ask again
     * at once and go back to being held. Sleeping a full interval there would leave the loop
     * deaf to whatever happens next, which is exactly how a long poll ends up as slow as the
     * timer it replaced. A request that used its whole wait was a quiet interval: also re-arm
     * promptly, the daemon is doing the pacing. Only a daemon that answers immediately (an
     * older build, or one that cannot hold) and a dead source are paced by the interval, so
     * nothing can busy-loop.
     */
    private long pauseAfter(AgentState fetched, long tookMs, int sec, int waitSec) {
        final long interval = sec * 1000L;
        if (fetched == null || !fetched.ok) return Math.max(2000L, interval - tookMs);
        if (waitSec <= 0) return Math.max(0L, interval - tookMs);

        final String sig = fetched.status + "|" + fetched.active + "|" + fetched.detail;
        final boolean changed = !sig.equals(lastSignature);
        lastSignature = sig;

        final boolean heldWholeWait = tookMs >= waitSec * 1000L - 400L;
        if (changed || heldWholeWait) return 150L;
        return Math.max(0L, interval - tookMs);   // server answers at once: pace it
    }

    // Diagnostic: one line per poll, so a panel that stops updating can be told apart from a
    // service that stopped polling. Left at debug level; it is four short lines a minute.
    private void traceTick(AgentState s) {
        if (!Log.isLoggable(TAG, Log.DEBUG)) return;
        Log.d(TAG, "tick #" + tick + " ok=" + s.ok + " status=" + s.status
                + " panel=" + (RearActivity.alive ? "up" : "down"));
    }

    /**
     * Placement runs here, off the poll thread.
     *
     * Placing costs several shell round trips — a `dumpsys activity activities` alone is
     * hundreds of milliseconds, sometimes seconds when the system is busy — and this used to
     * run inline in the tick. On a single-threaded scheduler that stalled the next poll for as
     * long as it took, so the panel could sit on a reading minutes old while the agent had
     * already moved on. Polling and placing are now independent; they never overlap because
     * {@code place()} is serialised internally.
     */
    private final java.util.concurrent.atomic.AtomicBoolean placing =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** Last time we asked the rear display to light up, so a doze loop cannot hammer it. */
    private long lastWakeAttempt;

    private void wakeAsync(int displayId) {
        lastWakeAttempt = System.currentTimeMillis();
        new Thread(() -> {
            try {
                RearController.wake(this, displayId);
            } catch (Throwable t) {
                Log.w(TAG, "wake failed", t);
            }
        }, "panel-wake").start();
    }

    private int displayState(int displayId) {
        try {
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
            android.view.Display d = dm == null ? null : dm.getDisplay(displayId);
            return d == null ? android.view.Display.STATE_UNKNOWN : d.getState();
        } catch (Throwable t) {
            return android.view.Display.STATE_UNKNOWN;
        }
    }

    private boolean displayIsOn(int displayId) {
        return displayState(displayId) == android.view.Display.STATE_ON;
    }

    private void placeAsync(int displayId) {
        if (!placing.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                Log.i(TAG, "placing panel: " + RearController.place(this, displayId));
            } catch (Throwable t) {
                Log.w(TAG, "place failed", t);
            } finally {
                placing.set(false);
            }
        }, "panel-place").start();
    }

    private void applyReading(AgentState fetched) {
        tick++;

        // 1. The reading. Cheap, and the panel repaints itself from the listener.
        StateStore.publish(this, fetched);
        traceTick(fetched);

        if (!StateStore.enabled(this)) return;

        // 2. The panel. Placing it costs a few shell calls, so it is checked on a slower beat
        //    than the reading.
        int displayId = StateStore.displayId(this);
        if (displayId < 0) {
            displayId = RearController.findRearDisplay(this);
            if (displayId >= 0) StateStore.setDisplayId(this, displayId);
        }
        if (displayId < 0) return;

        // "Up" is judged from what the panel reports about itself, which is free, rather than
        // from a dumpsys on this thread. Whether the task ended up on the right display is
        // verified inside place(), which can afford the query.
        boolean panelUp = RearActivity.alive;
        boolean wanted = !panelUp;
        boolean due = System.currentTimeMillis() - lastPlaceAttempt > 30_000L;

        if (wanted && tick % 5 == 0 && due
                && Shell.available() && Shell.granted() && !placing.get()) {
            lastPlaceAttempt = System.currentTimeMillis();
            placeAsync(displayId);
        }

        if (!panelUp && tick % 10 == 0) {
            // Nothing on the back while the phone is unlocked and the panel is allowed: light
            // the display so the next placement lands on a lit panel rather than a dark one.
            wakeAsync(displayId);
        } else if (panelUp && System.currentTimeMillis() - lastWakeAttempt > 30_000L
                && !displayIsOn(displayId)) {
            // The panel can stay "resumed" while the rear display dozes into HyperOS's own
            // always-on layer: the activity is alive, yet the glass shows a wallpaper instead.
            // That is what "背屏掉了" looks like, and nothing else here would notice it.
            Log.i(TAG, "rear display is not on (state " + displayState(displayId) + "), waking it");
            wakeAsync(displayId);
        }
    }

    private String lastNotifStatus = "";
    private String lastAlertSig = "";
    private boolean wasDeveloping = false;
    private String lastTaskDetail = "";
    private String lastAgentsSummary = "";
    private int offlineStreak = 0;

    @Override
    public void onState(AgentState s) {
        final long nowSec = System.currentTimeMillis() / 1000L;
        if (s != null && s.ok) {
            offlineStreak = 0;
            if (s.quota.codexLimited && s.quota.codexResetsAtSec > nowSec + 5L) {
                QuotaRestoreReceiver.scheduleIfNeeded(this, "codex", s.quota.codexResetsAtSec);
            }
            if (s.quota.agLimited && s.quota.agResetsAtSec > nowSec + 5L) {
                QuotaRestoreReceiver.scheduleIfNeeded(this, "antigravity", s.quota.agResetsAtSec);
            }
            long schedCodex = StateStore.scheduledResetSec(this, "codex");
            if (schedCodex > 0L && nowSec >= schedCodex && !s.quota.codexLimited) {
                QuotaRestoreReceiver.triggerRestoredIfDue(this, "codex", schedCodex);
            }
            long schedAg = StateStore.scheduledResetSec(this, "antigravity");
            if (schedAg > 0L && nowSec >= schedAg && !s.quota.agLimited) {
                QuotaRestoreReceiver.triggerRestoredIfDue(this, "antigravity", schedAg);
            }
        }

        final String curStatus = (s != null && s.ok) ? s.status : "";
        final boolean isDev = AgentState.DEV.equals(curStatus);
        final boolean isSyntheticTest = s != null && "test".equals(s.origin);
        lastNotifStatus = curStatus;

        final String curAlertSig = (s != null && s.ok && s.alert.isActive()) ? s.alert.signature() : "";
        final boolean enterAlert = !curAlertSig.isEmpty() && !curAlertSig.equals(lastAlertSig);
        if (curAlertSig.isEmpty() && !lastAlertSig.isEmpty()) {
            HyperFocusNotification.clearAlert(this);
        }
        lastAlertSig = curAlertSig;

        if (!isSyntheticTest && isDev) {
            HyperFocusNotification.clearCompletedAndRestored(this);
        }

        // Always update foreground island silently (no forced lock-screen popup on normal work)
        updateNotification(s, false);

        if (!isSyntheticTest) {
            if (enterAlert) {
                if (!s.alert.isRateLimit()) {
                    HyperFocusNotification.notifyAlert(this, s);
                }
            } else if (wasDeveloping && s != null && s.ok && AgentState.IDLE.equals(curStatus) && !s.alert.isActive()) {
                String who = lastAgentsSummary.isEmpty() ? "Agent" : lastAgentsSummary;
                String task = AgentState.cleanTaskDetail(lastTaskDetail);
                String body = task.isEmpty() ? (who + " 已完成本轮开发任务") : (who + " 已完成「" + task + "」");
                HyperFocusNotification.notifyLockEvent(
                        this, "completed", who, "开发任务已完成", body, "✓ 完成", 0xFF10B981);
            } else if (wasDeveloping && (s == null || !s.ok)) {
                if (++offlineStreak == 2) {
                    String who = lastAgentsSummary.isEmpty() ? "Agent" : lastAgentsSummary;
                    HyperFocusNotification.notifyLockEvent(
                            this, "aborted", who, "项目运行突然停止",
                            who + " 连接意外中断，请前往电脑确认状态", "需排查", 0xFFF87171);
                }
            }

            if (s != null && s.ok) {
                wasDeveloping = isDev;
                if (isDev) {
                    if (!s.detail.trim().isEmpty()) lastTaskDetail = s.detail.trim();
                    String ag = s.agentsSummary();
                    if (!ag.isEmpty()) lastAgentsSummary = ag;
                }
            }
        }

        if (StateStore.reareyeEnabled(this) && RearEyeBridge.isInstalled(this)) {
            RearEyeBridge.push(this, s, enterAlert && !s.alert.isRateLimit(), false, null);
        }
        RearActivity.push(s);
    }

    private void updateNotification(AgentState s, boolean floatOnce) {
        updateNotificationStatic(this, s, floatOnce);
    }

    public static void updateNotificationStatic(Context ctx, AgentState s, boolean floatOnce) {
        try {
            HyperFocusNotification.createChannel(ctx);
            NotificationManager nm = (NotificationManager) ctx.getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTE_ID, HyperFocusNotification.build(ctx, s, showingGpu, floatOnce));
            }
        } catch (Throwable ignored) { }
    }

    @Override
    public void onDestroy() {
        stopped = true;
        watchdog.removeCallbacksAndMessages(null);
        running = false;
        StateStore.removeListener(this);
        RearEyeBridge.clear(this, null);
        if (loop != null) loop.interrupt();
        loop = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
