package com.autopilot.app.enhance;

import com.autopilot.app.data.ToolResult;
import com.autopilot.app.tools.Tool;
import com.autopilot.app.tools.ToolContext;
import com.autopilot.app.tools.ToolParam;
import java.util.List;
import kotlin.coroutines.Continuation;
import org.json.JSONObject;

abstract class BaseTool implements Tool {
    private final String id;
    private final String name;
    private final String category;
    private final String desc;
    private final List<ToolParam> params;

    protected BaseTool(String id, String name, String category, String desc, List<ToolParam> params) {
        this.id = id;
        this.name = name;
        this.category = category;
        this.desc = desc;
        this.params = params;
    }

    @Override
    public String getId() {
        return this.id;
    }

    @Override
    public String getName() {
        return this.name;
    }

    @Override
    public String getCategory() {
        return this.category;
    }

    @Override
    public String getDesc() {
        return this.desc;
    }

    @Override
    public List<ToolParam> getParams() {
        return this.params;
    }

    @Override
    public Object run(ToolContext ctx, JSONObject p, Continuation<? super ToolResult> continuation) {
        try {
            return exec(ctx, p == null ? new JSONObject() : p);
        } catch (Throwable t) {
            String msg = t.getMessage();
            if (msg == null || msg.isEmpty()) {
                msg = t.getClass().getSimpleName();
            }
            return ToolResult.Companion.fail("执行失败：" + msg + "（怎么办：请检查参数是否完整、格式是否正确）");
        }
    }

    protected abstract ToolResult exec(ToolContext ctx, JSONObject p);

    protected static String opt(JSONObject p, String key, String def) {
        if (p == null || !p.has(key) || p.isNull(key)) {
            return def;
        }
        String s = p.optString(key, def);
        return s == null ? def : s;
    }

    protected static int optInt(JSONObject p, String key, int def) {
        try {
            String s = opt(p, key, "").trim();
            return s.isEmpty() ? def : (int) Double.parseDouble(s);
        } catch (Throwable t) {
            return def;
        }
    }

    protected static boolean optBool(JSONObject p, String key, boolean def) {
        try {
            String s = opt(p, key, "").trim();
            if (s.isEmpty()) {
                return def;
            }
            return "true".equalsIgnoreCase(s) || "1".equals(s) || "yes".equalsIgnoreCase(s);
        } catch (Throwable t) {
            return def;
        }
    }
}
