package com.autopilot.app.enhance;

import com.autopilot.app.core.ShellGuard;
import com.autopilot.app.core.ShellResult;
import com.autopilot.app.data.ToolResult;
import com.autopilot.app.tools.ParamType;
import com.autopilot.app.tools.ToolContext;
import com.autopilot.app.tools.ToolParam;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import org.json.JSONObject;

public final class ShellTool extends BaseTool {
    private static final java.util.List<String> EMPTY = Collections.emptyList();

    public ShellTool() {
        super("sys.shell", "Shell 命令", "系统操作",
                "执行任意 shell 命令（需 Shizuku 授权）。危险命令默认拦截并写入本地审计日志；可显式指定 timeout（秒）；留空则按命令类型自动分级：轻量3/中量10/重量60 秒。返回内容附带本次实际耗时(ms)，便于下次估算 timeout",
                Arrays.asList(
                        new ToolParam("cmd", "命令", ParamType.TEXTAREA, "如 settings put system screen_brightness 200", true, EMPTY, false),
                        new ToolParam("timeout", "超时(秒)", ParamType.NUMBER, "留空按类型分级：轻3/中10/重60", false, EMPTY, false)));
    }

    @Override
    protected ToolResult exec(ToolContext ctx, JSONObject p) {
        String cmd = ctx.substitute(opt(p, "cmd", ""));
        if (cmd.trim().isEmpty()) {
            return ToolResult.Companion.fail("cmd 为空（怎么办：在 cmd 参数填入要执行的 shell 命令）");
        }
        String blocked = ShellGuard.INSTANCE.check(ctx.getApp(), "sys.shell", cmd);
        if (blocked != null) {
            return ToolResult.Companion.fail(blocked);
        }
        String ts = opt(p, "timeout", "").trim();
        long timeoutSec;
        String grade;
        if (!ts.isEmpty()) {
            try {
                timeoutSec = (long) Double.parseDouble(ts);
                grade = "显式";
            } catch (Throwable t) {
                timeoutSec = 10L;
                grade = "中10";
            }
        } else {
            timeoutSec = gradeSeconds(cmd);
            grade = gradeName(cmd);
        }
        if (timeoutSec <= 0) {
            timeoutSec = 10L;
        }

        long t0 = System.currentTimeMillis();
        ShellResult r = ctx.shell(cmd, Long.valueOf(timeoutSec));
        long cost = System.currentTimeMillis() - t0;

        HashMap<String, String> vars = new HashMap<String, String>();
        vars.put("elapsed_ms", String.valueOf(cost));
        vars.put("timeout_sec", String.valueOf(timeoutSec));
        String tail = "\n[耗时 " + cost + "ms | 超时档 " + grade + "(" + timeoutSec + "s)]";

        if (r != null && r.getOk()) {
            String out = r.getOut();
            if (out == null || out.length() == 0) {
                out = "(无输出)";
            }
            return ToolResult.Companion.ok(out + tail, vars);
        }
        String err = r == null ? "" : r.getErr();
        if (err == null || err.length() == 0) {
            err = "执行失败";
        }
        return ToolResult.Companion.fail(err + tail + "（怎么办：确认 Shizuku 已授权且服务在线；超时不足可显式传 timeout）");
    }

    private static String gradeName(String cmd) {
        long s = gradeSeconds(cmd);
        if (s <= 3) {
            return "轻";
        }
        if (s <= 10) {
            return "中";
        }
        return "重";
    }

    static long gradeSeconds(String cmd) {
        String c = cmd.trim().toLowerCase(Locale.US);
        String[] heavy = {"pm install", "pm uninstall", "curl", "wget", "dd ", "find /", "tar", "zip ", "unzip", "cp -r", "rsync", "pip", "npm ", "apksigner", "chmod -r", "du -a"};
        for (int i = 0; i < heavy.length; i++) {
            if (c.startsWith(heavy[i])) {
                return 60L;
            }
        }
        String[] light = {"echo", "id", "pwd", "wm size", "wm density", "cat ", "getprop", "settings get", "input tap", "input keyevent", "ls ", "date", "whoami", "uname", "ps ", "which "};
        for (int i = 0; i < light.length; i++) {
            if (c.startsWith(light[i])) {
                return 3L;
            }
        }
        return 10L;
    }
}
