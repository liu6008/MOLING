package com.autopilot.app.enhance;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import org.json.JSONObject;
import org.json.JSONTokener;

final class McpClient {
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final String url;
    private String sessionId;
    private int idSeq = 1;

    McpClient(String url) {
        this.url = url;
    }

    String getUrl() {
        return url;
    }

    JSONObject rpc(String method, JSONObject params, boolean notify) throws Exception {
        JSONObject req = new JSONObject();
        req.put("jsonrpc", "2.0");
        req.put("method", method);
        if (params != null) {
            req.put("params", params);
        }
        if (!notify) {
            req.put("id", idSeq++);
        }
        if (notify) {
            post(req.toString());
            return null;
        }
        String body = post(req.toString());
        return extractResult(body);
    }

    private String post(String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setConnectTimeout(5000);
            c.setReadTimeout(60000);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Accept", "application/json, text/event-stream");
            if (sessionId != null) {
                c.setRequestProperty("Mcp-Session-Id", sessionId);
            }
            OutputStream os = c.getOutputStream();
            os.write(body.getBytes(UTF8));
            os.flush();
            os.close();
            String sid = c.getHeaderField("Mcp-Session-Id");
            if (sid != null && !sid.isEmpty()) {
                sessionId = sid;
            }
            int code = c.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? c.getInputStream() : c.getErrorStream();
            return readAll(is);
        } finally {
            try {
                c.disconnect();
            } catch (Throwable t) {
            }
        }
    }

    private static String readAll(InputStream is) throws Exception {
        if (is == null) {
            return "";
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

    private static JSONObject extractResult(String body) throws Exception {
        if (body == null) {
            throw new Exception("空响应");
        }
        String trimmed = body.trim();
        if (trimmed.isEmpty()) {
            throw new Exception("空响应（MCP 服务未返回内容）");
        }
        Object parsed = null;
        if (trimmed.startsWith("{")) {
            parsed = new JSONTokener(trimmed).nextValue();
        } else if (trimmed.contains("data:")) {
            String[] lines = trimmed.split("\n");
            for (String ln : lines) {
                String s = ln.trim();
                if (s.startsWith("data:")) {
                    String payload = s.substring(5).trim();
                    if (payload.startsWith("{")) {
                        parsed = new JSONTokener(payload).nextValue();
                    }
                }
            }
        }
        if (!(parsed instanceof JSONObject)) {
            throw new Exception("无法解析 MCP 响应");
        }
        JSONObject obj = (JSONObject) parsed;
        if (obj.has("error")) {
            throw new Exception("MCP 错误: " + obj.opt("error"));
        }
        Object result = obj.opt("result");
        if (result instanceof JSONObject) {
            return (JSONObject) result;
        }
        return obj;
    }
}
