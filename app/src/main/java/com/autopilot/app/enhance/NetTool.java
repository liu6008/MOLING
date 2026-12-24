package com.autopilot.app.enhance;

import com.autopilot.app.data.ToolResult;
import com.autopilot.app.tools.ParamType;
import com.autopilot.app.tools.ToolContext;
import com.autopilot.app.tools.ToolParam;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONObject;

public final class NetTool extends BaseTool {
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final java.util.List<String> EMPTY = Collections.emptyList();

    private static final Map<String, Map<String, String>> JARS = new HashMap<String, Map<String, String>>();

    private final int op;

    private NetTool(int op, String id, String name, String desc, List<ToolParam> params) {
        super(id, name, "网络请求", desc, params);
        this.op = op;
    }

    public static NetTool get() {
        return new NetTool(0, "net.get", "HTTP GET",
                "发送 GET 请求：支持 Cookie 持久化、可配重试、可配重定向、显式 timeout",
                Arrays.asList(
                        new ToolParam("url", "URL", ParamType.TEXT, "", true, EMPTY, false),
                        new ToolParam("headers", "请求头", ParamType.TEXTAREA, "每行 k=v", false, EMPTY, false),
                        new ToolParam("timeout", "超时(秒)", ParamType.NUMBER, "默认 30", false, EMPTY, false),
                        new ToolParam("retry", "重试次数", ParamType.NUMBER, "默认 1（不重试）", false, EMPTY, false),
                        new ToolParam("redirect", "跟随重定向", ParamType.BOOLEAN, "默认 true", false, EMPTY, false),
                        new ToolParam("cookie_jar", "Cookie 容器", ParamType.TEXT, "默认 default；同名容器跨请求共享登录态", false, EMPTY, false)));
    }

    public static NetTool post() {
        return new NetTool(1, "net.post", "HTTP POST",
                "发送 POST：支持 JSON/表单、Cookie 持久化、可配重试、可配重定向",
                Arrays.asList(
                        new ToolParam("url", "URL", ParamType.TEXT, "", true, EMPTY, false),
                        new ToolParam("body", "请求体", ParamType.TEXTAREA, "JSON 或 k=v&k2=v2", false, EMPTY, false),
                        new ToolParam("headers", "请求头", ParamType.TEXTAREA, "每行 k=v", false, EMPTY, false),
                        new ToolParam("content_type", "Content-Type", ParamType.SELECT, "json / form", false,
                                Arrays.asList("json", "form"), false),
                        new ToolParam("timeout", "超时(秒)", ParamType.NUMBER, "默认 30", false, EMPTY, false),
                        new ToolParam("retry", "重试次数", ParamType.NUMBER, "默认 1（不重试）", false, EMPTY, false),
                        new ToolParam("redirect", "跟随重定向", ParamType.BOOLEAN, "默认 true", false, EMPTY, false),
                        new ToolParam("cookie_jar", "Cookie 容器", ParamType.TEXT, "默认 default", false, EMPTY, false)));
    }

    public static NetTool put() {
        return new NetTool(2, "net.put", "HTTP PUT",
                "发送 PUT：支持 Cookie 持久化、可配重试、可配重定向",
                Arrays.asList(
                        new ToolParam("url", "URL", ParamType.TEXT, "", true, EMPTY, false),
                        new ToolParam("body", "请求体", ParamType.TEXTAREA, "JSON", false, EMPTY, false),
                        new ToolParam("headers", "请求头", ParamType.TEXTAREA, "每行 k=v", false, EMPTY, false),
                        new ToolParam("retry", "重试次数", ParamType.NUMBER, "默认 1", false, EMPTY, false),
                        new ToolParam("redirect", "跟随重定向", ParamType.BOOLEAN, "默认 true", false, EMPTY, false),
                        new ToolParam("cookie_jar", "Cookie 容器", ParamType.TEXT, "默认 default", false, EMPTY, false)));
    }

    public static NetTool delete() {
        return new NetTool(3, "net.delete", "HTTP DELETE",
                "发送 DELETE：支持 Cookie 持久化、可配重试、可配重定向",
                Arrays.asList(
                        new ToolParam("url", "URL", ParamType.TEXT, "", true, EMPTY, false),
                        new ToolParam("headers", "请求头", ParamType.TEXTAREA, "每行 k=v", false, EMPTY, false),
                        new ToolParam("retry", "重试次数", ParamType.NUMBER, "默认 1", false, EMPTY, false),
                        new ToolParam("redirect", "跟随重定向", ParamType.BOOLEAN, "默认 true", false, EMPTY, false),
                        new ToolParam("cookie_jar", "Cookie 容器", ParamType.TEXT, "默认 default", false, EMPTY, false)));
    }

    @Override
    protected ToolResult exec(ToolContext ctx, JSONObject p) {
        String method = op == 0 ? "GET" : op == 1 ? "POST" : op == 2 ? "PUT" : "DELETE";
        String url = ctx.substitute(opt(p, "url", "")).trim();
        if (url.isEmpty()) {
            return ToolResult.Companion.fail("url 为空（怎么办：在 url 参数填入完整 http(s) 地址）");
        }
        int timeout = optInt(p, "timeout", 30);
        if (timeout <= 0) {
            timeout = 30;
        }
        int retry = optInt(p, "retry", 1);
        if (retry < 1) {
            retry = 1;
        }
        if (retry > 5) {
            retry = 5;
        }
        boolean redirect = optBool(p, "redirect", true);
        String jarName = opt(p, "cookie_jar", "default").trim();
        if (jarName.isEmpty()) {
            jarName = "default";
        }
        String body = ctx.substitute(opt(p, "body", ""));
        String contentType = opt(p, "content_type", "json");
        String headersRaw = ctx.substitute(opt(p, "headers", ""));

        String lastErr = null;
        for (int attempt = 1; attempt <= retry; attempt++) {
            try {
                return doRequest(ctx, method, url, body, contentType, headersRaw, timeout, redirect, jarName, attempt);
            } catch (Throwable t) {
                lastErr = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                if (attempt < retry) {
                    try {
                        Thread.sleep(300L * attempt);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        return ToolResult.Companion.fail("请求失败（已重试 " + retry + " 次）：" + lastErr
                + "（怎么办：检查 URL/网络是否可达、超时是否过小；可用 redirect=false 观察 30x 原始响应）");
    }

    private ToolResult doRequest(ToolContext ctx, String method, String url, String body, String contentType,
                                 String headersRaw, int timeout, boolean redirect, String jarName, int attempt) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(timeout * 1000);
            c.setReadTimeout(Math.max(timeout, 60) * 1000);
            c.setInstanceFollowRedirects(redirect);
            c.setRequestProperty("Accept", "*/*");
            applyHeaders(c, headersRaw);
            String cookie = cookieHeader(jarName, url);
            if (cookie != null && !cookie.isEmpty()) {
                c.addRequestProperty("Cookie", cookie);
            }
            if (body != null && !body.isEmpty() && !"GET".equals(method) && !"DELETE".equals(method)) {
                c.setDoOutput(true);
                String ct = "form".equalsIgnoreCase(contentType)
                        ? "application/x-www-form-urlencoded; charset=utf-8"
                        : "application/json; charset=utf-8";
                c.setRequestProperty("Content-Type", ct);
                OutputStream os = c.getOutputStream();
                os.write(body.getBytes(UTF8));
                os.flush();
                os.close();
            }
            int code = c.getResponseCode();
            storeCookies(jarName, url, c.getHeaderFields());
            InputStream is = (code >= 200 && code < 400) ? c.getInputStream() : c.getErrorStream();
            String text = readAll(is);
            HashMap<String, String> vars = new HashMap<String, String>();
            vars.put("status", String.valueOf(code));
            vars.put("attempt", String.valueOf(attempt));
            String retried = attempt > 1 ? ("，第 " + attempt + " 次尝试") : "";
            return ToolResult.Companion.ok("[" + code + " " + method + retried + "]\n" + text, vars);
        } finally {
            try {
                c.disconnect();
            } catch (Throwable t) {
            }
        }
    }

    private static void applyHeaders(HttpURLConnection c, String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return;
        }
        String[] lines = raw.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String ln = lines[i].trim();
            int eq = ln.indexOf('=');
            if (eq <= 0) {
                eq = ln.indexOf(':');
            }
            if (eq > 0) {
                c.setRequestProperty(ln.substring(0, eq).trim(), ln.substring(eq + 1).trim());
            }
        }
    }

    private static String cookieHeader(String jarName, String url) {
        Map<String, String> jar = JARS.get(jarName);
        if (jar == null) {
            return null;
        }
        return jar.get(hostOf(url));
    }

    private static void storeCookies(String jarName, String url, Map<String, List<String>> headers) {
        if (headers == null) {
            return;
        }
        List<String> setCookies = null;
        for (Map.Entry<String, List<String>> e : headers.entrySet()) {
            String k = e.getKey();
            if (k != null && "Set-Cookie".equalsIgnoreCase(k)) {
                setCookies = e.getValue();
                break;
            }
        }
        if (setCookies == null || setCookies.isEmpty()) {
            return;
        }
        Map<String, String> jar = JARS.get(jarName);
        if (jar == null) {
            jar = new HashMap<String, String>();
            JARS.put(jarName, jar);
        }
        String host = hostOf(url);
        String existing = jar.get(host);
        StringBuilder sb = new StringBuilder(existing == null ? "" : existing);
        for (int i = 0; i < setCookies.size(); i++) {
            String raw = setCookies.get(i);
            if (raw == null) {
                continue;
            }
            int semi = raw.indexOf(';');
            String pair = (semi >= 0 ? raw.substring(0, semi) : raw).trim();
            if (pair.isEmpty()) {
                continue;
            }
            String name = pair.contains("=") ? pair.substring(0, pair.indexOf('=')) : pair;
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(pair);
        }
        jar.put(host, sb.toString());
    }

    private static String hostOf(String url) {
        try {
            return new URL(url).getHost();
        } catch (Throwable t) {
            return url;
        }
    }

    private static String readAll(InputStream is) throws Exception {
        if (is == null) {
            return "(空响应体)";
        }
        BufferedReader br = new BufferedReader(new InputStreamReader(is, UTF8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) {
            sb.append(line).append('\n');
        }
        br.close();
        return sb.toString();
    }
}
