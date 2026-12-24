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
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

public final class JsonTool extends BaseTool {
    private static final Charset UTF8 = Charset.forName("UTF-8");

    public JsonTool() {
        super("text.json", "JSON 解析", "数据处理",
                "解析 JSON：按路径取值(get)、批量取(getAll)、列键(keys)、长度(len)、过滤(filter)、改值(set)，支持嵌套与转义",
                Arrays.asList(
                        new ToolParam("json", "JSON 内容", ParamType.TEXTAREA, "直接粘贴 JSON", false, java.util.Collections.<String>emptyList(), true),
                        new ToolParam("file", "JSON 文件", ParamType.TEXT, "可选：从文件读取 JSON", false, java.util.Collections.<String>emptyList(), true),
                        new ToolParam("op", "操作", ParamType.SELECT, "get/getAll/keys/len/filter/set", false, Arrays.asList("get", "getAll", "keys", "len", "filter", "set"), false),
                        new ToolParam("path", "路径", ParamType.TEXT, "如 data.items.0.path", false, java.util.Collections.<String>emptyList(), true),
                        new ToolParam("value", "值", ParamType.TEXTAREA, "set 的新值；filter 用 field=期望值", false, java.util.Collections.<String>emptyList(), true),
                        new ToolParam("pretty", "格式化", ParamType.BOOLEAN, "默认 true", false, java.util.Collections.<String>emptyList(), false)
                ));
    }

    @Override
    protected ToolResult exec(ToolContext ctx, JSONObject p) {
        String raw = opt(p, "json", "");
        String fileS = ctx.substitute(opt(p, "file", "")).trim();
        String content = ctx.substitute(raw);
        if (content.trim().isEmpty() && !fileS.isEmpty()) {
            try {
                content = new String(Files.readAllBytes(new File(fileS).toPath()), UTF8);
            } catch (Throwable t) {
                return ToolResult.Companion.fail("无法读取 JSON 文件（已尝试本地读取；怎么办：确认路径为绝对路径且文件存在，或改用 json 参数直接传入内容）");
            }
        }
        if (content.trim().isEmpty()) {
            return ToolResult.Companion.fail("JSON 内容为空（怎么办：请在 json 参数粘贴 JSON，或用 file 指定 JSON 文件路径）");
        }
        Object root;
        try {
            root = new JSONTokener(content).nextValue();
        } catch (Throwable t) {
            return ToolResult.Companion.fail("JSON 解析失败：" + t.getMessage() + "（怎么办：检查引号/逗号/括号是否闭合，转义是否合法）");
        }

        String op = opt(p, "op", "get").trim();
        String path = ctx.substitute(opt(p, "path", "")).trim();
        String value = ctx.substitute(opt(p, "value", ""));
        boolean pretty = optBool(p, "pretty", true);

        try {
            Object result;
            if ("keys".equals(op)) {
                Object node = navigate(root, path);
                JSONArray arr = new JSONArray();
                if (node instanceof JSONObject) {
                    Iterator<String> it = ((JSONObject) node).keys();
                    while (it.hasNext()) {
                        arr.put(it.next());
                    }
                } else if (node instanceof JSONArray) {
                    for (int i = 0; i < ((JSONArray) node).length(); i++) {
                        arr.put(i);
                    }
                } else {
                    return ToolResult.Companion.fail("该路径不是对象或数组（怎么办：用正确的 path 指向对象/数组）");
                }
                result = arr;
            } else if ("len".equals(op)) {
                Object node = navigate(root, path);
                int len;
                if (node instanceof JSONArray) {
                    len = ((JSONArray) node).length();
                } else if (node instanceof JSONObject) {
                    len = ((JSONObject) node).length();
                } else if (node instanceof String) {
                    len = ((String) node).length();
                } else {
                    len = node == null ? 0 : String.valueOf(node).length();
                }
                return ToolResult.Companion.ok(String.valueOf(len), vars("json", String.valueOf(len)));
            } else if ("getAll".equals(op)) {
                Object node = navigate(root, path);
                if (!(node instanceof JSONArray)) {
                    return ToolResult.Companion.fail("getAll 需要 path 指向数组（怎么办：把 path 改成数组节点，如 data.items）");
                }
                result = node;
            } else if ("filter".equals(op)) {
                Object node = navigate(root, path);
                if (!(node instanceof JSONArray)) {
                    return ToolResult.Companion.fail("filter 需要 path 指向数组（怎么办：把 path 改成数组节点）");
                }
                int eq = value.indexOf('=');
                if (eq <= 0) {
                    return ToolResult.Companion.fail("filter 的 value 需要形如 field=期望值（怎么办：例如 name=示例）");
                }
                String field = value.substring(0, eq).trim();
                String expect = value.substring(eq + 1).trim();
                JSONArray out = new JSONArray();
                JSONArray src = (JSONArray) node;
                for (int i = 0; i < src.length(); i++) {
                    Object item = src.opt(i);
                    if (item instanceof JSONObject) {
                        String actual = ((JSONObject) item).optString(field, "\u0000");
                        if (expect.equals(actual)) {
                            out.put(item);
                        }
                    }
                }
                result = out;
            } else if ("set".equals(op)) {
                if (path.isEmpty()) {
                    return ToolResult.Companion.fail("set 需要 path（怎么办：指定要修改的字段路径）");
                }
                JsonPath jp = splitPath(path);
                Object parent = navigate(root, jp.parent);
                if (parent == null) {
                    return ToolResult.Companion.fail("找不到父节点：" + jp.parent + "（怎么办：检查 path 上一级是否存在）");
                }
                Object newVal = parseScalar(value);
                if (parent instanceof JSONObject) {
                    ((JSONObject) parent).put(jp.last, newVal);
                } else if (parent instanceof JSONArray) {
                    int idx = Integer.parseInt(jp.last);
                    ((JSONArray) parent).put(idx, newVal);
                } else {
                    return ToolResult.Companion.fail("父节点不是对象/数组（怎么办：检查 path）");
                }
                result = root;
            } else {
                Object node = navigate(root, path);
                if (node == null) {
                    return ToolResult.Companion.fail("路径不存在：" + path + "（怎么办：用 keys 操作先看结构，再取具体路径）");
                }
                result = node;
            }
            String str = stringify(result, pretty);
            return ToolResult.Companion.ok(str, vars("json", str));
        } catch (Throwable t) {
            return ToolResult.Companion.fail("操作失败：" + t.getMessage() + "（怎么办：检查 op 与 path/ value 是否匹配）");
        }
    }

    private static Map<String, String> vars(String k, String v) {
        Map<String, String> m = new HashMap<String, String>();
        m.put(k, v);
        return m;
    }

    private static String stringify(Object o, boolean pretty) {
        try {
            if (o instanceof JSONObject) {
                return pretty ? ((JSONObject) o).toString(2) : ((JSONObject) o).toString();
            }
            if (o instanceof JSONArray) {
                return pretty ? ((JSONArray) o).toString(2) : ((JSONArray) o).toString();
            }
        } catch (Throwable t) {

        }
        if (o == null) {
            return "null";
        }
        return String.valueOf(o);
    }

    private static Object parseScalar(String v) {
        String s = v.trim();
        if ("null".equals(s)) {
            return JSONObject.NULL;
        }
        if ("true".equals(s)) {
            return Boolean.TRUE;
        }
        if ("false".equals(s)) {
            return Boolean.FALSE;
        }
        if (s.startsWith("{") || s.startsWith("[")) {
            try {
                return new JSONTokener(s).nextValue();
            } catch (Throwable t) {
            }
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
        return v;
    }

    private static final class JsonPath {
        final String parent;
        final String last;

        JsonPath(String parent, String last) {
            this.parent = parent;
            this.last = last;
        }
    }

    private static JsonPath splitPath(String path) {
        int dot = path.lastIndexOf('.');
        if (dot < 0) {
            return new JsonPath("", path);
        }
        return new JsonPath(path.substring(0, dot), path.substring(dot + 1));
    }

    private static Object navigate(Object root, String path) {
        if (root == null) {
            return null;
        }
        if (path == null || path.trim().isEmpty()) {
            return root;
        }
        String[] segs = path.split("\\.");
        Object cur = root;
        for (String seg : segs) {
            if (seg.isEmpty()) {
                continue;
            }
            if (cur instanceof JSONObject) {
                JSONObject o = (JSONObject) cur;
                cur = o.has(seg) ? o.opt(seg) : null;
            } else if (cur instanceof JSONArray) {
                JSONArray a = (JSONArray) cur;
                try {
                    int idx = Integer.parseInt(seg);
                    cur = (idx >= 0 && idx < a.length()) ? a.opt(idx) : null;
                } catch (Throwable t) {
                    cur = null;
                }
            } else {
                cur = null;
            }
            if (cur == null) {
                return null;
            }
        }
        return cur;
    }
}
