package com.autopilot.app.enhance;

import com.autopilot.app.data.ToolResult;
import com.autopilot.app.tools.ParamType;
import com.autopilot.app.tools.ToolContext;
import com.autopilot.app.tools.ToolParam;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

public final class ArrTool extends BaseTool {
    private static final java.util.List<String> EMPTY = Collections.emptyList();

    public ArrTool() {
        super("logic.array", "数组操作", "逻辑控制",
                "数组变量与批量处理：set/get/push/len/join/sum/filter；数组以 JSON 存入变量，可替代一条条手写的批量操作",
                Arrays.asList(
                        new ToolParam("op", "操作", ParamType.SELECT, "set/get/push/len/join/sum/filter", true,
                                Arrays.asList("set", "get", "push", "len", "join", "sum", "filter"), false),
                        new ToolParam("name", "数组变量名", ParamType.TEXT, "不含 $ 符号", true, EMPTY, false),
                        new ToolParam("value", "值", ParamType.TEXTAREA, "set/push 的值；filter 用 field=期望值", false, EMPTY, true),
                        new ToolParam("index", "下标", ParamType.NUMBER, "get 时可取单元素", false, EMPTY, false),
                        new ToolParam("sep", "连接符", ParamType.TEXT, "join 时用，默认逗号", false, EMPTY, false)));
    }

    @Override
    protected ToolResult exec(ToolContext ctx, JSONObject p) {
        String op = opt(p, "op", "len").trim().toLowerCase(java.util.Locale.US);
        String name = ctx.substitute(opt(p, "name", "")).trim();
        if (name.isEmpty()) {
            return ToolResult.Companion.fail("name 为空（怎么办：填入数组变量名，不含 $ 符号）");
        }
        String value = ctx.substitute(opt(p, "value", ""));
        JSONArray arr = load(ctx, name);
        try {
            if ("set".equals(op)) {
                arr = toArray(value);
                store(ctx, name, arr);
                return ok("已设置 " + name + "（共 " + arr.length() + " 项）", name, arr, ctx);
            } else if ("push".equals(op)) {
                arr.put(parseScalar(value));
                store(ctx, name, arr);
                return ok("已追加，现共 " + arr.length() + " 项", name, arr, ctx);
            } else if ("get".equals(op)) {
                String idxS = opt(p, "index", "").trim();
                if (idxS.isEmpty()) {
                    return ok(arr.toString(), name, arr, ctx);
                }
                int idx = (int) Double.parseDouble(idxS);
                if (idx < 0 || idx >= arr.length()) {
                    return ToolResult.Companion.fail("下标越界（怎么办：index 范围 0~" + (arr.length() - 1) + "）");
                }
                return ok(String.valueOf(arr.opt(idx)), name, arr, ctx);
            } else if ("len".equals(op)) {
                return ok(String.valueOf(arr.length()), name, arr, ctx);
            } else if ("join".equals(op)) {
                String sep = opt(p, "sep", ",");
                if (sep.isEmpty()) {
                    sep = ",";
                }
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < arr.length(); i++) {
                    if (i > 0) {
                        sb.append(sep);
                    }
                    sb.append(String.valueOf(arr.opt(i)));
                }
                return ok(sb.toString(), name, arr, ctx);
            } else if ("sum".equals(op)) {
                double sum = 0;
                for (int i = 0; i < arr.length(); i++) {
                    sum += toDouble(arr.opt(i));
                }
                String s = sum == Math.floor(sum) ? String.valueOf((long) sum) : String.valueOf(sum);
                return ok(s, name, arr, ctx);
            } else if ("filter".equals(op)) {
                int eq = value.indexOf('=');
                if (eq <= 0) {
                    return ToolResult.Companion.fail("filter 的 value 需要形如 field=期望值（怎么办：例如 status=ok）");
                }
                String field = value.substring(0, eq).trim();
                String expect = value.substring(eq + 1).trim();
                JSONArray out = new JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    Object item = arr.opt(i);
                    if (item instanceof JSONObject) {
                        String actual = ((JSONObject) item).optString(field, "\u0000");
                        if (expect.equals(actual)) {
                            out.put(item);
                        }
                    }
                }
                store(ctx, name, out);
                return ok("过滤后保留 " + out.length() + " 项", name, out, ctx);
            }
            return ToolResult.Companion.fail("未知 op：" + op + "（怎么办：op 取 set/get/push/len/join/sum/filter）");
        } catch (Throwable t) {
            return ToolResult.Companion.fail("数组操作失败：" + t.getMessage() + "（怎么办：检查 value 是否为合法数组/数字、index 是否为整数）");
        }
    }

    private static ToolResult ok(String out, String name, JSONArray arr, ToolContext ctx) {
        Map<String, String> vars = new HashMap<String, String>();
        vars.put(name, arr.toString());
        return ToolResult.Companion.ok(out, vars);
    }

    private static void store(ToolContext ctx, String name, JSONArray arr) {
        ctx.setVar(name, arr.toString());
    }

    private JSONArray load(ToolContext ctx, String name) {
        Map<String, String> vars = ctx.getVars();
        if (vars == null) {
            return new JSONArray();
        }
        String raw = vars.get(name);
        if (raw == null || raw.trim().isEmpty()) {
            return new JSONArray();
        }
        return toArray(raw);
    }

    static JSONArray toArray(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) {
            return new JSONArray();
        }
        if (s.startsWith("[")) {
            try {
                Object o = new org.json.JSONTokener(s).nextValue();
                if (o instanceof JSONArray) {
                    return (JSONArray) o;
                }
            } catch (Throwable t) {
            }
        }
        List<String> parts = new ArrayList<String>();
        String[] segs = s.split(",");
        for (int i = 0; i < segs.length; i++) {
            parts.add(segs[i].trim());
        }
        JSONArray arr = new JSONArray();
        for (int i = 0; i < parts.size(); i++) {
            arr.put(parseScalar(parts.get(i)));
        }
        return arr;
    }

    static Object parseScalar(String v) {
        String s = v == null ? "" : v.trim();
        if ("true".equals(s)) {
            return Boolean.TRUE;
        }
        if ("false".equals(s)) {
            return Boolean.FALSE;
        }
        try {
            if (s.matches("-?\\d+")) {
                return Long.valueOf(s);
            }
            if (s.matches("-?\\d+\\.\\d+")) {
                return Double.valueOf(s);
            }
        } catch (Throwable t) {
        }
        return s;
    }

    private static double toDouble(Object o) {
        if (o instanceof Number) {
            return ((Number) o).doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(o).trim());
        } catch (Throwable t) {
            return 0d;
        }
    }
}
