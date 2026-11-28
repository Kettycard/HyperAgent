import com.dsh.rearscreen.data.AgentState;

public class ParserTest {
    static int fails = 0;
    static void check(String name, boolean ok, String got) {
        System.out.println((ok ? "PASS " : "FAIL ") + name + " -> " + got);
        if (!ok) fails++;
    }
    public static void main(String[] a) throws Exception {
        AgentState s1 = AgentState.fromJson("{\"active\":2,\"status\":\"developing\",\"detail\":\"backpanel\",\"updated\":\"2026-10-18T19:46:35+08:00\"}", "http://pc:8770/status.json");
        check("developing", s1.ok && AgentState.DEV.equals(s1.status) && s1.active == 2, s1.word() + " / " + s1.countsLine() + " / " + s1.detailLine());
        check("time parsed", s1.updatedMs > 1700000000000L, String.valueOf(s1.updatedMs));

        // "waiting" was retired: nothing can tell a finished turn from a question, and the
        // panel showing a wrong urgent state is worse than showing the quiet one.
        AgentState s2 = AgentState.fromJson("{\"active\":1,\"waiting\":1,\"status\":\"waiting\",\"updated\":1764000000}", "file:/sdcard/rear/status.json");
        check("waiting retired -> idle", AgentState.IDLE.equals(s2.status) && "空闲".equals(s2.word()), s2.word() + " / " + s2.detailLine());
        check("epoch seconds scaled", s2.updatedMs == 1764000000000L, String.valueOf(s2.updatedMs));

        AgentState s3 = AgentState.fromJson("{\"status\":\"weird\",\"active\":3,\"detail\":\"x\"}", "http://x");
        check("unknown status -> idle", AgentState.IDLE.equals(s3.status) && s3.active == 3, s3.word() + " / " + s3.countsLine());

        AgentState s4 = AgentState.offline("HTTP 500");
        check("offline", !s4.ok && !s4.word().isEmpty() && "HTTP 500".equals(s4.countsLine()), s4.word() + " / " + s4.countsLine());

        try {
            AgentState.fromJson("not json", "x");
            check("bad json throws", false, "no throw");
        } catch (Exception e) {
            check("bad json throws", true, e.getClass().getSimpleName());
        }

        AgentState s6 = AgentState.fromJson("{\"status\":\"developing\",\"agents\":[\"DSH\",\"claude\"]}", "x");
        check("agents parsed", s6.agents.contains("dsh") && s6.agents.contains("claude"),
                s6.agents.toString());
        AgentState s7 = AgentState.fromJson("{\"status\":\"developing\",\"agent\":\"codex\"}", "x");
        check("single agent parsed", s7.agents.contains("codex"), s7.agents.toString());

        AgentState s5 = AgentState.fromJson("{\"status\":\"idle\"}", "x");
        check("minimal body", s5.ok && s5.active == 0 && s5.detailLine().length() > 0, s5.word() + " / " + s5.detailLine());

        AgentState s8 = AgentState.fromJson(
                "{\"status\":\"developing\",\"active\":1,\"agents\":[\"antigravity\"],\"detail\":\"my-app\","
                + "\"pc\":{\"host\":\"Mio\",\"cpu_percent\":24,\"mem_percent\":48,\"mem_used_gb\":15.4,\"mem_total_gb\":32.0,"
                + "\"gpu_available\":true,\"gpu_name\":\"RX 9070 GRE\",\"gpu_percent\":18,\"vram_used_gb\":2.6,\"vram_total_gb\":11.9,\"gpu_temp_c\":49}}",
                "http://192.168.1.2:8770/status.json");
        check("antigravity agent parsed", s8.agents.contains("antigravity") && "Antigravity".equals(s8.agentsSummary()), s8.agentsSummary());
        check("pc cpu parsed", s8.pc.hasPc && s8.pc.cpuPercent == 24 && s8.pc.memPercent == 48 && s8.pc.cpuLine().contains("CPU 24%"), s8.pc.cpuLine());
        check("pc gpu parsed", s8.pc.gpuAvailable && s8.pc.gpuPercent == 18 && s8.pc.gpuTempC == 49 && s8.pc.gpuLine().contains("49°C"), s8.pc.gpuLine());

        AgentState s9 = AgentState.fromJson(
                "{\"status\":\"developing\",\"active\":1,\"agents\":[\"codex\"],\"detail\":\"rear-screen-status\","
                + "\"quota\":{\"codex\":{\"available\":true,\"used_percent\":81,\"remaining_percent\":19,\"resets_at\":1795862922,\"weekly_used_percent\":13,\"plan\":\"plus\",\"limited\":false},"
                + "\"antigravity\":{\"available\":true,\"limited\":true,\"resets_at\":1795866522,\"status_text\":\"已受限\"}},"
                + "\"alert\":{\"type\":\"question\",\"agent\":\"antigravity\",\"title\":\"Antigravity 提问\",\"message\":\"请选择UI方案\",\"reset_at\":0}}",
                "http://pc:8770/status.json");
        check("cleanTaskDetail strips rear-screen-status", "".equals(AgentState.cleanTaskDetail(s9.detail)), AgentState.cleanTaskDetail(s9.detail));
        check("quota parsed", s9.quota.hasCodex && s9.quota.codexRemainingPct == 19 && "plus".equals(s9.quota.codexPlan) && s9.quota.agLimited, s9.quota.codexRemainingPct + "/" + s9.quota.agStatusText);
        check("alert parsed", s9.alert.isActive() && s9.alert.isApprovalOrQuestion() && "请选择UI方案".equals(s9.alert.message), s9.alert.signature());

        AgentState s10 = AgentState.fromJson(
                "{\"status\":\"idle\",\"active\":0,\"alert\":{\"type\":\"aborted\",\"agent\":\"codex\",\"title\":\"Codex 任务突然停止\",\"message\":\"进程异常退出\",\"reset_at\":0}}",
                "http://pc:8770/status.json");
        check("aborted alert parsed", s10.alert.isActive() && s10.alert.isAborted() && "codex".equals(s10.alert.agent), s10.alert.signature());

        System.out.println(fails == 0 ? "ALL PASS" : fails + " FAILURES");
        System.exit(fails == 0 ? 0 : 1);
    }
}
