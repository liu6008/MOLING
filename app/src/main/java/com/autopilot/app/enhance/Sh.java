package com.autopilot.app.enhance;

import com.autopilot.app.core.ShellResult;
import com.autopilot.app.core.ShizukuManager;
import java.nio.charset.Charset;

final class Sh {
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private Sh() {
    }

    static boolean ready() {
        try {
            return ShizukuManager.INSTANCE.isReady();
        } catch (Throwable t) {
            return false;
        }
    }

    static ShellResult run(String cmd, long timeoutSec) {
        try {
            return ShizukuManager.INSTANCE.exec(cmd, Long.valueOf(timeoutSec));
        } catch (Throwable t) {
            return null;
        }
    }

    static String q(String s) {
        if (s == null) {
            return "''";
        }

        s = s.replace("\r", "").replace("\n", " ");
        return "'" + s.replace("'", "'\\''") + "'";
    }

    static String b64(String s) {
        if (s == null) {
            s = "";
        }
        return java.util.Base64.getEncoder().encodeToString(s.getBytes(UTF8));
    }
}
