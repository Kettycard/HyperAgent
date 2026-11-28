package com.dsh.rearscreen;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import com.dsh.rearscreen.data.AgentState;
import com.dsh.rearscreen.data.StateStore;
import com.dsh.rearscreen.ui.PixelCrabRenderer;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * What the back of the phone shows.
 *
 * A plain canvas view rather than a view hierarchy: the panel is one screen of a few words,
 * it is redrawn whenever a reading arrives, and it is killed and relaunched constantly — the
 * less it owns, the less there is to restore.
 *
 * The panel is 976x596 with the left 296 px behind the camera island, so every element is laid
 * out inside the part that can actually be seen.
 *
 * Design notes, since a rear screen is a strange medium:
 *  - It is OLED, so black pixels are off pixels: the background stays black and only thin
 *    shapes are lit.
 *  - It is read at arm's length, often at an angle, often while the phone lies face down.
 *    One word has to carry the message; everything else is supporting detail and is kept small.
 *  - "Is anything running?" is the question that can actually be answered, so that state gets
 *    motion; an idle panel stays perfectly still, which is what makes the motion mean something.
 *
 * The layout is a fixed grid, not a stack of centred lines (see the tokens below). Four bands —
 * the word, the counts, the task, the age — sit on the same baselines in every state, so the
 * panel never jumps when the reading changes, and only the amount of lit type changes with the
 * state's importance. The one piece of furniture is a lit seam along the camera island's edge:
 * it carries the state colour, and drawing it against the hardware is what gives the panel its
 * axis — which is why nothing else needs a frame, a divider or a centred column.
 */
public class RearActivity extends Activity {

    /** Read by the service's watchdog to tell "up" from "killed". */
    public static volatile boolean alive = false;

    /**
     * This panel's own task id, recorded as soon as we are created.
     *
     * It is the one identifier that is always correct: the shell helper needs a task id to ask
     * "where is this?" and to move it, and deriving it by scanning a task listing was the source
     * of a long run of wrong answers (the settings screen's task was matched instead, and the
     * listing itself omitted freshly started tasks).
     */
    public static volatile int taskId = -1;

    /** Sent by the settings screen when the panel is switched off. */
    public static final String ACTION_CLOSE = "com.dsh.rearscreen.CLOSE_REAR";

    /**
     * Pins one state on the panel for inspection from adb:
     *
     *   adb shell am broadcast -a com.dsh.rearscreen.PREVIEW --es kind developing -p com.dsh.rearscreen
     *   adb shell am broadcast -a com.dsh.rearscreen.PREVIEW --esn kind        -p com.dsh.rearscreen
     *
     * The four states are otherwise only reachable by driving a real agent, and the one that
     * needs the most care — the disconnected one — needs the PC side taken down to see. While a
     * state is pinned, live readings are ignored so a photograph can be taken without the poller
     * overwriting it; --esn kind (a null extra) returns the panel to live data.
     *
     * Broadcast by package: targeting -n com.dsh.rearscreen/.MainActivity does not deliver,
     * because that component resolves to the settings Activity and not to the receiver.
     */
    public static final String ACTION_PREVIEW = "com.dsh.rearscreen.PREVIEW";

    private static final CopyOnWriteArrayList<PanelView> PANELS = new CopyOnWriteArrayList<>();

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    // ── the grid, in the rear screen's own pixels (976 x 596) ──────────────────────────────
    private static final float DESIGN_H = 596f;
    /** Clear of the camera island (cutout is 296 px wide). */
    private static final float CONTENT_LEFT = 314f;
    private static final float CONTENT_RIGHT = 954f;

    private static final int COLOR_TEXT = 0xFFF4F6FB;
    private static final int COLOR_DIM = 0xFFB0B8C8;
    private static final int COLOR_FAINT = 0xFF70788A;
    private static final int COLOR_GREEN = 0xFF34D399;
    private static final int COLOR_BLUE = 0xFF3482FF;
    private static final int COLOR_CYAN = 0xFF38BDF8;
    private static final int COLOR_WARN = 0xFFFBBF24;
    private static final int COLOR_ERROR = 0xFFF87171;
    private static final int COLOR_ERROR_SOFT = 0xFFFCA5A5;

    private static final Typeface FACE_WORD = Typeface.create("sans-serif-black", Typeface.BOLD);
    private static final Typeface FACE_NUM = Typeface.create("sans-serif", Typeface.BOLD);
    private static final Typeface FACE_UNIT = Typeface.create("sans-serif-medium", Typeface.BOLD);
    private static final Typeface FACE_TEXT = Typeface.create("sans-serif", Typeface.NORMAL);

    private static final SimpleDateFormat TIME_FMT = new SimpleDateFormat("HH:mm", Locale.US);
    private static final SimpleDateFormat DATE_FMT = new SimpleDateFormat("MM月dd日 E", Locale.CHINA);

    /** Animation rhythm for the rear-screen pixel crab & fluid energy bars. */
    private static final long CYCLE_MS = 2400L;
    private static final long TICK_MS = 33L;

    // ── agent marks ───────────────────────────────────────────────────────────────────────
    private static final String[] MARK_ORDER = {"antigravity", "codex", "claude", "dsh"};

    /** Non-null while a state is pinned for inspection; see {@link #ACTION_PREVIEW}. */
    private static volatile String preview = null;

    /** Called from the poller thread; posts to the panels. */
    public static void push(final AgentState s) {
        if (preview != null) return;
        MAIN.post(() -> {
            for (PanelView v : PANELS) {
                try { v.set(s); } catch (Throwable ignored) { }
            }
        });
    }

    /** Pins {@code kind} (developing|idle|offline), or a null/empty kind to unpin. */
    public static void showPreview(String kind) {
        final String pin = kind == null || kind.trim().isEmpty() ? null : kind.trim();
        preview = pin;
        MAIN.post(() -> {
            for (PanelView v : PANELS) {
                try { v.setPreview(pin); } catch (Throwable ignored) { }
            }
        });
    }

    /**
     * A synthetic reading for {@link #ACTION_PREVIEW}: the shapes real sessions produce, with
     * counts that differ between states so the hierarchy can actually be checked.
     */
    private static AgentState previewState(String kind) {
        long now = System.currentTimeMillis();
        String origin = "http://192.0.2.23:8770/status.json";
        AgentState.PcMetrics pc = new AgentState.PcMetrics(
                true, "Mio", 24, 48, 15.4, 32.0,
                true, "RX 9070 GRE", 18, 5.3, 11.9, 42);
        switch (kind) {
            case "idle":
                return new AgentState(true, "", 0, AgentState.IDLE, null, "", now, now - 12_000L, origin, pc);
            case "offline":
                return new AgentState(false, "Connect timed out (192.0.2.23:8770)", 0, "", null,
                        "", 0L, now, origin);
            case "claude":
                return new AgentState(true, "", 2, AgentState.DEV, marks("claude"),
                        "fix-login-retry", now, now - 2_000L, origin, pc);
            case "codex":
                return new AgentState(true, "", 1, AgentState.DEV, marks("codex"),
                        "fix-login-retry", now, now - 2_000L, origin, pc);
            case "mixed":
                return new AgentState(true, "", 4, AgentState.DEV, marks("antigravity", "dsh", "claude", "codex"),
                        "fix-login-retry", now, now - 2_000L, origin, pc);
            default:
                return new AgentState(true, "", 2, AgentState.DEV, marks("antigravity", "dsh"),
                        "fix-login-retry", now, now - 2_000L, origin, pc);
        }
    }

    private static java.util.Set<String> marks(String... names) {
        return new java.util.LinkedHashSet<>(java.util.Arrays.asList(names));
    }

    private PanelView panel;

    /**
     * Fallback poller.
     *
     * The panel normally just listens: StatusService does the fetching, so one request serves
     * the panel and the settings screen. But a panel can outlive the service (it is a different
     * process state, and HyperOS kills them independently), and a panel that shows a stale
     * reading forever is worse than one that fetches its own. This only runs when the service
     * is not up, so the two never poll at once.
     */
    private final Runnable fallbackPoll = new Runnable() {
        @Override public void run() {
            if (StatusService.isRunning()) {
                MAIN.postDelayed(this, 10_000);
                return;
            }
            final String source = StateStore.source(RearActivity.this);
            new Thread(() -> {
                final AgentState s = com.dsh.rearscreen.data.StatusSource.fetch(source, 4000);
                MAIN.post(() -> {
                    StateStore.publish(RearActivity.this, s);
                    if (!isFinishing()) MAIN.postDelayed(fallbackPoll, Math.max(3, StateStore.intervalSec(RearActivity.this)) * 1000L);
                });
            }, "panel-fallback-poll").start();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Deliberately NOT FLAG_TURN_SCREEN_ON: placement starts this activity on the FRONT
        // display and moves the task afterwards, so a turn-on request lights the front screen —
        // the glass wakes up with the panel on it for the length of the move. The rear display is
        // lit explicitly by the placement instead (input -d <rear> KEYCODE_WAKEUP).
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
        taskId = getTaskId();
        panel = new PanelView(this);
        setContentView(panel);
        panel.set(StateStore.load(this));
        // Hidden and unpainted from the very first frame; see the guard below.
        applyHidden(true);

        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(closeReceiver, new android.content.IntentFilter(ACTION_CLOSE),
                    Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(closeReceiver, new android.content.IntentFilter(ACTION_CLOSE));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        alive = true;
        PANELS.add(panel);
        panel.attach();
        if (preview != null) panel.setPreview(preview);
        MAIN.removeCallbacks(fallbackPoll);
        MAIN.postDelayed(fallbackPoll, 300);
        guardTicks = 0;
        MAIN.removeCallbacks(displayGuard);
        MAIN.post(displayGuard);
    }

    /**
     * The panel must stay invisible and untouchable until it is really on the rear display.
     *
     * HyperOS will not start an activity straight onto the rear panel: the launcher there has a
     * whitelist a sideloaded app is not on, and `am start --display 1` is refused with result
     * code 102. Placement therefore starts the panel on the FRONT display and moves the task
     * afterwards. During that gap this activity used to sit full screen on top of the lock
     * screen, with FLAG_SHOW_WHEN_LOCKED and a live touch surface, so the phone looked frozen:
     * the panel covered the top of the front screen and swallowed every tap. When the move
     * failed, it stayed there.
     *
     * So the window now starts transparent and non-interactive and only becomes real once the
     * display it sits on matches the configured rear display. The tick limit exists so a
     * placement that never lands leaves instead of loitering invisibly over the front screen.
     */
    private static final long GUARD_INTERVAL_MS = 150;
    private static final int GUARD_MAX_TICKS = 80;   // ~12 s, past place() own wait
    /** While on the rear display the check keeps running at this pace, so a move back is caught. */
    private static final long GUARD_VISIBLE_INTERVAL_MS = 500;
    private int guardTicks = 0;

    private void applyHidden(boolean hidden) {
        // The window-level alpha is what the guard uses, but it takes a window-manager round trip
        // to land and the first buffer can beat it. Painting is switched off here as well, so a
        // frame that slips through that gap is empty rather than a black card on the front screen.
        if (panel != null) panel.setPaintable(!hidden);
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.alpha = hidden ? 0f : 1f;
            if (hidden) {
                lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            } else {
                lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            }
            getWindow().setAttributes(lp);
        } catch (Throwable ignored) {
            // A window that is already gone is not worth failing a redraw over.
        }
    }

    private final Runnable displayGuard = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;

            // No rear display chosen (yet) counts as "not on target": this activity would be on
            // the MAIN screen, where a full-screen black card that eats every tap once froze the
            // phone. An unplaced panel must never be what the display shows.
            final int target = StateStore.displayId(RearActivity.this);
            final Display d = getDisplay();
            final int here = d == null ? android.view.Display.DEFAULT_DISPLAY : d.getDisplayId();
            final boolean onTarget = target > android.view.Display.DEFAULT_DISPLAY && here == target;

            if (onTarget) {
                guardTicks = 0;
                applyHidden(false);
                // Keep ticking. A task can be reparented back to the front display — placement
                // does exactly that on the way in — and a window that was already visible on the
                // rear must not stay painted on the front when that happens.
                MAIN.postDelayed(this, GUARD_VISIBLE_INTERVAL_MS);
                return;
            }

            applyHidden(true);
            if (++guardTicks > GUARD_MAX_TICKS) {
                // Never landed: leave rather than loiter invisibly over the front screen.
                finish();
                return;
            }
            MAIN.postDelayed(this, GUARD_INTERVAL_MS);
        }
    };

    @Override
    protected void onPause() {
        MAIN.removeCallbacks(displayGuard);
        alive = false;
        PANELS.remove(panel);
        panel.detach();
        MAIN.removeCallbacks(fallbackPoll);
        super.onPause();
    }

    private final android.content.BroadcastReceiver closeReceiver =
            new android.content.BroadcastReceiver() {
                @Override public void onReceive(Context c, android.content.Intent i) {
                    finishAndRemoveTask();
                }
            };

    @Override
    protected void onDestroy() {
        if (getTaskId() == taskId) taskId = -1;
        try { unregisterReceiver(closeReceiver); } catch (Throwable ignored) { }
        super.onDestroy();
    }

    private final class PanelView extends View implements StateStore.Listener {

        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final GestureDetector gestures;

        private AgentState state = AgentState.offline("还没取过");
        private int pageIndex = 0; // 0 = Pixel Crab Pet Page, 1 = Multi-color Quota Energy Page
        private float animSec = 0f;
        private boolean ticking;
        private long tickEpoch;

        private final Runnable ticker = new Runnable() {
            @Override public void run() {
                if (!ticking) return;
                long since = android.os.SystemClock.uptimeMillis() - tickEpoch;
                animSec = since / 1000f;
                invalidate();
                postDelayed(this, TICK_MS);
            }
        };

        /** False until the guard has confirmed this window is really on the rear display. */
        private boolean paintable;

        PanelView(Context ctx) {
            super(ctx);
            // Transparent, not black: this view is created while the activity is still on the
            // front display, and its black background is exactly what must never be painted there.
            setBackgroundColor(Color.TRANSPARENT);
            gestures = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                    if (Math.abs(vx) > Math.abs(vy) && Math.abs(vx) > 200f) {
                        pageIndex = (pageIndex == 0) ? 1 : 0;
                        invalidate();
                        return true;
                    }
                    return false;
                }
                @Override public boolean onSingleTapUp(MotionEvent e) {
                    pageIndex = (pageIndex == 0) ? 1 : 0;
                    invalidate();
                    StatusService.start(getContext());
                    return true;
                }
            });
        }

        void set(AgentState s) {
            if (preview != null) return;   // a pinned state wins until it is cleared
            apply(s);
        }

        /** Shows a pinned state, or the live reading when {@code kind} is null. */
        void setPreview(String kind) {
            apply(kind == null ? StateStore.current() : previewState(kind));
        }

        private void apply(AgentState s) {
            this.state = s;
            updateTickerState();
            invalidate();
        }

        private void updateTickerState() {
            final boolean wantTick = paintable;
            if (wantTick && !ticking) {
                ticking = true;
                tickEpoch = android.os.SystemClock.uptimeMillis();
                post(ticker);
            } else if (!wantTick && ticking) {
                ticking = false;
                removeCallbacks(ticker);
            }
        }

        void attach() {
            StateStore.addListener(this);
            updateTickerState();
            invalidate();
        }
        void detach() {
            StateStore.removeListener(this);
            ticking = false;
            removeCallbacks(ticker);
        }

        @Override public void onState(AgentState s) {
            if (Looper.myLooper() == Looper.getMainLooper()) set(s);
            else MAIN.post(() -> set(s));
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            gestures.onTouchEvent(e);
            return true;
        }

        /** Paints only when the panel is known to be on the rear display; see {@link #applyHidden}. */
        void setPaintable(boolean value) {
            if (paintable == value) return;
            paintable = value;
            setBackgroundColor(value ? Color.BLACK : Color.TRANSPARENT);
            updateTickerState();
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            if (!paintable) return;
            final int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;

            final float k = h / DESIGN_H;
            final float left = 310f * k;
            final float right = Math.min(w - 20f * k, 956f * k);

            c.drawColor(Color.BLACK);
            if (pageIndex == 0) {
                drawPetPage(c, k, h, left, right);
            } else {
                drawQuotaEnergyPage(c, k, h, left, right);
            }
        }

        private void drawPetPage(Canvas c, float k, int h, float left, float right) {
            final String mood = PixelCrabRenderer.resolveMood(state);
            final String skin = StateStore.petSkin(getContext());
            final int accent = PixelCrabRenderer.accentForMood(mood);
            final int accent2 = PixelCrabRenderer.secondaryForMood(mood);
            final float visW = right - left;

            // Radial ambient glow behind the pixel crab
            float gx = left + visW * 0.34f;
            float gy = h * 0.50f;
            float gr = 320f * k;
            float pulse = 0.78f + 0.22f * (float) Math.sin(animSec * 2.5);
            int c0 = Color.argb(Math.round(72 * pulse), Color.red(accent), Color.green(accent), Color.blue(accent));
            int c1 = Color.argb(34, Color.red(accent2), Color.green(accent2), Color.blue(accent2));
            p.setShader(new RadialGradient(gx, gy, gr, new int[]{c0, c1, 0x00000000},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(gx, gy, gr, p);
            p.setShader(null);

            // Neon vertical seam along the camera island edge
            p.setShader(new LinearGradient(0f, 40f * k, 0f, h - 40f * k,
                    new int[]{0x00000000, accent, accent2, 0x00000000},
                    new float[]{0f, 0.35f, 0.65f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(298f * k, 40f * k, 303f * k, h - 40f * k, p);
            p.setShader(null);

            // Particle effects per mood
            drawMoodParticles(c, k, h, left, visW, mood, accent, accent2);

            // Approval pulsing ring
            if (PixelCrabRenderer.MOOD_APPROVAL.equals(mood)) {
                float ringR = (110f + ((animSec * 90f) % 110f)) * k;
                float ringAlpha = 1f - ((animSec * 90f) % 110f) / 110f;
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(4f * k);
                p.setColor(Color.argb(Math.round(255 * ringAlpha), 251, 191, 36));
                c.drawCircle(left + 195f * k, 298f * k, ringR, p);
                p.setStyle(Paint.Style.FILL);
            }

            // Large animated pixel crab
            PixelCrabRenderer.drawCrab(c, left + 195f * k, 315f * k, 22f * k, mood, skin, animSec, false);

            // Minimal right-hand typography: 1 pill + 1 big word + 1 short subline
            final float textX = left + 385f * k;
            final String tag = moodTag(mood);
            final String bigWord = moodBigWord(mood);
            final String subLine = moodSubLine(mood);

            r.set(textX, 185f * k, Math.min(right, textX + 225f * k), 233f * k);
            p.setColor(Color.argb(52, Color.red(accent), Color.green(accent), Color.blue(accent)));
            c.drawRoundRect(r, 24f * k, 24f * k, p);
            p.setColor(accent);
            c.drawCircle(textX + 26f * k, 209f * k, 7f * k, p);

            p.setTypeface(FACE_UNIT);
            p.setTextSize(24f * k);
            p.setTextAlign(Paint.Align.LEFT);
            p.setColor(0xFFF8FAFC);
            c.drawText(fit(tag, Math.max(80f * k, right - textX - 54f * k)), textX + 46f * k, 218f * k, p);

            p.setTypeface(FACE_WORD);
            p.setTextSize(72f * k);
            p.setColor(Color.WHITE);
            float maxWordW = Math.max(100f * k, right - textX);
            if (p.measureText(bigWord) > maxWordW) {
                p.setTextSize(72f * k * maxWordW / p.measureText(bigWord));
            }
            c.drawText(bigWord, textX, 322f * k, p);

            p.setTypeface(FACE_UNIT);
            p.setTextSize(28f * k);
            p.setColor(accent);
            c.drawText(fit(subLine, maxWordW), textX, 386f * k, p);

            drawPageDots(c, k, h, left, visW, 0);
        }

        private void drawMoodParticles(Canvas c, float k, int h, float left, float visW,
                                       String mood, int accent, int accent2) {
            final int[] palette = {0xFF34D399, 0xFF38BDF8, 0xFFFBBF24, 0xFFFB7185, 0xFFA78BFA};
            for (int i = 0; i < 20; i++) {
                float seed = i * 1.37f;
                float sp = 0.4f + (i % 5) * 0.18f;
                float ph = (animSec * sp + seed) % 1.0f;
                if (PixelCrabRenderer.MOOD_WORKING.equals(mood)) {
                    float px = left + (110f + (float) Math.sin(seed * 7f + ph * 4f) * 110f) * k;
                    float py = (360f - ph * 220f) * k;
                    int col = palette[i % palette.length];
                    p.setColor(Color.argb(Math.round((1f - ph) * 230f), Color.red(col), Color.green(col), Color.blue(col)));
                    c.drawRect(px, py, px + 8f * k, py + 8f * k, p);
                } else if (PixelCrabRenderer.MOOD_COMPLETED.equals(mood)
                        || PixelCrabRenderer.MOOD_QUOTA_RESTORED.equals(mood)) {
                    float px = left + 30f * k + ((i * 73) % 100) / 100f * (visW - 60f * k)
                            + (float) Math.sin(animSec * 3f + seed) * 18f * k;
                    float py = (((i * 41) % 100) / 100f + animSec * sp * 0.6f) % 1.0f * h;
                    p.setColor(palette[i % palette.length]);
                    c.save();
                    c.translate(px, py);
                    c.rotate((animSec * 180f + i * 25f) % 360f);
                    c.drawRect(-6f * k, -3f * k, 6f * k, 3f * k, p);
                    c.restore();
                } else if (PixelCrabRenderer.MOOD_IDLE.equals(mood) && i < 4) {
                    float zx = left + (240f + ph * 70f) * k;
                    float zy = (210f - ph * 110f) * k;
                    p.setColor(Color.argb(Math.round((1f - ph) * 230f), 147, 197, 253));
                    p.setTypeface(FACE_UNIT);
                    p.setTextSize((22f + ph * 14f) * k);
                    p.setTextAlign(Paint.Align.LEFT);
                    c.drawText("Z", zx, zy, p);
                } else if (PixelCrabRenderer.MOOD_STOPPED.equals(mood) && i < 10) {
                    float sx = left + (190f + (float) Math.cos(seed * 5f) * (40f + ph * 90f)) * k;
                    float sy = (240f + (float) Math.sin(seed * 5f) * (30f + ph * 80f)) * k;
                    p.setColor(Color.argb(Math.round((1f - ph) * 230f), 248, 113, 113));
                    c.drawCircle(sx, sy, 5f * k, p);
                }
            }
        }

        private void drawQuotaEnergyPage(Canvas c, float k, int h, float left, float right) {
            final float visW = right - left;
            final String mood = PixelCrabRenderer.resolveMood(state);
            final String skin = StateStore.petSkin(getContext());
            final AgentState.QuotaInfo q = state.quota;

            // Header bar with mini pixel crab + reset pill
            PixelCrabRenderer.drawCrab(c, left + 36f * k, 56f * k, 4.8f * k, mood, skin, animSec, true);
            p.setTypeface(FACE_UNIT);
            p.setTextSize(30f * k);
            p.setTextAlign(Paint.Align.LEFT);
            p.setColor(Color.WHITE);
            c.drawText("AI 能量仓", left + 84f * k, 66f * k, p);

            String cxReset = AgentState.QuotaInfo.formatResetClock(q.codexResetsAtSec);
            String pillLabel = !state.ok ? "离线" : (cxReset.isEmpty() ? "5H 窗口" : (cxReset + " 恢复"));
            boolean charging = !state.ok || q.codexLimited || q.codexRemainingPct == 0;
            r.set(right - 180f * k, 32f * k, right, 76f * k);
            p.setColor(charging ? 0x38FB7185 : 0x2E38BDF8);
            c.drawRoundRect(r, 22f * k, 22f * k, p);
            p.setTextSize(22f * k);
            p.setTextAlign(Paint.Align.CENTER);
            p.setColor(charging ? 0xFFFDA4AF : 0xFF7DD3FC);
            c.drawText(pillLabel, right - 90f * k, 62f * k, p);

            // Top Card: Codex Fluid Energy Bar
            float cTop = 104f * k, cBot = 314f * k;
            r.set(left, cTop, right, cBot);
            p.setShader(new LinearGradient(left, cTop, right, cBot, 0xFF141B29, 0xFF0E131E, Shader.TileMode.CLAMP));
            c.drawRoundRect(r, 30f * k, 30f * k, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2f * k);
            p.setColor(0x20FFFFFF);
            c.drawRoundRect(r, 30f * k, 30f * k, p);
            p.setStyle(Paint.Style.FILL);

            p.setTextAlign(Paint.Align.LEFT);
            p.setTypeface(FACE_UNIT);
            p.setTextSize(24f * k);
            p.setColor(0xFF94A3B8);
            c.drawText("CODEX · 5H", left + 28f * k, cTop + 48f * k, p);
            p.setTypeface(FACE_TEXT);
            p.setTextSize(22f * k);
            p.setColor(0xFF64748B);
            c.drawText("周用 " + q.codexWeeklyUsedPct + "%", left + 28f * k, cTop + 84f * k, p);

            int rem = (!state.ok || !q.hasCodex) ? 0 : (q.codexLimited ? 0 : q.codexRemainingPct);
            p.setTextAlign(Paint.Align.RIGHT);
            p.setTypeface(FACE_WORD);
            p.setTextSize(54f * k);
            p.setColor(!state.ok ? COLOR_ERROR : (rem == 0 ? 0xFFFB7185 : (rem <= 20 ? COLOR_WARN : Color.WHITE)));
            c.drawText(!state.ok ? "离线" : (rem == 0 ? "充电中" : (rem + "%")), right - 28f * k, cTop + 82f * k, p);

            // Fluid progress track
            float barX = left + 28f * k, barY = cTop + 116f * k, barW = visW - 56f * k, barH = 56f * k;
            r.set(barX, barY, barX + barW, barY + barH);
            p.setColor(0x16FFFFFF);
            c.drawRoundRect(r, 28f * k, 28f * k, p);

            if (rem > 0) {
                float fillW = Math.max(barH, barW * rem / 100f);
                int g0 = rem <= 20 ? 0xFFFB7185 : 0xFF10B981;
                int g1 = rem <= 20 ? 0xFFF59E0B : 0xFF38BDF8;
                r.set(barX, barY, barX + fillW, barY + barH);
                p.setShader(new LinearGradient(barX, barY, barX + barW, barY, g0, g1, Shader.TileMode.CLAMP));
                c.drawRoundRect(r, 28f * k, 28f * k, p);
                p.setShader(null);

                // Animated shimmer
                c.save();
                Path clip = new Path();
                clip.addRoundRect(r, 28f * k, 28f * k, Path.Direction.CW);
                c.clipPath(clip);
                float sx = barX + ((animSec * 160f * k) % (fillW + 80f * k)) - 40f * k;
                p.setShader(new LinearGradient(sx, 0f, sx + 60f * k, 0f,
                        new int[]{0x00FFFFFF, 0x52FFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                c.drawRect(sx, barY, sx + 60f * k, barY + barH, p);
                p.setShader(null);
                c.restore();
            } else {
                float cw = Math.max(48f * k, (animSec * 220f * k) % barW);
                r.set(barX, barY, barX + cw, barY + barH);
                p.setShader(new LinearGradient(barX, 0f, barX + barW, 0f, 0x2EFB7185, 0x62F59E0B, Shader.TileMode.CLAMP));
                c.drawRoundRect(r, 28f * k, 28f * k, p);
                p.setShader(null);
            }

            // Bottom Card: Codex 7D Weekly Quota Ring
            int wkRem = (!state.ok || !q.hasCodex) ? 0 : Math.max(0, Math.min(100, 100 - q.codexWeeklyUsedPct));
            boolean wkWarn = !state.ok || wkRem <= 15;
            float aTop = 334f * k, aBot = 532f * k;
            r.set(left, aTop, right, aBot);
            p.setShader(new LinearGradient(left, aTop, right, aBot,
                    wkWarn ? 0xFF27141D : 0xFF15192B, 0xFF0E111B, Shader.TileMode.CLAMP));
            c.drawRoundRect(r, 30f * k, 30f * k, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2f * k);
            p.setColor(wkWarn ? 0x58FB7185 : 0x588B5CF6);
            c.drawRoundRect(r, 30f * k, 30f * k, p);
            p.setStyle(Paint.Style.FILL);

            float ringCx = left + 92f * k, ringCy = (aTop + aBot) / 2f, ringR = 54f * k;
            r.set(ringCx - ringR, ringCy - ringR, ringCx + ringR, ringCy + ringR);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(14f * k);
            p.setColor(0x1AFFFFFF);
            c.drawCircle(ringCx, ringCy, ringR, p);

            p.setShader(new LinearGradient(ringCx - ringR, ringCy - ringR, ringCx + ringR, ringCy + ringR,
                    wkWarn ? 0xFFF43F5E : 0xFF38BDF8, wkWarn ? 0xFFFB923C : 0xFFA855F7, Shader.TileMode.CLAMP));
            float sweep = (!state.ok || !q.hasCodex) ? 36f : Math.max(18f, 360f * wkRem / 100f);
            c.drawArc(r, -90f, sweep, false, p);
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);

            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(FACE_UNIT);
            p.setTextSize(26f * k);
            p.setColor(Color.WHITE);
            c.drawText(!state.ok ? "离线" : (q.hasCodex ? (wkRem + "%") : "--"), ringCx, ringCy + 9f * k, p);

            p.setTextAlign(Paint.Align.LEFT);
            p.setTypeface(FACE_UNIT);
            p.setTextSize(24f * k);
            p.setColor(0xFFA78BFA);
            String planTag = q.codexPlan.isEmpty() ? "CODEX · 7D 周额度" : ("CODEX " + q.codexPlan.toUpperCase(java.util.Locale.ROOT) + " · 7D");
            c.drawText(planTag, left + 176f * k, aTop + 68f * k, p);

            String wkBig = !state.ok ? "离线"
                    : (!q.hasCodex ? "待同步" : ("周已用 " + q.codexWeeklyUsedPct + "%"));
            p.setTypeface(FACE_WORD);
            p.setTextSize(42f * k);
            p.setColor(wkWarn ? 0xFFFDA4AF : Color.WHITE);
            c.drawText(fit(wkBig, Math.max(100f * k, right - (left + 176f * k) - 16f * k)),
                    left + 176f * k, aTop + 132f * k, p);

            drawPageDots(c, k, h, left, visW, 1);
        }

        private void drawPageDots(Canvas c, float k, int h, float left, float visW, int activeIdx) {
            float mid = left + visW / 2f;
            float y = h - 26f * k;
            p.setColor(activeIdx == 0 ? Color.WHITE : 0x48FFFFFF);
            c.drawCircle(mid - 14f * k, y, activeIdx == 0 ? 6f * k : 5f * k, p);
            p.setColor(activeIdx == 1 ? Color.WHITE : 0x48FFFFFF);
            c.drawCircle(mid + 14f * k, y, activeIdx == 1 ? 6f * k : 5f * k, p);
        }

        private String moodTag(String mood) {
            if (PixelCrabRenderer.MOOD_APPROVAL.equals(mood)) return "需确认";
            if (PixelCrabRenderer.MOOD_STOPPED.equals(mood)) return state.ok ? "异常停止" : "离线";
            if (PixelCrabRenderer.MOOD_QUOTA_LOW.equals(mood)) return "等待恢复";
            if (PixelCrabRenderer.MOOD_QUOTA_RESTORED.equals(mood)) return "可继续";
            if (PixelCrabRenderer.MOOD_COMPLETED.equals(mood)) return "已完成";
            if (PixelCrabRenderer.MOOD_WORKING.equals(mood)) {
                String ag = state.agentsSummary();
                return ag.isEmpty() ? "开发中" : ag;
            }
            return "待命";
        }

        private String moodBigWord(String mood) {
            if (PixelCrabRenderer.MOOD_APPROVAL.equals(mood)) return "等你批";
            if (PixelCrabRenderer.MOOD_STOPPED.equals(mood)) return state.ok ? "断了！" : "未连接";
            if (PixelCrabRenderer.MOOD_QUOTA_LOW.equals(mood)) return "充电中";
            if (PixelCrabRenderer.MOOD_QUOTA_RESTORED.equals(mood)) return "满血了";
            if (PixelCrabRenderer.MOOD_COMPLETED.equals(mood)) return "搞定啦";
            if (PixelCrabRenderer.MOOD_WORKING.equals(mood)) return "开发中";
            return "打盹中";
        }

        private String moodSubLine(String mood) {
            if (!state.ok) return "轻点重试";
            if (PixelCrabRenderer.MOOD_APPROVAL.equals(mood)) return "请回电脑确认";
            if (PixelCrabRenderer.MOOD_STOPPED.equals(mood)) return "请排查报错";
            if (PixelCrabRenderer.MOOD_QUOTA_LOW.equals(mood)) {
                String rst = AgentState.QuotaInfo.formatResetClock(state.quota.codexResetsAtSec);
                return rst.isEmpty() ? "额度已满" : (rst + " 恢复");
            }
            if (state.quota.hasCodex) return "Codex 剩 " + state.quota.codexRemainingPct + "%";
            return "随时待命";
        }

        private String fit(String text, float maxWidth) {
            if (text == null) return "";
            if (maxWidth <= 0f) return "";
            if (p.measureText(text) <= maxWidth) return text;
            int n = text.length();
            while (n > 1 && p.measureText(text.substring(0, n) + "…") > maxWidth) n--;
            return text.substring(0, n) + "…";
        }
    }
}
