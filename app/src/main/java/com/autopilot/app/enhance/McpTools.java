package com.autopilot.app.enhance;

import com.autopilot.app.data.ToolResult;
import com.autopilot.app.tools.ParamType;
import com.autopilot.app.tools.Tool;
import com.autopilot.app.tools.ToolContext;
import com.autopilot.app.tools.ToolParam;
import com.autopilot.app.tools.ToolRegistry;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

public final class McpTools {
    static final String DEFAULT_URL = "http://127.0.0.1:8787/mcp";
    static final String DEFAULT_PLUGIN = "mt-mcp";
    private static final Map<String, McpClient> CLIENTS = new HashMap<String, McpClient>();

    private McpTools() {
    }

    static final class McpTool extends BaseTool {
        private final McpClient client;
        private final String callName;

        McpTool(McpClient client, String callName, String id, String desc, List<ToolParam> params) {
            super(id, callName, "MT/MCP", desc == null || desc.isEmpty() ? ("MCP 动态工具 " + callName) : desc, params);
            this.client = client;
            this.callName = callName;
        }

        @Override
        protected ToolResult exec(ToolContext ctx, JSONObject p) {
            try {
                JSONObject args = new JSONObject();
                Iterator<String> keys = p.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    Object v = p.opt(k);
                    args.put(k, v);
                }
                JSONObject callParams = new JSONObject();
                callParams.put("name", callName);
                callParams.put("arguments", args);
                JSONObject res = client.rpc("tools/call", callParams, false);
                return ToolResult.Companion.ok(extractText(res), new HashMap<String, String>());
            } catch (Throwable t) {
                return ToolResult.Companion.fail("MCP 调用失败：" + t.getMessage()
                        + "（怎么办：确认 MT 管理器的 MCP 服务已开启；若已切换对话请重新运行 mcp.load 挂载）");
            }
        }

        private static String extractText(JSONObject res) {
            JSONArray content = res.optJSONArray("content");
            if (content != null) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < content.length(); i++) {
                    Object c = content.opt(i);
                    if (c instanceof JSONObject) {
                        String t = ((JSONObject) c).optString("text", null);
                        if (t != null) {
                            sb.append(t);
                        }
                    }
                }
                return sb.toString();
            }
            return res.toString();
        }
    }

    public static final class Load extends BaseTool {
        public Load() {
            super("mcp.load", "挂载 MT MCP", "MT/MCP",
                    "连接本地 MCP 服务，自动拉取 tools/list（分页）并把 51+ 个 MT 工具动态注册进工具库（仅当前会话有效）",
                    java.util.Arrays.asList(
                            new ToolParam("url", "MCP 地址", ParamType.TEXT, "默认 http://127.0.0.1:8787/mcp", false, Collections.<String>emptyList(), true),
                            new ToolParam("plugin_id", "挂载标识", ParamType.TEXT, "默认 mt-mcp", false, Collections.<String>emptyList(), false)
                    ));
        }

        @Override
        protected ToolResult exec(ToolContext ctx, JSONObject p) {
            String url = ctx.substitute(opt(p, "url", DEFAULT_URL)).trim();
            final String pluginId = ctx.substitute(opt(p, "plugin_id", DEFAULT_PLUGIN)).trim();
            if (url.isEmpty()) {
                url = DEFAULT_URL;
            }
            McpClient client = new McpClient(url);
            try {
                JSONObject initParams = new JSONObject();
                initParams.put("protocolVersion", "2024-11-05");
                initParams.put("capabilities", new JSONObject());
                JSONObject ci = new JSONObject();
                ci.put("name", "autopilot-mo");
                ci.put("version", "3.38");
                initParams.put("clientInfo", ci);
                try {
                    client.rpc("initialize", initParams, false);
                } catch (Throwable t) {

                }
                try {
                    client.rpc("notifications/initialized", null, true);
                } catch (Throwable t) {
                }

                List<Tool> tools = new ArrayList<Tool>();
                Set<String> seen = new HashSet<String>();
                String cursor = null;
                int pages = 0;
                do {
                    JSONObject params = new JSONObject();
                    if (cursor != null && !cursor.isEmpty()) {
                        params.put("cursor", cursor);
                    }
                    JSONObject res = client.rpc("tools/list", params, false);
                    JSONArray arr = res.optJSONArray("tools");
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject t = arr.optJSONObject(i);
                            if (t == null) {
                                continue;
                            }
                            String rawName = t.optString("name", "");
                            if (rawName.isEmpty()) {
                                continue;
                            }
                            String id = sanitizeId(rawName);
                            if (id.isEmpty() || seen.contains(id)) {
                                continue;
                            }
                            seen.add(id);
                            String desc = t.optString("description", "");
                            tools.add(new McpTool(client, rawName, id, desc, buildParams(t.optJSONObject("inputSchema"))));
                        }
                    }
                    cursor = res.optString("nextCursor", null);
                    pages++;
                    if (pages > 50) {
                        break;
                    }
                } while (cursor != null && !cursor.isEmpty());

                if (tools.isEmpty()) {
                    return ToolResult.Companion.fail("未从 MCP 服务拉到任何工具（怎么办：确认 MT 管理器已开启本地 MCP 服务、地址为 " + url + "）");
                }
                String err = ToolRegistry.INSTANCE.registerPluginTools(pluginId, tools);
                if (err != null) {
                    return ToolResult.Companion.fail(err + "（怎么办：换个 plugin_id，或先卸载冲突工具）");
                }
                CLIENTS.put(pluginId, client);
                Map<String, String> vars = new HashMap<String, String>();
                vars.put("count", String.valueOf(tools.size()));
                vars.put("plugin", pluginId);
                return ToolResult.Companion.ok("已动态挂载 " + tools.size() + " 个 MT 工具（plugin=" + pluginId + "，仅本次会话有效）", vars);
            } catch (Throwable t) {
                return ToolResult.Companion.fail("连接 MCP 失败：" + t.getMessage()
                        + "（怎么办：确认 MT 管理器的 MCP 服务在 " + url + " 运行、手机可访问 127.0.0.1:8787）");
            }
        }
    }

    public static final class Unload extends BaseTool {
        public Unload() {
            super("mcp.unload", "卸载 MT MCP", "MT/MCP", "卸载运行时挂载的 MT 工具，恢复到未挂载状态",
                    Collections.singletonList(new ToolParam("plugin_id", "挂载标识", ParamType.TEXT, "默认 mt-mcp", false, Collections.<String>emptyList(), false)));
        }

        @Override
        protected ToolResult exec(ToolContext ctx, JSONObject p) {
            final String pluginId = ctx.substitute(opt(p, "plugin_id", DEFAULT_PLUGIN)).trim();
            ToolRegistry.INSTANCE.unregisterPluginTools(pluginId);
            CLIENTS.remove(pluginId);
            return ToolResult.Companion.ok("已卸载 plugin=" + pluginId, new HashMap<String, String>());
        }
    }

    public static final class ListMounted extends BaseTool {
        public ListMounted() {
            super("mcp.list", "查看 MT 挂载", "MT/MCP", "列出当前会话已挂载的 MT 工具数量与 id",
                    Collections.singletonList(new ToolParam("plugin_id", "挂载标识", ParamType.TEXT, "默认 mt-mcp", false, Collections.<String>emptyList(), false)));
        }

        @Override
        protected ToolResult exec(ToolContext ctx, JSONObject p) {
            final String pluginId = ctx.substitute(opt(p, "plugin_id", DEFAULT_PLUGIN)).trim();
            List<String> ids = ToolRegistry.INSTANCE.pluginToolIds(pluginId);
            if (ids == null || ids.isEmpty()) {
                return ToolResult.Companion.ok("当前未挂载任何 MT 工具", new HashMap<String, String>());
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < ids.size(); i++) {
                if (i > 0) {
                    sb.append('\n');
                }
                sb.append(ids.get(i));
            }
            return ToolResult.Companion.ok("已挂载 " + ids.size() + " 个：\n" + sb, new HashMap<String, String>());
        }
    }

    static String sanitizeId(String name) {
        String s = name.trim().toLowerCase(java.util.Locale.US);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_' || c == '.') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        String out = sb.toString();
        if (out.isEmpty() || !(out.charAt(0) >= 'a' && out.charAt(0) <= 'z')) {
            out = "mcp_" + out;
        }
        return out;
    }

    private static List<ToolParam> buildParams(JSONObject schema) {
        List<ToolParam> list = new ArrayList<ToolParam>();
        if (schema == null) {
            return list;
        }
        JSONObject props = schema.optJSONObject("properties");
        if (props == null) {
            return list;
        }
        Set<String> required = new HashSet<String>();
        JSONArray req = schema.optJSONArray("required");
        if (req != null) {
            for (int i = 0; i < req.length(); i++) {
                required.add(req.optString(i));
            }
        }
        Iterator<String> keys = props.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            JSONObject def = props.optJSONObject(key);
            String type = def != null ? def.optString("type", "") : "";
            String desc = def != null ? def.optString("description", "") : "";
            List<String> options = new ArrayList<String>();
            JSONArray en = def != null ? def.optJSONArray("enum") : null;
            if (en != null) {
                for (int i = 0; i < en.length(); i++) {
                    options.add(String.valueOf(en.opt(i)));
                }
            }
            list.add(new ToolParam(key, key, mapType(type, options.size() > 0), desc, required.contains(key), options, false));
        }
        return list;
    }

    private static ParamType mapType(String type, boolean hasEnum) {
        if (hasEnum) {
            return ParamType.SELECT;
        }
        if ("boolean".equalsIgnoreCase(type)) {
            return ParamType.BOOLEAN;
        }
        if ("number".equalsIgnoreCase(type) || "integer".equalsIgnoreCase(type)) {
            return ParamType.NUMBER;
        }
        if ("object".equalsIgnoreCase(type) || "array".equalsIgnoreCase(type)) {
            return ParamType.TEXTAREA;
        }
        return ParamType.TEXT;
    }
}
