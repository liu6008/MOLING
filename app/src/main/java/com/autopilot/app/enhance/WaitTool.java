package com.autopilot.app.enhance;

import com.autopilot.app.core.AutomationService;
import com.autopilot.app.core.ShellResult;
import com.autopilot.app.data.ToolResult;
import com.autopilot.app.tools.ParamType;
import com.autopilot.app.tools.ToolContext;
import com.autopilot.app.tools.ToolParam;
import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import org.json.JSONObject;

public final class WaitTool extends BaseTool {
    public WaitTool() {
        super("logic.wait_until", "条件等待", "逻辑控制",
                "轮询等待某条件达成：文件出现/消失、屏幕文本出现/消失、shell 条件为真；达成即返回，超时则失败",
                Arrays.asList(
                        new ToolParam("mode", "模式", ParamType.SELECT, "file_exists/file_gone/text_appears/text_gone/shell_true", false,
                                Arrays.asList("file_exists", "file_gone", "text_appears", "text_gone", "shell_true"), false),
                        new ToolParam("target", "目标", ParamType.TEXT, "文件路径 / 文本 / shell 命令", true, Collections.<String>emptyList(), true),
                        new ToolParam("timeout", "超时(秒)", ParamType.NUMBER, "默认 30", false, Collections.<String>emptyList(), false),
                        new ToolParam("interval_ms", "轮询间隔(毫秒)", ParamType.NUMBER, "默认 500", false, Collections.<String>emptyList(), false)
                ));
    }

    @Override
    protected ToolResult exec(ToolContext ctx, JSONObject p) {
        String mode = opt(p, "mode", "text_appears").trim();
        String target = ctx.substitute(opt(p, "target", ""));
        int timeout = optInt(p, "timeout", 30);
        int interval = optInt(p, "interval_ms", 500);
        if (interval < 50) {
            interval = 50;
        }
        if (timeout <= 0) {
            timeout = 30;
        }
        if (target.trim().isEmpty()) {
            return ToolResult.Companion.fail("target 为空（怎么办：填写要等待的文件路径 / 文本 / shell 命令）");
        }

        boolean needAccessibility = mode.equals("text_appears") || mode.equals("text_gone");
        AutomationService.Companion acc = null;
        if (needAccessibility) {
            acc = ctx.accessibility();
            if (acc == null || !acc.isRunning()) {
                return ToolResult.Companion.fail("无障碍服务未开启（怎么办：到系统设置中开启「魔」的无障碍服务后再用 text 模式）");
            }
        }

        long t0 = System.currentTimeMillis();
        long deadline = t0 + (long) timeout * 1000L;
        while (System.currentTimeMillis() < deadline) {
            boolean hit;
            String detail;
            if (mode.equals("file_exists")) {
                hit = new File(target).exists();
                detail = "文件已出现: " + target;
            } else if (mode.equals("file_gone")) {
                hit = !new File(target).exists();
                detail = "文件已消失: " + target;
            } else if (mode.equals("shell_true")) {
                ShellResult r = Sh.run(target, (timeout + 10));
                String out = r == null || r.getOut() == null ? "" : r.getOut().trim();
                hit = out.equals("1") || out.equalsIgnoreCase("true") || out.equalsIgnoreCase("yes");
                detail = "shell 条件为真: " + target;
            } else {
                String screen = acc.getScreenText(0);
                boolean contains = screen != null && screen.contains(target);
                hit = mode.equals("text_gone") ? !contains : contains;
                detail = (mode.equals("text_gone") ? "文本已消失: " : "文本已出现: ") + target;
            }
            if (hit) {
                long cost = System.currentTimeMillis() - t0;
                HashMap<String, String> vars = new HashMap<String, String>();
                vars.put("elapsed_ms", String.valueOf(cost));
                return ToolResult.Companion.ok(detail + "（耗时 " + cost + "ms）", vars);
            }
            try {
                Thread.sleep(interval);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        long cost = System.currentTimeMillis() - t0;
        return ToolResult.Companion.fail("等待超时（" + timeout + "s，mode=" + mode + "）：" + target
                + "（怎么办：确认条件最终会达成、或调大 timeout；文本模式需无障碍开启）");
    }
}
