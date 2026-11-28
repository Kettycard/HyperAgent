package com.dsh.rearscreen.ui;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Icon;

import com.dsh.rearscreen.data.AgentState;
import com.dsh.rearscreen.data.StateStore;

import java.util.HashMap;
import java.util.Map;

/**
 * 像素小螃蟹统一绘制引擎（借鉴 Claude Code Clawd 经典像素造型）。
 * 同时用于：
 *  - 96x96 超级岛 / 锁屏通知徽章图标
 *  - 976x596 OLED 背屏 60fps/30fps 动态宠物主视觉
 */
public final class PixelCrabRenderer {

    public static final String MOOD_WORKING = "working";
    public static final String MOOD_IDLE = "idle";
    public static final String MOOD_APPROVAL = "approval";
    public static final String MOOD_STOPPED = "stopped";
    public static final String MOOD_COMPLETED = "completed";
    public static final String MOOD_QUOTA_LOW = "quota_low";
    public static final String MOOD_QUOTA_RESTORED = "quota_restored";

    private static final Map<String, Icon> ICON_CACHE = new HashMap<>();

    private PixelCrabRenderer() { }

    public static String resolveMood(AgentState s) {
        if (s == null || !s.ok) return MOOD_STOPPED;
        if (s.alert.isActive()) {
            if (s.alert.isApprovalOrQuestion()) return MOOD_APPROVAL;
            if (s.alert.isAborted()) return MOOD_STOPPED;
            if (s.alert.isRateLimit()) return MOOD_QUOTA_LOW;
        }
        if (AgentState.DEV.equals(s.status)) return MOOD_WORKING;
        if (s.quota.codexLimited) return MOOD_QUOTA_LOW;
        return MOOD_IDLE;
    }

    public static int accentForMood(String mood) {
        if (MOOD_WORKING.equals(mood)) return 0xFF34D399;
        if (MOOD_APPROVAL.equals(mood)) return 0xFFFBBF24;
        if (MOOD_STOPPED.equals(mood)) return 0xFFF87171;
        if (MOOD_COMPLETED.equals(mood)) return 0xFF10B981;
        if (MOOD_QUOTA_LOW.equals(mood)) return 0xFFFB7185;
        if (MOOD_QUOTA_RESTORED.equals(mood)) return 0xFF2DD4BF;
        return 0xFF60A5FA;
    }

    public static int secondaryForMood(String mood) {
        if (MOOD_WORKING.equals(mood)) return 0xFF38BDF8;
        if (MOOD_APPROVAL.equals(mood)) return 0xFFF97316;
        if (MOOD_STOPPED.equals(mood)) return 0xFFFB7185;
        if (MOOD_COMPLETED.equals(mood)) return 0xFF34D399;
        if (MOOD_QUOTA_LOW.equals(mood)) return 0xFFF59E0B;
        if (MOOD_QUOTA_RESTORED.equals(mood)) return 0xFF34D399;
        return 0xFF818CF8;
    }

    private static int[] skinPalette(String skin) {
        if (StateStore.SKIN_EMERALD.equals(skin)) {
            return new int[]{0xFF34D399, 0xFF059669, 0xFFA7F3D0, 0xFF2DD4BF};
        }
        if (StateStore.SKIN_AURORA.equals(skin)) {
            return new int[]{0xFF38BDF8, 0xFF8B5CF6, 0xFFC4B5FD, 0xFF60A5FA};
        }
        return new int[]{0xFFFF6B57, 0xFFE11D48, 0xFFFDBA74, 0xFFFB7185};
    }

    public static void drawCrab(
            Canvas c,
            float cx,
            float cy,
            float unit,
            String mood,
            String skin,
            float t,
            boolean mini
    ) {
        final int[] pal = skinPalette(skin);
        final int body1 = pal[0];
        final int body2 = pal[1];
        final int belly = pal[2];
        final int claw = pal[3];
        final int accent = accentForMood(mood);
        final int accent2 = secondaryForMood(mood);

        float bobY = 0f;
        float tiltDeg = 0f;
        if (mini) {
            if (MOOD_IDLE.equals(mood)) {
                bobY = unit * 0.35f;
            } else if (MOOD_APPROVAL.equals(mood)) {
                bobY = -unit * 0.3f;
            } else if (MOOD_STOPPED.equals(mood)) {
                tiltDeg = -7.5f;
            } else if (MOOD_QUOTA_LOW.equals(mood)) {
                bobY = unit * 0.45f;
            }
        } else {
            if (MOOD_WORKING.equals(mood)) {
                bobY = (float) Math.sin(t * 7.0) * unit * 0.35f;
            } else if (MOOD_IDLE.equals(mood)) {
                bobY = (float) Math.sin(t * 2.0) * unit * 0.25f + unit * 0.3f;
            } else if (MOOD_APPROVAL.equals(mood)) {
                bobY = -(float) Math.abs(Math.sin(t * 6.5)) * unit * 1.1f;
            } else if (MOOD_STOPPED.equals(mood)) {
                tiltDeg = (float) Math.sin(t * 14.0) * 5.2f;
            } else if (MOOD_COMPLETED.equals(mood) || MOOD_QUOTA_RESTORED.equals(mood)) {
                bobY = -(float) Math.abs(Math.sin(t * 5.2)) * unit * 1.25f;
            } else if (MOOD_QUOTA_LOW.equals(mood)) {
                bobY = unit * 0.65f + (float) Math.sin(t * 1.6) * unit * 0.12f;
            }
        }

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        c.save();
        c.translate(cx, cy + bobY);
        if (tiltDeg != 0f) c.rotate(tiltDeg);

        if (!mini) {
            p.setColor(0x60000000);
            RectF shadow = new RectF(-5.2f * unit, 3.7f * unit - bobY * 0.6f, 5.2f * unit, 5.5f * unit - bobY * 0.6f);
            c.drawOval(shadow, p);
        }

        // 6 legs (grouped in 4 pairs visible)
        float legWave = (!mini && MOOD_WORKING.equals(mood))
                ? (float) Math.sin(t * 10.0) * 0.45f
                : ((!mini && MOOD_COMPLETED.equals(mood)) ? (float) Math.sin(t * 8.0) * 0.4f : 0f);
        drawPx(c, p, unit, -4.5f, 2.2f + legWave, 1.2f, 1.8f, body2);
        drawPx(c, p, unit, -2.5f, 2.4f - legWave, 1.2f, 1.8f, body2);
        drawPx(c, p, unit, 1.3f, 2.4f + legWave, 1.2f, 1.8f, body2);
        drawPx(c, p, unit, 3.3f, 2.2f - legWave, 1.2f, 1.8f, body2);

        // Main shell body gradient
        p.setShader(new LinearGradient(0f, -3.5f * unit, 0f, 3.0f * unit, body1, body2, Shader.TileMode.CLAMP));
        c.drawRect(Math.round(-4.5f * unit), Math.round(-2.5f * unit), Math.round(4.5f * unit), Math.round(2.3f * unit), p);
        p.setShader(null);
        drawPx(c, p, unit, -3.5f, -3.5f, 7.0f, 1.2f, body1);
        drawPx(c, p, unit, -2.5f, 0.3f, 5.0f, 1.6f, belly);

        // Claws
        float leftClawY = -2.2f;
        float rightClawY = -2.2f;
        if (MOOD_WORKING.equals(mood)) {
            leftClawY = mini ? -2.6f : (-1.6f + (float) Math.sin(t * 14.0) * 0.9f);
            rightClawY = mini ? -0.8f : (-1.6f + (float) Math.cos(t * 14.0) * 0.9f);
        } else if (MOOD_APPROVAL.equals(mood)) {
            float wave = mini ? 0f : (float) Math.sin(t * 8.0) * 0.6f;
            leftClawY = -4.0f + wave;
            rightClawY = -4.0f + wave;
        } else if (MOOD_COMPLETED.equals(mood) || MOOD_QUOTA_RESTORED.equals(mood)) {
            float wave = mini ? 0f : (float) Math.sin(t * 8.0) * 0.6f;
            leftClawY = -4.2f + wave;
            rightClawY = -4.2f + wave;
        } else if (MOOD_STOPPED.equals(mood)) {
            leftClawY = mini ? -0.1f : -0.4f;
            rightClawY = mini ? 0.5f : 0.1f;
        } else if (MOOD_IDLE.equals(mood)) {
            leftClawY = -1.0f;
            rightClawY = -1.0f;
        } else if (MOOD_QUOTA_LOW.equals(mood)) {
            leftClawY = -0.2f;
            rightClawY = -0.2f;
        }
        drawPx(c, p, unit, -6.5f, leftClawY, 2.0f, 2.0f, claw);
        drawPx(c, p, unit, -6.5f, leftClawY - 1.0f, 0.9f, 1.0f, body1);
        drawPx(c, p, unit, -5.2f, leftClawY - 1.0f, 0.9f, 1.0f, body1);

        drawPx(c, p, unit, 4.5f, rightClawY, 2.0f, 2.0f, claw);
        drawPx(c, p, unit, 4.5f, rightClawY - 1.0f, 0.9f, 1.0f, body1);
        drawPx(c, p, unit, 5.8f, rightClawY - 1.0f, 0.9f, 1.0f, body1);

        // Eyes
        if (MOOD_IDLE.equals(mood)) {
            drawPx(c, p, unit, -2.7f, -1.1f, 1.7f, 0.75f, 0xFF0B0E14);
            drawPx(c, p, unit, 1.0f, -1.1f, 1.7f, 0.75f, 0xFF0B0E14);
        } else if (MOOD_QUOTA_LOW.equals(mood)) {
            drawPx(c, p, unit, -2.8f, -1.05f, 1.8f, 0.75f, 0xFF0B0E14);
            drawPx(c, p, unit, 1.0f, -1.05f, 1.8f, 0.75f, 0xFF0B0E14);
            drawPx(c, p, unit, -2.5f, -1.65f, 1.2f, 0.4f, 0xFFF59E0B);
            drawPx(c, p, unit, 1.3f, -1.65f, 1.2f, 0.4f, 0xFFF59E0B);
        } else if (MOOD_STOPPED.equals(mood)) {
            p.setColor(0xFF0B0E14);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(Math.max(2.0f, unit * 0.58f));
            c.drawLine(-2.7f * unit, -1.9f * unit, -1.1f * unit, -0.3f * unit, p);
            c.drawLine(-1.1f * unit, -1.9f * unit, -2.7f * unit, -0.3f * unit, p);
            c.drawLine(1.1f * unit, -1.9f * unit, 2.7f * unit, -0.3f * unit, p);
            c.drawLine(2.7f * unit, -1.9f * unit, 1.1f * unit, -0.3f * unit, p);
            p.setStyle(Paint.Style.FILL);
        } else if (MOOD_COMPLETED.equals(mood) || MOOD_QUOTA_RESTORED.equals(mood)) {
            p.setColor(0xFF0B0E14);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(Math.max(2.0f, unit * 0.58f));
            Path eyeL = new Path();
            eyeL.moveTo(-2.8f * unit, -0.55f * unit);
            eyeL.lineTo(-1.9f * unit, -1.85f * unit);
            eyeL.lineTo(-1.0f * unit, -0.55f * unit);
            c.drawPath(eyeL, p);
            Path eyeR = new Path();
            eyeR.moveTo(1.0f * unit, -0.55f * unit);
            eyeR.lineTo(1.9f * unit, -1.85f * unit);
            eyeR.lineTo(2.8f * unit, -0.55f * unit);
            c.drawPath(eyeR, p);
            p.setStyle(Paint.Style.FILL);
        } else {
            float blink = (!mini && Math.sin(t * 1.7) > 0.96) ? 0.3f : 1.0f;
            drawPx(c, p, unit, -2.6f, -2.05f, 1.6f, 1.75f * blink, 0xFF0B0E14);
            drawPx(c, p, unit, 1.0f, -2.05f, 1.6f, 1.75f * blink, 0xFF0B0E14);
            if (blink > 0.5f && unit >= 2.2f) {
                float hl = MOOD_APPROVAL.equals(mood) ? 0.85f : 0.65f;
                drawPx(c, p, unit, -2.4f, -1.9f, hl, hl, Color.WHITE);
                drawPx(c, p, unit, 1.2f, -1.9f, hl, hl, Color.WHITE);
            }
        }

        // High-contrast status props (rendered in both mini badge/tile and large rear-screen view)
        if (MOOD_WORKING.equals(mood)) {
            // 迷你机械键盘 + 发光键帽 + 顶部青绿/天蓝火花点
            drawPx(c, p, unit, -3.8f, 3.2f, 7.6f, 1.55f, 0xFF0F172A);
            drawPx(c, p, unit, -3.2f, 3.55f, 1.35f, 0.7f, accent);
            drawPx(c, p, unit, -1.3f, 3.55f, 1.35f, 0.7f, accent2);
            drawPx(c, p, unit, 0.6f, 3.55f, 1.35f, 0.7f, accent);
            drawPx(c, p, unit, 2.5f, 3.55f, 0.9f, 0.7f, 0xFFF8FAFC);

            drawPx(c, p, unit, 3.2f, -6.2f, 1.15f, 1.15f, accent);
            drawPx(c, p, unit, 4.9f, -5.0f, 0.95f, 0.95f, accent2);
        } else if (MOOD_IDLE.equals(mood)) {
            // 右上角高对比天蓝色像素 Z + 淡蓝小点
            drawPx(c, p, unit, 2.0f, -5.2f, 0.85f, 0.85f, 0xFF93C5FD);
            drawPx(c, p, unit, 3.4f, -6.6f, 2.8f, 0.75f, 0xFF38BDF8);
            drawPx(c, p, unit, 5.1f, -5.9f, 0.9f, 0.65f, 0xFF38BDF8);
            drawPx(c, p, unit, 4.25f, -5.3f, 0.9f, 0.65f, 0xFF38BDF8);
            drawPx(c, p, unit, 3.4f, -4.7f, 0.9f, 0.65f, 0xFF38BDF8);
            drawPx(c, p, unit, 3.4f, -4.2f, 2.8f, 0.75f, 0xFF38BDF8);
        } else if (MOOD_APPROVAL.equals(mood)) {
            // 右上角亮琥珀金警示牌 + 深黑粗叹号 !
            drawPx(c, p, unit, 3.2f, -7.0f, 3.6f, 3.8f, 0xFFD97706);
            drawPx(c, p, unit, 3.5f, -6.7f, 3.0f, 3.2f, 0xFFFBBF24);
            drawPx(c, p, unit, 4.6f, -6.2f, 0.85f, 1.55f, 0xFF111827);
            drawPx(c, p, unit, 4.6f, -4.3f, 0.85f, 0.65f, 0xFF111827);
        } else if (MOOD_STOPPED.equals(mood)) {
            // 右上角珊瑚红圆角警示块 + 纯白粗 ×
            p.setColor(0xFFEF4444);
            c.drawRoundRect(new RectF(3.2f * unit, -6.8f * unit, 6.8f * unit, -3.2f * unit),
                    0.8f * unit, 0.8f * unit, p);
            p.setColor(Color.WHITE);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(Math.max(1.8f, unit * 0.55f));
            c.drawLine(4.1f * unit, -5.9f * unit, 5.9f * unit, -4.1f * unit, p);
            c.drawLine(5.9f * unit, -5.9f * unit, 4.1f * unit, -4.1f * unit, p);
            p.setStyle(Paint.Style.FILL);
        } else if (MOOD_COMPLETED.equals(mood)) {
            // 右上角翡翠绿徽章 + 纯白粗对勾 ✓ + 左上小金星
            drawPx(c, p, unit, -5.8f, -6.2f, 1.0f, 1.0f, 0xFFFDE047);
            p.setColor(0xFF10B981);
            c.drawRoundRect(new RectF(3.2f * unit, -6.8f * unit, 6.8f * unit, -3.2f * unit),
                    0.8f * unit, 0.8f * unit, p);
            p.setColor(Color.WHITE);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(Math.max(1.9f, unit * 0.58f));
            Path chk = new Path();
            chk.moveTo(4.0f * unit, -5.0f * unit);
            chk.lineTo(4.75f * unit, -4.15f * unit);
            chk.lineTo(6.1f * unit, -5.85f * unit);
            c.drawPath(chk, p);
            p.setStyle(Paint.Style.FILL);
        } else if (MOOD_QUOTA_LOW.equals(mood)) {
            // 右上角大号亮金黄像素闪电 ⚡
            Path bolt = new Path();
            bolt.moveTo(5.3f * unit, -7.2f * unit);
            bolt.lineTo(3.2f * unit, -4.7f * unit);
            bolt.lineTo(4.7f * unit, -4.7f * unit);
            bolt.lineTo(4.1f * unit, -2.6f * unit);
            bolt.lineTo(6.6f * unit, -5.2f * unit);
            bolt.lineTo(5.0f * unit, -5.2f * unit);
            bolt.close();
            p.setColor(0xFFFACC15);
            c.drawPath(bolt, p);
            p.setColor(0xFFD97706);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeJoin(Paint.Join.MITER);
            p.setStrokeWidth(Math.max(1.2f, unit * 0.3f));
            c.drawPath(bolt, p);
            p.setStyle(Paint.Style.FILL);
            if (!mini) {
                p.setColor(0xFFF59E0B);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(2f, unit * 0.45f));
                Path cord = new Path();
                cord.moveTo(4.6f * unit, 1.2f * unit);
                cord.cubicTo(6.5f * unit, 1.2f * unit, 6.2f * unit, 3.5f * unit, 8.2f * unit, 3.5f * unit);
                c.drawPath(cord, p);
                p.setStyle(Paint.Style.FILL);
            }
        } else if (MOOD_QUOTA_RESTORED.equals(mood)) {
            // 右上角青碧 + 金色像素四角闪光星 ✦ + 左上小金星
            drawPx(c, p, unit, -5.8f, -6.2f, 1.0f, 1.0f, 0xFFFDE047);
            drawPx(c, p, unit, 4.55f, -7.2f, 0.9f, 3.8f, 0xFF2DD4BF);
            drawPx(c, p, unit, 3.0f, -5.75f, 3.9f, 0.9f, 0xFF2DD4BF);
            drawPx(c, p, unit, 4.1f, -6.2f, 1.7f, 1.7f, 0xFFFDE047);
            drawPx(c, p, unit, 4.6f, -5.7f, 0.75f, 0.75f, Color.WHITE);
        }

        c.restore();
    }

    private static void drawPx(Canvas c, Paint p, float unit, float gx, float gy, float w, float h, int color) {
        p.setColor(color);
        int l = Math.round(gx * unit);
        int t = Math.round(gy * unit);
        int r = l + Math.max(1, Math.round(w * unit));
        int b = t + Math.max(1, Math.round(h * unit));
        c.drawRect(l, t, r, b, p);
    }

    public static synchronized Icon createBadgeIcon(String mood, String skin, int ringPct, int accentColor) {
        String key = mood + "|" + skin;
        Icon cached = ICON_CACHE.get(key);
        if (cached != null) return cached;

        final int size = 96;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);

        // 无外框无圆环，透明背景居中放大绘制像素小螃蟹与状态道具
        drawCrab(c, size / 2f, size * 0.55f, size / 14.8f, mood, skin, 0.35f, true);

        Icon icon = Icon.createWithBitmap(bmp);
        if (ICON_CACHE.size() > 36) ICON_CACHE.clear();
        ICON_CACHE.put(key, icon);
        return icon;
    }

    /** 透明底无方框、居中放大的像素小螃蟹（用于焦点卡左侧主体图标） */
    public static Bitmap createRoundedTileBitmap(
            String mood, String skin, int accentColor, boolean darkMode, int sizePx) {
        final int size = Math.max(64, sizePx);
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);

        drawCrab(c, size / 2f, size * 0.55f, size / 14.8f, mood, skin, 0.35f, true);
        return bmp;
    }

    /** 12x180 竖向渐变发光条 */
    public static Bitmap createAccentBarBitmap(int colorStart, int colorEnd) {
        final int w = 12;
        final int h = 180;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0f, 0f, 0f, h, colorStart, colorEnd, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(0f, 0f, w, h), w / 2f, w / 2f, p);
        return bmp;
    }

    /** 600x18 圆角线性渐变进度条（charging && progress <= 0 时渲染 18% 暖色充电能量段） */
    public static Bitmap createProgressBarBitmap(
            int progress, int colorStart, int colorEnd, boolean darkMode, boolean charging) {
        final int w = 600;
        final int h = 18;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r = h / 2f;

        p.setColor(darkMode ? 0x22FFFFFF : 0x18000000);
        c.drawRoundRect(new RectF(0f, 0f, w, h), r, r, p);

        int eff = Math.max(0, Math.min(100, progress));
        if (charging && eff <= 0) {
            eff = 18;
        }
        if (eff > 0) {
            float fillW = Math.max(h, w * eff / 100f);
            p.setShader(new LinearGradient(0f, 0f, fillW, 0f, colorStart, colorEnd, Shader.TileMode.CLAMP));
            c.drawRoundRect(new RectF(0f, 0f, fillW, h), r, r, p);
            p.setShader(null);
        }
        return bmp;
    }

    /** 紧凑圆角状态胶囊（半透明主题底 + 高亮加粗文字） */
    public static Bitmap createPillBadgeBitmap(String text, int accentColor, boolean darkMode) {
        String label = (text == null || text.trim().isEmpty()) ? "就绪" : text.trim();
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setTextSize(32f);
        tp.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD));

        float padX = 28f;
        int h = 68;
        int w = Math.max(110, Math.round(tp.measureText(label) + padX * 2f));
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(Color.argb(darkMode ? 52 : 34,
                Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)));
        c.drawRoundRect(new RectF(0f, 0f, w, h), h / 2f, h / 2f, bg);

        bg.setStyle(Paint.Style.STROKE);
        bg.setStrokeWidth(2f);
        bg.setColor(Color.argb(darkMode ? 96 : 72,
                Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)));
        c.drawRoundRect(new RectF(1f, 1f, w - 1f, h - 1f), h / 2f, h / 2f, bg);

        tp.setColor(darkMode ? accentColor : darkenForLight(accentColor));
        tp.setTextAlign(Paint.Align.CENTER);
        float textY = h / 2f - (tp.ascent() + tp.descent()) / 2f;
        c.drawText(label, w / 2f, textY, tp);
        return bmp;
    }

    private static int darkenForLight(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[2] = Math.min(hsv[2], 0.72f);
        return Color.HSVToColor(Color.alpha(color), hsv);
    }
}
