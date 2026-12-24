package com.autopilot.app.enhance;

import com.autopilot.app.core.ShellResult;
import com.autopilot.app.data.ToolResult;
import com.autopilot.app.tools.ToolContext;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;

public final class FileFallback {
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final long READ_LIMIT = 8388608L;

    private FileFallback() {
    }

    private static String opt(JSONObject p, String key, String def) {
        if (p == null) {
            return def;
        }
        if (!p.has(key) || p.isNull(key)) {
            return def;
        }
        String s = p.optString(key, def);
        return s == null ? def : s;
    }

    private static int optInt(JSONObject p, String key, int def) {
        try {
            String s = opt(p, key, "").trim();
            if (s.isEmpty()) {
                return def;
            }
            return (int) Double.parseDouble(s);
        } catch (Throwable t) {
            return def;
        }
    }

    private static boolean okShell(ShellResult r) {
        return r != null && r.getOk();
    }

    private static String out(ShellResult r) {
        return r == null || r.getOut() == null ? "" : r.getOut();
    }

    private static Map<String, String> vars(String k1, String v1, String k2, String v2) {
        Map<String, String> m = new HashMap<String, String>();
        if (k1 != null) {
            m.put(k1, v1);
        }
        if (k2 != null) {
            m.put(k2, v2);
        }
        return m;
    }

    public static ToolResult read(ToolContext ctx, JSONObject p) {
        String rawPath = ctx.substitute(opt(p, "path", ""));
        if (rawPath.trim().isEmpty()) {
            return ToolResult.Companion.fail("path 为空（怎么办：在 path 参数填入文件绝对路径，例如 /sdcard/a.txt）");
        }
        String path = rawPath.trim();
        int max = optInt(p, "max_len", 8000);
        File f = new File(path);
        try {
            if (f.exists() && f.isFile()) {
                if (f.length() > READ_LIMIT) {
                    return ToolResult.Companion.fail("文件过大（" + (f.length() / 1024 / 1024) + "MB），请用 shell 或分块方式处理");
                }
                String text = new String(Files.readAllBytes(f.toPath()), UTF8);
                String trimmed = text.length() > max ? text.substring(0, max) : text;
                return ToolResult.Companion.ok(trimmed, vars("file_path", f.getAbsolutePath(), "file_size", String.valueOf(f.length())));
            }
        } catch (Throwable t) {

        }
        if (Sh.ready()) {
            ShellResult r = Sh.run("cat " + Sh.q(path), 20L);
            if (okShell(r) && !out(r).isEmpty()) {
                String text = out(r);
                String trimmed = text.length() > max ? text.substring(0, max) : text;
                return ToolResult.Companion.ok(trimmed, vars("file_path", path, "file_size", String.valueOf(text.getBytes(UTF8).length)));
            }
        }
        return ToolResult.Companion.fail("文件不存在或无法读取（已尝试 Shizuku 补刀；怎么办：确认路径为绝对路径、文件确实存在、Shizuku 已授权且服务在线）");
    }

    public static ToolResult write(ToolContext ctx, JSONObject p) {
        String rawPath = ctx.substitute(opt(p, "path", ""));
        if (rawPath.trim().isEmpty()) {
            return ToolResult.Companion.fail("path 为空（怎么办：在 path 参数填入目标文件绝对路径）");
        }
        String path = rawPath.trim();
        String content = ctx.substitute(opt(p, "content", ""));
        boolean append = "append".equals(opt(p, "mode", "overwrite"));
        File f = new File(path);
        try {
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            OutputStream os = new FileOutputStream(f, append);
            try {
                os.write(content.getBytes(UTF8));
            } finally {
                os.close();
            }
            if (f.exists()) {
                return ToolResult.Companion.ok("已写入 " + f.getAbsolutePath(), vars("file_path", f.getAbsolutePath(), null, null));
            }
        } catch (Throwable t) {

        }
        if (Sh.ready()) {
            File parent = f.getParentFile();
            String dir = parent != null ? parent.getAbsolutePath() : path;
            String cmd = "mkdir -p " + Sh.q(dir) + " && echo " + Sh.q(Sh.b64(content)) + " | base64 -d " + (append ? ">> " : "> ") + Sh.q(path);
            ShellResult r = Sh.run(cmd, 30L);
            if (okShell(r)) {
                return ToolResult.Companion.ok("已写入 " + path, vars("file_path", path, null, null));
            }
        }
        return ToolResult.Companion.fail("写入失败（已尝试 Shizuku 补刀；怎么办：确认目标目录可写、磁盘有空间、Shizuku 已授权）");
    }

    public static ToolResult copy(ToolContext ctx, JSONObject p) {
        String srcS = ctx.substitute(opt(p, "src", "")).trim();
        String dstS = ctx.substitute(opt(p, "dst", "")).trim();
        if (srcS.isEmpty() || dstS.isEmpty()) {
            return ToolResult.Companion.fail("src/dst 为空（怎么办：分别填入源与目标绝对路径）");
        }
        File src = new File(srcS);
        File dst = new File(dstS);
        try {
            if (src.exists()) {
                if (src.isDirectory()) {
                    copyRec(src, dst);
                } else {
                    File parent = dst.getParentFile();
                    if (parent != null) {
                        parent.mkdirs();
                    }
                    Files.copy(src.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
                return ToolResult.Companion.ok("复制完成", new HashMap<String, String>());
            }
        } catch (Throwable t) {

        }
        if (Sh.ready()) {
            ShellResult r = Sh.run("cp -r " + Sh.q(srcS) + " " + Sh.q(dstS), 60L);
            if (okShell(r)) {
                return ToolResult.Companion.ok("复制完成", new HashMap<String, String>());
            }
        }
        return ToolResult.Companion.fail("复制失败（已尝试 Shizuku 补刀；怎么办：确认源存在、目标可写、Shizuku 已授权）");
    }

    public static ToolResult move(ToolContext ctx, JSONObject p) {
        String srcS = ctx.substitute(opt(p, "src", "")).trim();
        String dstS = ctx.substitute(opt(p, "dst", "")).trim();
        if (srcS.isEmpty() || dstS.isEmpty()) {
            return ToolResult.Companion.fail("src/dst 为空（怎么办：分别填入源与目标绝对路径）");
        }
        File src = new File(srcS);
        File dst = new File(dstS);
        try {
            if (src.exists()) {
                File parent = dst.getParentFile();
                if (parent != null) {
                    parent.mkdirs();
                }
                if (src.renameTo(dst)) {
                    return ToolResult.Companion.ok("移动完成", new HashMap<String, String>());
                }
                if (src.isDirectory()) {
                    copyRec(src, dst);
                    deleteRec(src);
                } else {
                    Files.move(src.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
                return ToolResult.Companion.ok("移动完成", new HashMap<String, String>());
            }
        } catch (Throwable t) {

        }
        if (Sh.ready()) {
            ShellResult r = Sh.run("mv " + Sh.q(srcS) + " " + Sh.q(dstS), 60L);
            if (okShell(r)) {
                return ToolResult.Companion.ok("移动完成", new HashMap<String, String>());
            }
        }
        return ToolResult.Companion.fail("移动失败（已尝试 Shizuku 补刀；怎么办：确认源存在、目标可写、Shizuku 已授权）");
    }

    public static ToolResult delete(ToolContext ctx, JSONObject p) {
        String pathS = ctx.substitute(opt(p, "path", "")).trim();
        if (pathS.isEmpty()) {
            return ToolResult.Companion.fail("path 为空（怎么办：填入要删除的绝对路径）");
        }
        File f = new File(pathS);
        try {
            if (f.exists()) {
                boolean ok = f.isDirectory() ? deleteRec(f) : f.delete();
                if (ok) {
                    return ToolResult.Companion.ok("已删除", new HashMap<String, String>());
                }
            }
        } catch (Throwable t) {

        }
        if (Sh.ready()) {
            ShellResult r = Sh.run("rm -rf " + Sh.q(pathS), 60L);
            if (okShell(r)) {
                return ToolResult.Companion.ok("已删除", new HashMap<String, String>());
            }
        }
        return ToolResult.Companion.fail("删除失败（已尝试 Shizuku 补刀；怎么办：确认路径存在、Shizuku 已授权）");
    }

    public static ToolResult mkdir(ToolContext ctx, JSONObject p) {
        String pathS = ctx.substitute(opt(p, "path", "")).trim();
        File f = new File(pathS);
        if (f.mkdirs() || f.exists()) {
            return ToolResult.Companion.ok("已创建", new HashMap<String, String>());
        }
        if (Sh.ready()) {
            ShellResult r = Sh.run("mkdir -p " + Sh.q(pathS), 20L);
            if (okShell(r)) {
                return ToolResult.Companion.ok("已创建", new HashMap<String, String>());
            }
        }
        return ToolResult.Companion.fail("创建失败（已尝试 Shizuku 补刀；怎么办：确认父目录可写、Shizuku 已授权）");
    }

    public static ToolResult info(ToolContext ctx, JSONObject p) {
        String pathS = ctx.substitute(opt(p, "path", "")).trim();
        File f = new File(pathS);
        try {
            if (f.exists()) {
                return ToolResult.Companion.ok(describe(pathS, f.isDirectory(), f.length(), f.lastModified()), vars("file_size", String.valueOf(f.length()), null, null));
            }
        } catch (Throwable t) {
        }
        if (Sh.ready()) {
            ShellResult r = Sh.run("stat -c '%s|%F|%Y' " + Sh.q(pathS), 20L);
            if (okShell(r) && !out(r).trim().isEmpty()) {
                String[] parts = out(r).trim().split("\\|");
                if (parts.length >= 3) {
                    try {
                        long size = (long) Double.parseDouble(parts[0].trim());
                        boolean dir = parts[1].contains("director") || parts[1].contains("目录");
                        long mtime = (long) Double.parseDouble(parts[2].trim()) * 1000L;
                        return ToolResult.Companion.ok(describe(pathS, dir, size, mtime), vars("file_size", String.valueOf(size), null, null));
                    } catch (Throwable t) {
                    }
                }
            }
        }
        return ToolResult.Companion.fail("不存在（已尝试 Shizuku 补刀；怎么办：确认路径为绝对路径且文件存在）");
    }

    public static ToolResult search(ToolContext ctx, JSONObject p) {
        String dirS = ctx.substitute(opt(p, "dir", "")).trim();
        String kw = ctx.substitute(opt(p, "keyword", "")).trim();
        int depth = optInt(p, "depth", 5);
        boolean full = "full".equalsIgnoreCase(opt(p, "scope", "private"));
        if (!full) {
            full = "true".equalsIgnoreCase(opt(p, "full", "")) || "1".equals(opt(p, "full", ""));
        }
        File dir = new File(dirS);
        if (!full) {
            if (dir.exists() && dir.isDirectory()) {
                List<String> results = new ArrayList<String>();
                walk(dir, kw, depth, 0, results);
                if (!results.isEmpty()) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < results.size(); i++) {
                        if (i > 0) {
                            sb.append('\n');
                        }
                        sb.append(results.get(i));
                    }
                    return ToolResult.Companion.ok(sb.toString(), new HashMap<String, String>());
                }
            }
        }

        if (Sh.ready()) {
            String limit = full ? "" : (" -maxdepth " + Math.max(1, depth));
            ShellResult r = Sh.run("find " + Sh.q(dirS) + limit + " -iname " + Sh.q("*" + kw + "*") + " 2>/dev/null", 60L);
            if (okShell(r) && !out(r).trim().isEmpty()) {
                return ToolResult.Companion.ok(out(r).trim(), new HashMap<String, String>());
            }
            if (okShell(r)) {
                return ToolResult.Companion.ok("未找到匹配文件", new HashMap<String, String>());
            }
        }
        if (!dir.exists()) {
            return ToolResult.Companion.fail("目录不存在（已尝试 Shizuku 补刀；怎么办：确认目录为绝对路径）");
        }
        return ToolResult.Companion.ok("未找到匹配文件", new HashMap<String, String>());
    }

    private static String describe(String path, boolean dir, long size, long mtime) {
        try {
            JSONObject o = new JSONObject();
            o.put("路径", path);
            o.put("类型", dir ? "目录" : "文件");
            o.put("大小(字节)", size);
            o.put("修改时间", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(new java.util.Date(mtime)));
            return o.toString(2);
        } catch (Throwable t) {
            return "{}";
        }
    }

    private static void walk(File f, String kw, int maxDepth, int depth, List<String> list) {
        if (depth > maxDepth) {
            return;
        }
        if (!f.isDirectory()) {
            if (!kw.isEmpty() && f.getName().toLowerCase().contains(kw.toLowerCase())) {
                list.add(f.getAbsolutePath());
            }
            return;
        }
        File[] children = f.listFiles();
        if (children == null) {
            return;
        }
        for (File c : children) {
            walk(c, kw, maxDepth, depth + 1, list);
        }
    }

    private static void copyRec(File src, File dst) throws Exception {
        if (src.isDirectory()) {
            if (!dst.exists()) {
                dst.mkdirs();
            }
            File[] children = src.listFiles();
            if (children != null) {
                for (File c : children) {
                    copyRec(c, new File(dst, c.getName()));
                }
            }
        } else {
            File parent = dst.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            Files.copy(src.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static boolean deleteRec(File f) {
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) {
                    deleteRec(c);
                }
            }
        }
        return f.delete();
    }
}
