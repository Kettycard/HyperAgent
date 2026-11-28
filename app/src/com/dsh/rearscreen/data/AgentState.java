package com.dsh.rearscreen.data;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * One reading of what the coding agents on the PC are doing.
 *
 * Wire format (the shape the community status daemons publish):
 * {"active":1,"status":"developing","detail":"...","updated":"2026-10-18T19:46:35+08:00"}
 * status: developing | idle
 *
 * There used to be a third state, "waiting for a human". It is gone on purpose: nothing on
 * this PC can tell "the agent finished its turn" apart from "the agent stopped to ask
 * something", and every attempt to guess produced 等你回答 on a desk where nothing was
 * running. Anything that is not developing is idle.
 */
public final class AgentState {

    public static final String DEV = "developing";
    public static final String IDLE = "idle";

    /** Alert payload when an agent needs approval/question answer or hits a quota/rate limit. */
    public static final class AlertInfo {
        public static final AlertInfo EMPTY = new AlertInfo("", "", "", "", 0L);

        public final String type;       // approval | question | rate_limit | ""
        public final String agent;      // codex | antigravity | ...
        public final String title;
        public final String message;
        public final long resetAtSec;

        public AlertInfo(String type, String agent, String title, String message, long resetAtSec) {
            this.type = type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
            this.agent = agent == null ? "" : agent.trim().toLowerCase(Locale.ROOT);
            this.title = title == null ? "" : title.trim();
            this.message = message == null ? "" : message.trim();
            this.resetAtSec = Math.max(0L, resetAtSec);
        }

        public boolean isActive() {
            return !type.isEmpty();
        }

        public boolean isRateLimit() {
            return "rate_limit".equals(type);
        }

        public boolean isApprovalOrQuestion() {
            return "approval".equals(type) || "question".equals(type);
        }

        public boolean isAborted() {
            return "aborted".equals(type);
        }

        public String signature() {
            if (!isActive()) return "";
            return type + "|" + agent + "|" + title + "|" + message + "|" + resetAtSec;
        }

        public static AlertInfo fromJson(JSONObject o) {
            if (o == null) return EMPTY;
            String t = o.optString("type", "").trim();
            if (t.isEmpty()) return EMPTY;
            return new AlertInfo(
                    t,
                    o.optString("agent", ""),
                    o.optString("title", ""),
                    o.optString("message", ""),
                    o.optLong("reset_at", 0L)
            );
        }
    }

    /** Quota & reset-time snapshot for Codex and Antigravity. */
    public static final class QuotaInfo {
        public static final QuotaInfo EMPTY = new QuotaInfo(
                false, 0, 100, 0L, 0, "", false,
                false, false, 0L, "正常可用");

        public final boolean hasCodex;
        public final int codexUsedPct;
        public final int codexRemainingPct;
        public final long codexResetsAtSec;
        public final int codexWeeklyUsedPct;
        public final String codexPlan;
        public final boolean codexLimited;

        public final boolean hasAg;
        public final boolean agLimited;
        public final long agResetsAtSec;
        public final String agStatusText;

        public QuotaInfo(boolean hasCodex, int codexUsedPct, int codexRemainingPct, long codexResetsAtSec,
                         int codexWeeklyUsedPct, String codexPlan, boolean codexLimited,
                         boolean hasAg, boolean agLimited, long agResetsAtSec, String agStatusText) {
            this.hasCodex = hasCodex;
            this.codexUsedPct = Math.max(0, Math.min(100, codexUsedPct));
            this.codexRemainingPct = Math.max(0, Math.min(100, codexRemainingPct));
            this.codexResetsAtSec = Math.max(0L, codexResetsAtSec);
            this.codexWeeklyUsedPct = Math.max(0, Math.min(100, codexWeeklyUsedPct));
            this.codexPlan = codexPlan == null ? "" : codexPlan.trim();
            this.codexLimited = codexLimited;
            this.hasAg = hasAg;
            this.agLimited = agLimited;
            this.agResetsAtSec = Math.max(0L, agResetsAtSec);
            this.agStatusText = agStatusText == null ? "" : agStatusText.trim();
        }

        public static QuotaInfo fromJson(JSONObject o) {
            if (o == null) return EMPTY;
            JSONObject cx = o.optJSONObject("codex");
            JSONObject ag = o.optJSONObject("antigravity");
            boolean hasCx = cx != null && cx.optBoolean("available", false);
            int cxUsed = cx == null ? 0 : cx.optInt("used_percent", 0);
            int cxRem = cx == null ? 100 : cx.optInt("remaining_percent", Math.max(0, 100 - cxUsed));
            long cxReset = cx == null ? 0L : cx.optLong("resets_at", 0L);
            int cxWeekly = cx == null ? 0 : cx.optInt("weekly_used_percent", 0);
            String cxPlan = cx == null ? "" : cx.optString("plan", "");
            boolean cxLim = cx != null && cx.optBoolean("limited", false);

            boolean hasAg = ag != null && ag.optBoolean("available", false);
            boolean agLim = ag != null && ag.optBoolean("limited", false);
            long agReset = ag == null ? 0L : ag.optLong("resets_at", 0L);
            String agTxt = ag == null ? "正常可用" : ag.optString("status_text", agLim ? "已受限" : "正常可用");

            return new QuotaInfo(hasCx, cxUsed, cxRem, cxReset, cxWeekly, cxPlan, cxLim,
                    hasAg, agLim, agReset, agTxt);
        }

        public static String formatResetClock(long epochSec) {
            if (epochSec <= 0L) return "";
            long ms = epochSec * 1000L;
            long now = System.currentTimeMillis();
            if (ms - now > 18L * 3600_000L) {
                return new SimpleDateFormat("MM/dd HH:mm", Locale.US).format(new Date(ms));
            }
            return new SimpleDateFormat("HH:mm", Locale.US).format(new Date(ms));
        }
    }

    /** Snapshot of the PC's CPU, memory, and GPU metrics. */
    public static final class PcMetrics {
        public static final PcMetrics EMPTY = new PcMetrics(
                false, "", 0, 0, 0.0, 0.0, false, "", 0, 0.0, 0.0, -1);

        public final boolean hasPc;
        public final String host;
        public final int cpuPercent;
        public final int memPercent;
        public final double memUsedGb;
        public final double memTotalGb;
        public final boolean gpuAvailable;
        public final String gpuName;
        public final int gpuPercent;
        public final double vramUsedGb;
        public final double vramTotalGb;
        public final int gpuTempC;

        public PcMetrics(boolean hasPc, String host, int cpuPercent, int memPercent,
                         double memUsedGb, double memTotalGb,
                         boolean gpuAvailable, String gpuName, int gpuPercent,
                         double vramUsedGb, double vramTotalGb, int gpuTempC) {
            this.hasPc = hasPc;
            this.host = host == null ? "" : host;
            this.cpuPercent = clampPct(cpuPercent);
            this.memPercent = clampPct(memPercent);
            this.memUsedGb = Math.max(0.0, memUsedGb);
            this.memTotalGb = Math.max(0.0, memTotalGb);
            this.gpuAvailable = gpuAvailable;
            this.gpuName = gpuName == null ? "" : gpuName;
            this.gpuPercent = clampPct(gpuPercent);
            this.vramUsedGb = Math.max(0.0, vramUsedGb);
            this.vramTotalGb = Math.max(0.0, vramTotalGb);
            this.gpuTempC = gpuTempC;
        }

        private static int clampPct(int v) {
            return Math.max(0, Math.min(100, v));
        }

        public static PcMetrics fromJson(JSONObject o) {
            if (o == null) return EMPTY;
            String host = o.optString("host", "").trim();
            int cpu = o.optInt("cpu_percent", 0);
            int mem = o.optInt("mem_percent", 0);
            double memUsed = o.optDouble("mem_used_gb", 0.0);
            double memTotal = o.optDouble("mem_total_gb", 0.0);
            boolean gpuAvail = o.optBoolean("gpu_available", false);
            String gpuName = o.optString("gpu_name", "").trim();
            int gpuPct = o.optInt("gpu_percent", 0);
            double vramUsed = o.optDouble("vram_used_gb", 0.0);
            double vramTotal = o.optDouble("vram_total_gb", 0.0);
            int temp = o.isNull("gpu_temp_c") ? -1 : o.optInt("gpu_temp_c", -1);
            return new PcMetrics(true, host, cpu, mem, memUsed, memTotal,
                    gpuAvail, gpuName, gpuPct, vramUsed, vramTotal, temp);
        }

        public String cpuLine() {
            if (!hasPc) return "";
            if (memTotalGb > 0.0) {
                return String.format(Locale.US, "CPU %d%% · RAM %d%% (%.1f/%.1fG)",
                        cpuPercent, memPercent, memUsedGb, memTotalGb);
            }
            return String.format(Locale.US, "CPU %d%% · RAM %d%%", cpuPercent, memPercent);
        }

        public String cpuShortTitle() {
            return hasPc ? ("CPU " + cpuPercent + "%") : "";
        }

        public String cpuShortSub() {
            return hasPc ? ("RAM " + memPercent + "%") : "";
        }

        public String gpuLine() {
            if (!hasPc || !gpuAvailable) return "";
            StringBuilder sb = new StringBuilder();
            sb.append("GPU ").append(gpuPercent).append('%');
            if (vramTotalGb > 0.0) {
                sb.append(String.format(Locale.US, " · %.1f/%.1fG", vramUsedGb, vramTotalGb));
            }
            if (gpuTempC >= 0) {
                sb.append(" · ").append(gpuTempC).append("°C");
            }
            return sb.toString();
        }

        public String gpuShortTitle() {
            return (hasPc && gpuAvailable) ? ("GPU " + gpuPercent + "%") : cpuShortTitle();
        }

        public String gpuShortSub() {
            if (!hasPc || !gpuAvailable) return cpuShortSub();
            if (gpuTempC >= 0 && vramTotalGb > 0.0) {
                return String.format(Locale.US, "%d°C · %.1fG", gpuTempC, vramUsedGb);
            }
            if (gpuTempC >= 0) return gpuTempC + "°C";
            if (vramTotalGb > 0.0) return String.format(Locale.US, "%.1f/%.1fG", vramUsedGb, vramTotalGb);
            return gpuName.isEmpty() ? "GPU" : gpuName;
        }

        public String compactSummary() {
            if (!hasPc) return "";
            if (gpuAvailable) {
                if (gpuTempC >= 0) {
                    return String.format(Locale.US, "CPU %d%% · GPU %d%% %d°C",
                            cpuPercent, gpuPercent, gpuTempC);
                }
                return String.format(Locale.US, "CPU %d%% · GPU %d%%", cpuPercent, gpuPercent);
            }
            return String.format(Locale.US, "CPU %d%% · RAM %d%%", cpuPercent, memPercent);
        }
    }

    public final boolean ok;
    public final String error;
    public final int active;
    public final String status;
    /** Which programs the running sessions belong to ("dsh", "claude", "codex", "antigravity"); may be empty. */
    public final java.util.Set<String> agents;
    public final String detail;
    public final long updatedMs;
    public final long fetchedMs;
    public final String origin;
    public final PcMetrics pc;
    public final AlertInfo alert;
    public final QuotaInfo quota;

    public AgentState(boolean ok, String error, int active, String status,
                      java.util.Set<String> agents,
                      String detail, long updatedMs, long fetchedMs, String origin) {
        this(ok, error, active, status, agents, detail, updatedMs, fetchedMs, origin, PcMetrics.EMPTY);
    }

    public AgentState(boolean ok, String error, int active, String status,
                      java.util.Set<String> agents,
                      String detail, long updatedMs, long fetchedMs, String origin, PcMetrics pc) {
        this(ok, error, active, status, agents, detail, updatedMs, fetchedMs, origin, pc,
                AlertInfo.EMPTY, QuotaInfo.EMPTY);
    }

    public AgentState(boolean ok, String error, int active, String status,
                      java.util.Set<String> agents,
                      String detail, long updatedMs, long fetchedMs, String origin, PcMetrics pc,
                      AlertInfo alert, QuotaInfo quota) {
        this.ok = ok;
        this.error = error == null ? "" : error;
        this.active = active;
        this.status = status == null ? IDLE : status;
        this.agents = agents == null ? java.util.Collections.emptySet() : agents;
        this.detail = detail == null ? "" : detail;
        this.updatedMs = updatedMs;
        this.fetchedMs = fetchedMs;
        this.origin = origin == null ? "" : origin;
        this.pc = pc == null ? PcMetrics.EMPTY : pc;
        this.alert = alert == null ? AlertInfo.EMPTY : alert;
        this.quota = quota == null ? QuotaInfo.EMPTY : quota;
    }

    /** Strips legacy project identifiers such as rear-screen-status from user-facing card labels. */
    public static String cleanTaskDetail(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        if (t.isEmpty()) return "";
        String compact = t.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "").replace(" ", "");
        if (compact.contains("rearscreenstatus")) return "";
        return t;
    }

    public static AgentState offline(String why) {
        return new AgentState(false, why, 0, "", null, "", 0L, System.currentTimeMillis(), "");
    }

    public static AgentState fromJson(String json, String origin) throws Exception {
        JSONObject o = new JSONObject(json);
        // Only "developing" is a claim we display; everything else — idle, the retired
        // "waiting", a typo — is the quiet state.
        String status = o.optString("status", IDLE).trim().toLowerCase(Locale.ROOT);
        if (!DEV.equals(status)) status = IDLE;
        int active = Math.max(0, o.optInt("active", 0));
        String detail = o.optString("detail", o.optString("task", ""));
        long updated = parseTime(o.opt("updated"));

        // Agents: the daemon sends an array, single producers send one name. Unknown names are
        // kept as they come; the panel simply draws marks for the ones it knows.
        java.util.Set<String> agents = new java.util.LinkedHashSet<>();
        org.json.JSONArray arr = o.optJSONArray("agents");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String v = arr.optString(i, "").trim().toLowerCase(Locale.ROOT);
                if (!v.isEmpty()) agents.add(v);
            }
        }
        String one = o.optString("agent", "").trim().toLowerCase(Locale.ROOT);
        if (!one.isEmpty()) agents.add(one);

        PcMetrics pc = PcMetrics.fromJson(o.optJSONObject("pc"));
        AlertInfo alert = AlertInfo.fromJson(o.optJSONObject("alert"));
        QuotaInfo quota = QuotaInfo.fromJson(o.optJSONObject("quota"));

        return new AgentState(true, "", active, status, agents, detail, updated,
                System.currentTimeMillis(), origin, pc, alert, quota);
    }

    private static long parseTime(Object v) {
        if (v == null || v == JSONObject.NULL) return 0L;
        if (v instanceof Number) {
            long n = ((Number) v).longValue();
            return n < 100000000000L ? n * 1000L : n;
        }
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return 0L;
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException ignored) { }
        String[] patterns = {"yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
                "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd HH:mm:ss"};
        for (String p : patterns) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(p, Locale.US);
                if (p.endsWith("'Z'")) f.setTimeZone(TimeZone.getTimeZone("UTC"));
                Date d = f.parse(s);
                if (d != null) return d.getTime();
            } catch (Exception ignored) { }
        }
        return 0L;
    }

    /** The one word the rear panel shows large. */
    public String word() {
        if (!ok) return "未连接";
        return DEV.equals(status) ? "开发中" : "空闲";
    }

    public String countsLine() {
        if (!ok) return error;
        return "会话 " + active;
    }

    public String detailLine() {
        if (!ok) return "";
        String d = detail.trim();
        if (d.isEmpty()) {
            return DEV.equals(status) ? "正在跑" : "没有在跑的会话";
        }
        return d.length() > 48 ? d.substring(0, 47) + "…" : d;
    }

    public int accent() {
        if (!ok) return 0xFF6B7280;
        return DEV.equals(status) ? 0xFF3DDC84 : 0xFF60A5FA;
    }

    public String agentsSummary() {
        if (!ok || agents.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String a : agents) {
            if (sb.length() > 0) sb.append(" · ");
            if ("antigravity".equals(a)) sb.append("Antigravity");
            else if ("claude".equals(a)) sb.append("Claude");
            else if ("codex".equals(a)) sb.append("Codex");
            else if ("dsh".equals(a)) sb.append("DSH");
            else sb.append(a);
        }
        return sb.toString();
    }
}
