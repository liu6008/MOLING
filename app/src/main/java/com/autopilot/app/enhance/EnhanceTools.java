package com.autopilot.app.enhance;

import com.autopilot.app.data.ToolResult;
import com.autopilot.app.tools.ParamType;
import com.autopilot.app.tools.Tool;
import com.autopilot.app.tools.ToolContext;
import com.autopilot.app.tools.ToolParam;
import com.autopilot.app.tools.ToolRegistry;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import org.json.JSONObject;

public final class EnhanceTools {
    private static final List<String> EMPTY = Collections.emptyList();

    private EnhanceTools() {
    }

    public static int estimateTokens(String s) {
        if (s == null) {
            return 0;
        }
        return s.length();
    }

    public static String compressEventText(String r) {
        if (r != null && r.startsWith("已压缩")) {
            return "压缩成功";
        }
        return "压缩未触发";
    }

    private static final String[] TAKEOVER_IDS = {
            "file.read", "file.write", "file.copy", "file.move",
            "file.delete", "file.mkdir", "file.info", "file.search",
            "sys.shell",
            "net.get", "net.post", "net.put", "net.delete"
    };

    public static void registerAll() {
        takeover();

        ToolRegistry reg = ToolRegistry.INSTANCE;
        reg.register(new FileTool(1, "file.read", "读取文件",
                "读取文本文件内容（Android 11 根目录被权限墙挡住时自动用 Shizuku 补刀）",
                Arrays.asList(
                        new ToolParam("path", "文件路径", ParamType.TEXT, "", true, EMPTY, false),
                        new ToolParam("encoding", "编码", ParamType.TEXT, "默认 UTF-8", false, EMPTY, false),
                        new ToolParam("max_len", "最大字符数", ParamType.NUMBER, "默认 8000", false, EMPTY, false))));
        reg.register(new FileTool(2, "file.write", "写入文件",
                "将文本写入文件（覆盖或追加；遇 EPERM/EACCES 自动用 Shizuku 补刀）",
                Arrays.asList(
                        new ToolParam("path", "文件路径", ParamType.TEXT, "", true, EMPTY, false),
                        new ToolParam("content", "内容", ParamType.TEXTAREA, "支持变量", true, EMPTY, false),
                        new ToolParam("mode", "模式", ParamType.SELECT, "overwrite=覆盖 / append=追加", false,
                                Arrays.asList("overwrite", "append"), false))));
        reg.register(new FileTool(3, "file.copy", "复制文件/目录",
                "复制文件或整个目录（失败自动用 Shizuku 补刀）",
                Arrays.asList(
                        new ToolParam("src", "源路径", ParamType.TEXT, "", true, EMPTY, false),
                        new ToolParam("dst", "目标路径", ParamType.TEXT, "", true, EMPTY, false))));
        reg.register(new FileTool(4, "file.move", "移动文件/目录",
                "移动文件或目录（失败自动用 Shizuku 补刀）",
                Arrays.asList(
                        new ToolParam("src", "源路径", ParamType.TEXT, "", true, EMPTY, false),
                        new ToolParam("dst", "目标路径", ParamType.TEXT, "", true, EMPTY, false))));
        reg.register(new FileTool(5, "file.delete", "删除文件/目录",
                "删除文件或目录（可递归；失败自动用 Shizuku 补刀）",
                Collections.singletonList(new ToolParam("path", "路径", ParamType.TEXT, "", true, EMPTY, false))));
        reg.register(new FileTool(6, "file.mkdir", "创建目录",
                "递归创建目录（失败自动用 Shizuku 补刀）",
                Collections.singletonList(new ToolParam("path", "目录路径", ParamType.TEXT, "", true, EMPTY, false))));
        reg.register(new FileTool(7, "file.info", "文件信息",
                "获取文件大小、修改时间、路径信息（失败自动用 Shizuku 补刀）",
                Collections.singletonList(new ToolParam("path", "路径", ParamType.TEXT, "", true, EMPTY, false))));
        reg.register(new FileTool(8, "file.search", "搜索文件",
                "按文件名关键词递归搜索；scope=private 走应用私有能力，scope=full 走 Shizuku 全盘（含 /sdcard 根目录）",
                Arrays.asList(
                        new ToolParam("dir", "搜索目录", ParamType.TEXT, "", true, EMPTY, false),
                        new ToolParam("keyword", "关键词", ParamType.TEXT, "文件名包含", true, EMPTY, false),
                        new ToolParam("depth", "最大深度", ParamType.NUMBER, "默认 5", false, EMPTY, false),
                        new ToolParam("scope", "搜索范围", ParamType.SELECT, "private=私有目录 / full=全盘", false,
                                Arrays.asList("private", "full"), false))));

        reg.register(new JsonTool());
        reg.register(new WaitTool());
        reg.register(new McpTools.Load());
        reg.register(new McpTools.Unload());
        reg.register(new McpTools.ListMounted());

        reg.register(new ShellTool());
        reg.register(new StructTool());
        reg.register(NetTool.get());
        reg.register(NetTool.post());
        reg.register(NetTool.put());
        reg.register(NetTool.delete());
        reg.register(new ArrTool());
        reg.register(new PluginSanTool());
    }

    private static void takeover() {
        try {
            Class<?> cls = Class.forName("com.autopilot.app.tools.ToolRegistry");
            java.lang.reflect.Field field = cls.getDeclaredField("tools");
            field.setAccessible(true);
            Object value = field.get(null);
            if (!(value instanceof List)) {
                return;
            }
            List list = (List) value;
            Iterator it = list.iterator();
            while (it.hasNext()) {
                Object item = it.next();
                if (!(item instanceof Tool)) {
                    continue;
                }
                String id = ((Tool) item).getId();
                if (id != null && isTakeoverId(id)) {
                    it.remove();
                }
            }
        } catch (Throwable t) {

        }
    }

    private static boolean isTakeoverId(String id) {
        for (int i = 0; i < TAKEOVER_IDS.length; i++) {
            if (TAKEOVER_IDS[i].equals(id)) {
                return true;
            }
        }
        return false;
    }

    static final class FileTool extends BaseTool {
        private final int op;

        FileTool(int op, String id, String name, String desc, List<ToolParam> params) {
            super(id, name, "文件操作", desc, params);
            this.op = op;
        }

        @Override
        protected ToolResult exec(ToolContext ctx, JSONObject p) {
            switch (op) {
                case 1:
                    return FileFallback.read(ctx, p);
                case 2:
                    return FileFallback.write(ctx, p);
                case 3:
                    return FileFallback.copy(ctx, p);
                case 4:
                    return FileFallback.move(ctx, p);
                case 5:
                    return FileFallback.delete(ctx, p);
                case 6:
                    return FileFallback.mkdir(ctx, p);
                case 7:
                    return FileFallback.info(ctx, p);
                case 8:
                    return FileFallback.search(ctx, p);
                default:
                    return ToolResult.Companion.fail("未知文件操作");
            }
        }
    }
}
