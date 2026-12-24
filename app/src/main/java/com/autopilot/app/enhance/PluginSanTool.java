package com.autopilot.app.enhance;

import com.autopilot.app.data.ToolResult;
import com.autopilot.app.tools.ParamType;
import com.autopilot.app.tools.ToolContext;
import com.autopilot.app.tools.ToolParam;
import java.io.File;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

public final class PluginSanTool extends BaseTool {
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final java.util.List<String> EMPTY = Collections.emptyList();
    private static final Pattern TOOL_ID = Pattern.compile("id\\s*:\\s*['\"]([a-zA-Z0-9_.\\-]+)['\"]");
    private static final Pattern HEAD = Pattern.compile("@(id|name|version|grant)\\s+([^\\r\\n]+)");

    public PluginSanTool() {
        super("sys.tryrun_plugin", "插件试跑校验", "高级工具",
                "在沙箱中试跑插件源码（只校验、不落盘、不注册、不生效）：检查 ==MOPlugin== 头、@id 合法性、括号平衡、声明的工具列表；通过后再用 sys.write_plugin 正式提交",
                Arrays.asList(
                        new ToolParam("code", "插件源码", ParamType.TEXTAREA, "含 ==MOPlugin== 头的完整源码", false, EMPTY, true),
                        new ToolParam("file", "源码文件", ParamType.TEXT, "可选：从文件读取", false, EMPTY, true)));
    }

    @Override
    protected ToolResult exec(ToolContext ctx, JSONObject p) {
        String code = ctx.substitute(opt(p, "code", ""));
        String fileS = ctx.substitute(opt(p, "file", "")).trim();
        if (code.trim().isEmpty() && !fileS.isEmpty()) {
            try {
                code = new String(Files.readAllBytes(new File(fileS).toPath()), UTF8);
            } catch (Throwable t) {
                return ToolResult.Companion.fail("无法读取源码文件（怎么办：确认路径为绝对路径且文件存在，或改用 code 参数）");
            }
        }
        if (code.trim().isEmpty()) {
            return ToolResult.Companion.fail("插件源码为空（怎么办：在 code 粘贴含 ==MOPlugin== 头的源码）");
        }

        List<String> problems = new ArrayList<String>();
        int open = code.indexOf("==MOPlugin==");
        int close = code.indexOf("==/MOPlugin==");
        if (open < 0 || close < 0 || close < open) {
            problems.add("缺少 ==MOPlugin== / ==/MOPlugin== 头（新插件或覆盖修改必须带此头）");
        }
        String header = (open >= 0 && close > open) ? code.substring(open, close) : "";
        String id = null;
        String name = null;
        String version = null;
        Matcher hm = HEAD.matcher(header);
        while (hm.find()) {
            String k = hm.group(1);
            String v = hm.group(2).trim();
            if ("id".equals(k)) {
                id = v;
            } else if ("name".equals(k)) {
                name = v;
            } else if ("version".equals(k)) {
                version = v;
            }
        }
        if (id == null || id.isEmpty()) {
            problems.add("头部缺少 @id（插件唯一标识）");
        } else if (!id.matches("[a-z][a-z0-9_.]*")) {
            problems.add("@id 非法：" + id + "（仅允许小写字母开头，后接小写字母/数字/点/下划线）");
        }
        if (!code.contains("registerTool") && !code.contains("api.registerTool")) {
            problems.add("未发现 api.registerTool 调用（插件至少要注册一个工具）");
        }
        String balance = checkBalance(code);
        if (balance != null) {
            problems.add(balance);
        }

        List<String> toolIds = new ArrayList<String>();
        Matcher tm = TOOL_ID.matcher(code);
        while (tm.find()) {
            String tid = tm.group(1);
            if (!toolIds.contains(tid)) {
                toolIds.add(tid);
            }
        }

        JSONObject report = new JSONObject();
        try {
            report.put("试跑结果", problems.isEmpty() ? "通过（未落盘、未注册、未生效）" : "未通过");
            report.put("插件id", id == null ? "" : id);
            report.put("插件名", name == null ? "" : name);
            report.put("版本", version == null ? "" : version);
            JSONArray ids = new JSONArray();
            for (int i = 0; i < toolIds.size(); i++) {
                ids.put(toolIds.get(i));
            }
            report.put("将注册的工具", ids);
            JSONArray probs = new JSONArray();
            for (int i = 0; i < problems.size(); i++) {
                probs.put(problems.get(i));
            }
            report.put("问题", probs);
        } catch (Throwable t) {
        }

        HashMap<String, String> vars = new HashMap<String, String>();
        vars.put("plugin_id", id == null ? "" : id);
        vars.put("passed", problems.isEmpty() ? "true" : "false");

        if (!problems.isEmpty()) {
            return ToolResult.Companion.fail("试跑未通过（共 " + problems.size() + " 个问题，未落盘未注册）：\n" + pretty(report)
                    + "\n（怎么办：按上述问题修正源码后重试；通过后再调用 sys.write_plugin 正式提交）");
        }
        return ToolResult.Companion.ok("试跑通过（未落盘、未注册、未生效）：\n" + pretty(report)
                + "\n（下一步：调用 sys.write_plugin 写入并提交用户审核）", vars);
    }

    private static String pretty(JSONObject o) {
        try {
            return o.toString(2);
        } catch (Throwable t) {
            return o.toString();
        }
    }

    private static String checkBalance(String code) {
        int paren = 0;
        int brace = 0;
        int bracket = 0;
        boolean inS = false;
        boolean inD = false;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            char prev = i > 0 ? code.charAt(i - 1) : '\0';
            if (c == '\'' && prev != '\\' && !inD) {
                inS = !inS;
            } else if (c == '"' && prev != '\\' && !inS) {
                inD = !inD;
            } else if (!inS && !inD) {
                if (c == '(') {
                    paren++;
                } else if (c == ')') {
                    paren--;
                } else if (c == '{') {
                    brace++;
                } else if (c == '}') {
                    brace--;
                } else if (c == '[') {
                    bracket++;
                } else if (c == ']') {
                    bracket--;
                }
            }
        }
        List<String> bad = new ArrayList<String>();
        if (paren != 0) {
            bad.add("圆括号不匹配");
        }
        if (brace != 0) {
            bad.add("花括号不匹配");
        }
        if (bracket != 0) {
            bad.add("方括号不匹配");
        }
        if (inS) {
            bad.add("单引号未闭合");
        }
        if (inD) {
            bad.add("双引号未闭合");
        }
        return bad.isEmpty() ? null : ("语法括号/引号异常：" + bad);
    }
}
