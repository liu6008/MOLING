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
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

public final class StructTool extends BaseTool {
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final java.util.List<String> EMPTY = Collections.emptyList();

    public StructTool() {
        super("text.struct", "结构化解析", "数据处理",
                "解析 CSV / INI / XML / YAML 为 JSON：CSV 首行为表头；INI 支持 [section]；XML 提取标签层级；YAML 支持简单键值与列表",
                Arrays.asList(
                        new ToolParam("format", "格式", ParamType.SELECT, "csv / ini / xml / yaml", true,
                                Arrays.asList("csv", "ini", "xml", "yaml"), false),
                        new ToolParam("content", "内容", ParamType.TEXTAREA, "直接粘贴文本", false, EMPTY, true),
                        new ToolParam("file", "文件", ParamType.TEXT, "可选：从文件读取", false, EMPTY, true),
                        new ToolParam("delimiter", "CSV 分隔符", ParamType.TEXT, "默认逗号", false, EMPTY, false),
                        new ToolParam("pretty", "格式化", ParamType.BOOLEAN, "默认 true", false, EMPTY, false)));
    }

    @Override
    protected ToolResult exec(ToolContext ctx, JSONObject p) {
        String format = opt(p, "format", "csv").trim().toLowerCase(java.util.Locale.US);
        String content = ctx.substitute(opt(p, "content", ""));
        String fileS = ctx.substitute(opt(p, "file", "")).trim();
        if (content.trim().isEmpty() && !fileS.isEmpty()) {
            try {
                content = new String(Files.readAllBytes(new File(fileS).toPath()), UTF8);
            } catch (Throwable t) {
                return ToolResult.Companion.fail("无法读取文件（已尝试本地读取；怎么办：确认路径为绝对路径且文件存在，或改用 content 参数）");
            }
        }
        if (content.trim().isEmpty()) {
            return ToolResult.Companion.fail("内容为空（怎么办：在 content 粘贴文本，或用 file 指定文件路径）");
        }
        String delimiter = opt(p, "delimiter", ",");
        if (delimiter.isEmpty()) {
            delimiter = ",";
        }
        boolean pretty = optBool(p, "pretty", true);
        try {
            Object result;
            if ("csv".equals(format)) {
                result = parseCsv(content, delimiter.charAt(0));
            } else if ("ini".equals(format) || "properties".equals(format)) {
                result = parseIni(content);
            } else if ("xml".equals(format)) {
                result = parseXml(content);
            } else if ("yaml".equals(format) || "yml".equals(format)) {
                result = parseYaml(content);
            } else {
                return ToolResult.Companion.fail("不支持的格式：" + format + "（怎么办：format 取值 csv/ini/xml/yaml）");
            }
            String str = stringify(result, pretty);
            HashMap<String, String> vars = new HashMap<String, String>();
            vars.put("json", str);
            return ToolResult.Companion.ok(str, vars);
        } catch (Throwable t) {
            return ToolResult.Companion.fail("解析 " + format + " 失败：" + t.getMessage() + "（怎么办：检查分隔符/缩进/标签是否闭合）");
        }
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
        return String.valueOf(o);
    }

    private static JSONArray parseCsv(String content, char delim) throws Exception {
        List<String> lines = nonEmptyLines(content);
        JSONArray arr = new JSONArray();
        if (lines.isEmpty()) {
            return arr;
        }
        String[] header = splitCsv(lines.get(0), delim);
        for (int i = 1; i < lines.size(); i++) {
            String[] cells = splitCsv(lines.get(i), delim);
            JSONObject row = new JSONObject();
            for (int c = 0; c < header.length; c++) {
                row.put(header[c].trim(), c < cells.length ? cells[c] : "");
            }
            if (row.length() > 0) {
                arr.put(row);
            }
        }
        return arr;
    }

    private static String[] splitCsv(String line, char delim) {
        List<String> out = new ArrayList<String>();
        StringBuilder sb = new StringBuilder();
        boolean inQuote = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (inQuote && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    sb.append('"');
                    i++;
                } else {
                    inQuote = !inQuote;
                }
            } else if (c == delim && !inQuote) {
                out.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        out.add(sb.toString());
        return out.toArray(new String[0]);
    }

    private static Map<String, Object> parseIni(String content) throws Exception {
        Map<String, Object> root = new java.util.LinkedHashMap<String, Object>();
        JSONObject section = new JSONObject();
        root.put("default", section);
        List<String> lines = nonEmptyLines(content);
        for (int i = 0; i < lines.size(); i++) {
            String ln = lines.get(i).trim();
            if (ln.isEmpty() || ln.startsWith(";") || ln.startsWith("#")) {
                continue;
            }
            if (ln.startsWith("[") && ln.endsWith("]")) {
                section = new JSONObject();
                root.put(ln.substring(1, ln.length() - 1).trim(), section);
                continue;
            }
            int eq = ln.indexOf('=');
            if (eq <= 0) {
                int colon = ln.indexOf(':');
                eq = colon;
            }
            if (eq <= 0) {
                continue;
            }
            section.put(ln.substring(0, eq).trim(), ln.substring(eq + 1).trim());
        }
        return root;
    }

    private static JSONObject parseXml(String content) throws Exception {
        JSONObject out = new JSONObject();
        int n = content.length();
        int i = 0;
        while (i < n) {
            int lt = content.indexOf('<', i);
            if (lt < 0) {
                break;
            }
            int gt = content.indexOf('>', lt);
            if (gt < 0) {
                break;
            }
            String tag = content.substring(lt + 1, gt).trim();
            if (tag.startsWith("/") || tag.startsWith("?") || tag.startsWith("!")) {
                i = gt + 1;
                continue;
            }
            String name = tag;
            int sp = tag.indexOf(' ');
            if (sp > 0) {
                name = tag.substring(0, sp);
            }
            if (name.endsWith("/")) {
                name = name.substring(0, name.length() - 1).trim();
                putMaybe(out, name.trim(), "");
                i = gt + 1;
                continue;
            }
            String close = "</" + name + ">";
            int end = content.indexOf(close, gt + 1);
            if (end < 0) {
                i = gt + 1;
                continue;
            }
            String text = content.substring(gt + 1, end).trim();
            if (text.indexOf('<') >= 0) {

                i = gt + 1;
                continue;
            }
            putMaybe(out, name.trim(), text);
            i = end + close.length();
        }
        return out;
    }

    private static void putMaybe(JSONObject o, String key, String value) throws Exception {
        if (key.isEmpty()) {
            return;
        }
        if (!o.has(key)) {
            o.put(key, value);
            return;
        }
        Object cur = o.opt(key);
        JSONArray arr;
        if (cur instanceof JSONArray) {
            arr = (JSONArray) cur;
        } else {
            arr = new JSONArray();
            arr.put(cur);
            o.put(key, arr);
        }
        arr.put(value);
    }

    private static JSONObject parseYaml(String content) throws Exception {
        JSONObject root = new JSONObject();
        String[] lines = content.split("\n");
        List<Object> containers = new ArrayList<Object>();
        List<JSONObject> parents = new ArrayList<JSONObject>();
        List<String> keys = new ArrayList<String>();
        List<Integer> indents = new ArrayList<Integer>();
        containers.add(root);
        parents.add(null);
        keys.add(null);
        indents.add(-1);
        for (int i = 0; i < lines.length; i++) {
            String raw = lines[i];
            if (raw.endsWith("\r")) {
                raw = raw.substring(0, raw.length() - 1);
            }
            if (raw.trim().isEmpty() || raw.trim().startsWith("#")) {
                continue;
            }
            int indent = 0;
            while (indent < raw.length() && raw.charAt(indent) == ' ') {
                indent++;
            }
            String line = raw.trim();
            while (containers.size() > 1 && indent <= indents.get(indents.size() - 1)) {
                containers.remove(containers.size() - 1);
                parents.remove(parents.size() - 1);
                keys.remove(keys.size() - 1);
                indents.remove(indents.size() - 1);
            }
            Object cur = containers.get(containers.size() - 1);
            if (line.startsWith("- ")) {
                String item = line.substring(2).trim();
                if (cur instanceof JSONObject) {
                    JSONArray arr = new JSONArray();
                    JSONObject parent = parents.get(parents.size() - 1);
                    String key = keys.get(keys.size() - 1);
                    if (parent != null && key != null) {
                        parent.put(key, arr);
                    }
                    containers.set(containers.size() - 1, arr);
                    cur = arr;
                }
                ((JSONArray) cur).put(unquote(item));
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = line.substring(0, colon).trim();
            String val = line.substring(colon + 1).trim();
            if (cur instanceof JSONObject) {
                if (val.isEmpty()) {
                    JSONObject child = new JSONObject();
                    ((JSONObject) cur).put(key, child);
                    containers.add(child);
                    parents.add((JSONObject) cur);
                    keys.add(key);
                    indents.add(indent);
                } else {
                    ((JSONObject) cur).put(key, unquote(val));
                }
            }
        }
        return root;
    }

    private static List<String> keysOf(JSONObject o) {
        List<String> list = new ArrayList<String>();
        java.util.Iterator<String> it = o.keys();
        while (it.hasNext()) {
            list.add(it.next());
        }
        return list;
    }

    private static String unquote(String v) {
        if (v.length() >= 2 && (v.charAt(0) == '"' || v.charAt(0) == '\'') && v.charAt(v.length() - 1) == v.charAt(0)) {
            return v.substring(1, v.length() - 1);
        }
        return v;
    }

    private static List<String> nonEmptyLines(String content) {
        List<String> out = new ArrayList<String>();
        String[] lines = content.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String s = lines[i];
            if (s.endsWith("\r")) {
                s = s.substring(0, s.length() - 1);
            }
            if (!s.trim().isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }
}
