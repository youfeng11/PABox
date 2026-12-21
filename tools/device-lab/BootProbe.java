package com.youfeng.pabox.lab;

import android.app.Activity;
import android.app.Instrumentation;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Runs in this test APK's sandbox; needs neither a launcher activity nor a privileged shell. */
public final class BootProbe extends Instrumentation {
    private String mode;
    private boolean foreground;
    private Activity screen;
    private final StringBuilder results = new StringBuilder();

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        mode = args.getString("mode", "base");
        foreground = "1".equals(args.getString("foreground"));
        start();
    }

    private void report(String value) {
        results.append(value).append('\n');
        Bundle status = new Bundle();
        status.putString("stream", value + "\n");
        sendStatus(0, status);
    }

    private void unpack(File root) throws Exception {
        File stamp = new File(root, "unpacked");
        String current = Long.toString(getTargetContext().getPackageManager()
                .getPackageInfo(getTargetContext().getPackageName(), 0).lastUpdateTime);
        if (stamp.exists() && current.equals(new String(Files.readAllBytes(stamp.toPath()), "UTF-8"))) return;
        Files.deleteIfExists(stamp.toPath());
        try (InputStream asset = getTargetContext().getAssets().open("lab.zip");
             ZipInputStream input = new ZipInputStream(asset)) {
            for (ZipEntry e; (e = input.getNextEntry()) != null;) {
                File dest = new File(root, e.getName());
                if (!dest.getCanonicalPath().startsWith(root.getCanonicalPath() + "/")) {
                    throw new IllegalStateException("Bad payload name");
                }
                if (e.isDirectory()) continue;
                Files.createDirectories(dest.getParentFile().toPath());
                Files.copy(input, dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
                if (e.getName().equals("bin/web-test") || e.getName().endsWith("/bin/sh") ||
                    e.getName().equals("bin/husk-test") || e.getName().endsWith("/FEX") ||
                    e.getName().endsWith("/FEXServer") || e.getName().endsWith("/ld-linux-x86-64.so.2") ||
                    e.getName().endsWith("/xkbcomp") || e.getName().endsWith("/Xvfb") ||
                    e.getName().endsWith("ld-linux-aarch64.so.1") || e.getName().endsWith(".x86_64")) {
                    dest.setExecutable(true, true);
                }
                input.closeEntry();
            }
        }
        Files.write(stamp.toPath(), current.getBytes("UTF-8"));
    }

    private int stage(File root, String name, int seconds) throws Exception {
        File log = new File(root, name + ".log");
        long start = SystemClock.elapsedRealtime();
        String lib = getTargetContext().getApplicationInfo().nativeLibraryDir;
        Process proc = new ProcessBuilder("/system/bin/sh", new File(root, "probe.sh").getAbsolutePath(),
                name, root.getAbsolutePath(), lib, mode)
                .directory(root).redirectErrorStream(true).redirectOutput(log).start();
        int code;
        if (proc.waitFor(seconds, TimeUnit.SECONDS)) {
            code = proc.exitValue();
        } else {
            proc.destroy();
            if (!proc.waitFor(2, TimeUnit.SECONDS)) proc.destroyForcibly();
            code = 124;
        }
        report("LAB " + name + " exit=" + code + " ms=" + (SystemClock.elapsedRealtime() - start));
        return code;
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        int status = Activity.RESULT_CANCELED;
        try {
            File root = new File(getTargetContext().getFilesDir(), "lab");
            Files.createDirectories(root.toPath());
            report("LAB api=" + Build.VERSION.SDK_INT + " abi=" + Build.SUPPORTED_ABIS[0]
                    + " page=" + Os.sysconf(OsConstants._SC_PAGESIZE)
                    + " mode=" + mode);
            if (foreground && mode.startsWith("husk")) {
                android.content.Intent intent = new android.content.Intent()
                        .setClassName(getTargetContext(), "com.youfeng.pabox.lab.ProbeActivity")
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                screen = startActivitySync(intent);
            }
            unpack(root);
            if (mode.equals("husk") || mode.equals("husk-mixed")) {
                if (screen != null) ((ProbeActivity) screen).running();
                status = stage(root, "husk", 120) == 0 ? Activity.RESULT_OK : Activity.RESULT_CANCELED;
                return;
            }
            if (!mode.matches("runtime|base|loader(-trace|-preload|-cwd|-notouch)?"))
                throw new IllegalArgumentException();
            boolean ok = true;
            if (mode.equals("base") || mode.equals("runtime")) {
                ok = stage(root, "runtime", 8) == 0;
            }
            if (!mode.equals("runtime")) {
                if (mode.equals("base")) {
                    if (ok) ok = stage(root, "x11", 25) == 0;
                    else report("LAB x11 skipped=runtime");
                }
                // A Unix-domain listener for the real host. This probe does not submit any frames.
                File path = new File(root, "gpu.sock");
                Files.deleteIfExists(path.toPath());
                try (LocalSocket socket = new LocalSocket(LocalSocket.SOCKET_STREAM)) {
                    socket.bind(new LocalSocketAddress(path.getAbsolutePath(), LocalSocketAddress.Namespace.FILESYSTEM));
                    Os.listen(socket.getFileDescriptor(), 1);
                    ok = stage(root, "worker", 35) == 0 && ok;
                } finally {
                    Files.deleteIfExists(path.toPath());
                }
            }
            status = ok ? Activity.RESULT_OK : Activity.RESULT_CANCELED;
            report("LAB finished=" + (ok ? "ok" : "failed"));
        } catch (Exception e) {
            report("LAB error=" + e.getClass().getSimpleName());
        } finally {
            if (screen != null) screen.finish();
            result.putString("summary", results.toString());
            finish(status, result);
        }
    }
}
